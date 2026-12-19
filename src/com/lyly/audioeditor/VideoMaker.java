package com.lyly.audioeditor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Rect;
import android.media.ExifInterface;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Bundle;

import java.io.File;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Makes an MP4 video from an audio file and a still image:
 * the image is shown for the whole duration while the audio plays.
 *
 * <p>Video is H.264 (video/avc, ~2.5 Mbps) fed through a byte-buffer
 * encoder using {@code getInputImage()} with software RGB-&gt;YUV420
 * conversion, which gives exact presentation timestamps (one frame
 * per second of audio). Audio is AAC-LC. Both tracks are muxed into
 * one MPEG-4 file; the muxer is started only after both encoder
 * output formats are known, and any output produced before that is
 * held and written immediately after start.</p>
 */
public class VideoMaker {

    private static final int MAX_LONG_SIDE = 720;
    private static final int MIN_DIMENSION = 240;
    /** Largest explicit target dimension accepted by the 6-arg makeMp4. */
    private static final int MAX_TARGET_DIMENSION = 1920;
    private static final int VIDEO_BIT_RATE = 2500000;
    private static final int DECLARED_FRAME_RATE = 30;
    private static final long NO_PROGRESS_TIMEOUT_MS = 30000L;
    /** Cap on held output buffers while waiting for both formats. */
    private static final int MAX_PENDING_BEFORE_MUXER_START = 16;

    private VideoMaker() {
    }

    /**
     * Creates an MP4 at {@code out} showing {@code imageUri} while
     * {@code audioUri} plays. On failure the partial file is deleted.
     *
     * @throws Exception with a clear message on undecodable audio,
     *                   undecodable image, or encoder/muxer failure.
     */
    public static void makeMp4(Context ctx, Uri audioUri, Uri imageUri, File out)
            throws Exception {
        makeMp4(ctx, audioUri, imageUri, out, 0, 0);
    }

    /**
     * As {@link #makeMp4(Context, Uri, Uri, File)}, but when both
     * {@code targetWidth} and {@code targetHeight} are &gt; 0 the
     * image is center-cropped/scaled to exactly that size (each
     * dimension clamped to 240..1920 and made even) and the video
     * bitrate is scaled with the pixel count (720p = 2.5 Mbps,
     * 1080p &asymp; 5.6 Mbps). If either dimension is &lt;= 0 the
     * automatic size/bitrate of the 4-arg version is used.
     */
    public static void makeMp4(Context ctx, Uri audioUri, Uri imageUri, File out,
                               int targetWidth, int targetHeight)
            throws Exception {
        makeMp4(ctx, audioUri, imageUri, out, targetWidth,
                targetHeight, null);
    }

    /** As above, reporting real encode progress (audio frames
     *  fed to the encoder of total frames) for the save bar. */
    public static void makeMp4(Context ctx, Uri audioUri, Uri imageUri, File out,
                               int targetWidth, int targetHeight,
                               AudioEngine.ProgressListener progress)
            throws Exception {
        if (ctx == null || audioUri == null) {
            throw new Exception(Strings.t("មិនបានជ្រើសឯកសារសម្លេងទេ។"));
        }
        if (imageUri == null) {
            throw new Exception(Strings.t("មិនបានជ្រើសរូបភាពទេ។"));
        }
        if (out == null) {
            throw new Exception(Strings.t("គ្មានឯកសារចេញទេ។"));
        }

        // 1) Audio: decode, then normalize to 44.1 kHz mono/stereo for AAC.
        AudioEngine.Pcm decoded = AudioEngine.decode(ctx, audioUri);
        int audioChannels = (decoded.channels == 1) ? 1 : 2;
        AudioEngine.Pcm audio = AudioEngine.resample(decoded, 44100, audioChannels);
        decoded = null;
        if (audio.data.length == 0) {
            throw new Exception(Strings.t("ឯកសារសម្លេងទទេ។"));
        }
        double durationSec = audio.durationSec();
        int totalVideoFrames = (int) Math.max(1L,
                (long) Math.ceil(durationSec - 1e-9));

        // 2) Image: load, orient, center-crop/scale to encoder size,
        //    convert once to YUV420 planes (same frame every second).
        boolean exactSize = targetWidth > 0 && targetHeight > 0;
        Bitmap bitmap = loadBitmap(ctx, imageUri, targetWidth, targetHeight);
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        byte[] yPlane = new byte[width * height];
        byte[] uPlane = new byte[(width / 2) * (height / 2)];
        byte[] vPlane = new byte[(width / 2) * (height / 2)];
        try {
            convertToYuv420(bitmap, yPlane, uPlane, vPlane);
        } finally {
            bitmap.recycle();
        }

        File parent = out.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        if (out.exists()) {
            out.delete();
        }

        // 3) Encoders + muxer.
        MediaCodec videoCodec = null;
        MediaCodec audioCodec = null;
        MediaMuxer muxer = null;
        boolean success = false;
        try {
            MediaFormat videoFormat = MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC, width, height);
            videoFormat.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            videoFormat.setInteger(MediaFormat.KEY_BIT_RATE, exactSize
                    ? bitRateForSize(width, height) : VIDEO_BIT_RATE);
            videoFormat.setInteger(MediaFormat.KEY_FRAME_RATE, DECLARED_FRAME_RATE);
            videoFormat.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);

            MediaFormat audioFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC, audio.sampleRate, audioChannels);
            audioFormat.setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            audioFormat.setInteger(MediaFormat.KEY_BIT_RATE,
                    audioChannels == 2 ? 128000 : 96000);
            audioFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768);

            try {
                videoCodec = MediaCodec.createEncoderByType(
                        MediaFormat.MIMETYPE_VIDEO_AVC);
                videoCodec.configure(videoFormat, null, null,
                        MediaCodec.CONFIGURE_FLAG_ENCODE);
                videoCodec.start();
            } catch (Exception e) {
                throw new Exception(Strings.t("ចាប់ផ្តើមបង្កើតវីដេអូមិនបានទេ៖ ")
                        + e.getMessage(), e);
            }
            try {
                audioCodec = MediaCodec.createEncoderByType(
                        MediaFormat.MIMETYPE_AUDIO_AAC);
                audioCodec.configure(audioFormat, null, null,
                        MediaCodec.CONFIGURE_FLAG_ENCODE);
                audioCodec.start();
            } catch (Exception e) {
                throw new Exception(Strings.t("ចាប់ផ្តើមរក្សាទុកសម្លេងមិនបានទេ៖ ")
                        + e.getMessage(), e);
            }
            try {
                muxer = new MediaMuxer(out.getAbsolutePath(),
                        MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            } catch (Exception e) {
                throw new Exception(Strings.t("បង្កើតឯកសារចេញមិនបានទេ៖ ")
                        + e.getMessage(), e);
            }

            MuxState state = new MuxState(muxer);
            VideoFeeder videoFeeder = new VideoFeeder(
                    yPlane, uPlane, vPlane, width, height, totalVideoFrames);
            AudioFeeder audioFeeder = new AudioFeeder(audio);

            boolean videoOutputEos = false;
            boolean audioOutputEos = false;
            long lastProgress = System.currentTimeMillis();

            while (!videoOutputEos || !audioOutputEos) {
                boolean progressed = false;

                // Feed whichever track's next timestamp is earlier, so
                // the muxed file stays roughly interleaved. Pause
                // feeding while too many output buffers are being held
                // waiting for the other encoder's format.
                boolean canFeed = state.started
                        || state.pending.size() < MAX_PENDING_BEFORE_MUXER_START;
                if (canFeed) {
                    boolean videoDone = videoFeeder.eosQueued;
                    boolean audioDone = audioFeeder.eosQueued;
                    if (!videoDone || !audioDone) {
                        double nextVideoSec = videoFeeder.framesFed; // 1 fps
                        double nextAudioSec = (double) audioFeeder.framesFed
                                / audio.sampleRate;
                        boolean feedVideoFirst = !videoDone
                                && (audioDone || nextVideoSec <= nextAudioSec);
                        boolean fed;
                        if (feedVideoFirst) {
                            fed = videoFeeder.feed(videoCodec);
                            if (!fed && !audioDone) {
                                fed = audioFeeder.feed(audioCodec);
                            }
                        } else {
                            fed = audioFeeder.feed(audioCodec);
                            if (!fed && !videoDone) {
                                fed = videoFeeder.feed(videoCodec);
                            }
                        }
                        progressed = fed;
                    }
                }

                int videoDrain = drain(videoCodec, true, state, 5000);
                if (videoDrain != DRAIN_NONE) {
                    progressed = true;
                    if (videoDrain == DRAIN_EOS) {
                        videoOutputEos = true;
                    }
                }
                int audioDrain = drain(audioCodec, false, state, 5000);
                if (audioDrain != DRAIN_NONE) {
                    progressed = true;
                    if (audioDrain == DRAIN_EOS) {
                        audioOutputEos = true;
                    }
                }

                if (progress != null) {
                    progress.onProgress(audioFeeder.framesFed,
                            audioFeeder.totalFrames);
                }
                if (progressed) {
                    lastProgress = System.currentTimeMillis();
                } else {
                    if (System.currentTimeMillis() - lastProgress
                            > NO_PROGRESS_TIMEOUT_MS) {
                        throw new Exception(Strings.t("បង្កើតវីដេអូយូរពេក បានឈប់។ សូមសាកសម្លេងខ្លីជាងនេះ។"));
                    }
                    Thread.sleep(5);
                }
            }

            if (!state.started) {
                throw new Exception(
                        Strings.t("បង្កើតវីដេអូមិនបានទេលើទូរស័ព្ទនេះ។"));
            }
            muxer.stop();
            success = true;
        } catch (OutOfMemoryError e) {
            throw new Exception(Strings.t("អង្គចងចាំមិនគ្រប់សម្រាប់បង្កើតវីដេអូនេះទេ។"), e);
        } catch (Exception e) {
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            if (e.getMessage() != null && e.getMessage().length() > 0
                    && !(e instanceof MediaCodec.CodecException)) {
                throw e;
            }
            throw new Exception(Strings.t("បង្កើតវីដេអូមិនបានទេ៖ ") + e.getMessage(), e);
        } finally {
            releaseCodec(videoCodec);
            releaseCodec(audioCodec);
            if (muxer != null) {
                try {
                    muxer.release();
                } catch (Exception ignored) {
                }
            }
            if (!success && out.exists()) {
                out.delete();
            }
        }
    }

    private static void releaseCodec(MediaCodec codec) {
        if (codec != null) {
            try {
                codec.stop();
            } catch (Exception ignored) {
            }
            try {
                codec.release();
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------------------
    // Muxer state / draining
    // ------------------------------------------------------------------

    private static final int DRAIN_NONE = 0;
    private static final int DRAIN_PROGRESS = 1;
    private static final int DRAIN_EOS = 2;

    /** An encoded output buffer held until the muxer has started. */
    private static class Pending {
        final MediaCodec codec;
        final boolean video;
        final int index;
        final MediaCodec.BufferInfo info;

        Pending(MediaCodec codec, boolean video, int index,
                MediaCodec.BufferInfo info) {
            this.codec = codec;
            this.video = video;
            this.index = index;
            this.info = info;
        }
    }

    private static class MuxState {
        final MediaMuxer muxer;
        boolean started = false;
        int videoTrack = -1;
        int audioTrack = -1;
        final List<Pending> pending = new ArrayList<Pending>();

        MuxState(MediaMuxer muxer) {
            this.muxer = muxer;
        }
    }

    /**
     * Drains one output buffer from a codec.
     *
     * @return DRAIN_NONE, DRAIN_PROGRESS, or DRAIN_EOS (progress and
     *         the end-of-stream buffer was received).
     */
    private static int drain(MediaCodec codec, boolean video, MuxState state,
                             long timeoutUs) throws Exception {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int index = codec.dequeueOutputBuffer(info, timeoutUs);
        if (index >= 0) {
            boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
            if (state.started) {
                writeSample(state, codec, video, index, info);
            } else {
                state.pending.add(new Pending(codec, video, index, info));
            }
            return eos ? DRAIN_EOS : DRAIN_PROGRESS;
        }
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            if (video) {
                if (state.videoTrack >= 0) {
                    throw new Exception(Strings.t("កម្មវិធីបង្កើតវីដេអូមានបញ្ហា។"));
                }
                state.videoTrack = state.muxer.addTrack(codec.getOutputFormat());
            } else {
                if (state.audioTrack >= 0) {
                    throw new Exception(Strings.t("កម្មវិធីរក្សាទុកសម្លេងមានបញ្ហា។"));
                }
                state.audioTrack = state.muxer.addTrack(codec.getOutputFormat());
            }
            maybeStartMuxer(state);
            return DRAIN_PROGRESS;
        }
        if (index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
            return DRAIN_PROGRESS;
        }
        return DRAIN_NONE;
    }

    /** Starts the muxer once both tracks are known; flushes held buffers. */
    private static void maybeStartMuxer(MuxState state) {
        if (state.started || state.videoTrack < 0 || state.audioTrack < 0) {
            return;
        }
        state.muxer.start();
        state.started = true;
        List<Pending> held = new ArrayList<Pending>(state.pending);
        state.pending.clear();
        Collections.sort(held, new Comparator<Pending>() {
            @Override
            public int compare(Pending a, Pending b) {
                if (a.info.presentationTimeUs < b.info.presentationTimeUs) {
                    return -1;
                }
                if (a.info.presentationTimeUs > b.info.presentationTimeUs) {
                    return 1;
                }
                return 0;
            }
        });
        for (Pending p : held) {
            writeSample(state, p.codec, p.video, p.index, p.info);
        }
    }

    private static void writeSample(MuxState state, MediaCodec codec, boolean video,
                                    int index, MediaCodec.BufferInfo info) {
        try {
            if (info.size > 0
                    && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                ByteBuffer buffer = codec.getOutputBuffer(index);
                if (buffer != null) {
                    buffer.position(info.offset);
                    buffer.limit(info.offset + info.size);
                    state.muxer.writeSampleData(
                            video ? state.videoTrack : state.audioTrack,
                            buffer, info);
                }
            }
        } finally {
            codec.releaseOutputBuffer(index, false);
        }
    }

    // ------------------------------------------------------------------
    // Feeders
    // ------------------------------------------------------------------

    /** Feeds the still image as YUV420 frames, one per second. */
    private static class VideoFeeder {
        final byte[] yPlane;
        final byte[] uPlane;
        final byte[] vPlane;
        final int width;
        final int height;
        final int totalFrames;
        int framesFed = 0;
        boolean eosQueued = false;

        VideoFeeder(byte[] yPlane, byte[] uPlane, byte[] vPlane,
                    int width, int height, int totalFrames) {
            this.yPlane = yPlane;
            this.uPlane = uPlane;
            this.vPlane = vPlane;
            this.width = width;
            this.height = height;
            this.totalFrames = totalFrames;
        }

        /** @return true if an input buffer was queued. */
        boolean feed(MediaCodec codec) throws Exception {
            int index = codec.dequeueInputBuffer(0);
            if (index < 0) {
                return false;
            }
            if (framesFed >= totalFrames) {
                long pts = (long) totalFrames * 1000000L;
                codec.queueInputBuffer(index, 0, 0, pts,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                eosQueued = true;
                return true;
            }
            Image image = codec.getInputImage(index);
            if (image == null) {
                throw new Exception(
                        Strings.t("ទូរស័ព្ទនេះបង្កើតវីដេអូបែបនេះមិនបានទេ។"));
            }
            Image.Plane[] planes = image.getPlanes();
            if (planes == null || planes.length < 3) {
                throw new Exception(
                        Strings.t("ទូរស័ព្ទនេះបង្កើតវីដេអូបែបនេះមិនបានទេ។"));
            }
            // COLOR_FormatYUV420Flexible: plane 0 = Y, 1 = U, 2 = V.
            fillPlane(planes[0], yPlane, width, height);
            fillPlane(planes[1], uPlane, width / 2, height / 2);
            fillPlane(planes[2], vPlane, width / 2, height / 2);

            // Each frame is a full second apart; make each a keyframe so
            // every second is independently decodable / seekable.
            try {
                Bundle params = new Bundle();
                params.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                codec.setParameters(params);
            } catch (Exception ignored) {
            }
            long pts = (long) framesFed * 1000000L;
            codec.queueInputBuffer(index, 0, 0, pts, 0);
            framesFed++;
            return true;
        }
    }

    /** Copies a plane into an encoder Image plane, honoring strides. */
    private static void fillPlane(Image.Plane plane, byte[] data,
                                  int planeWidth, int planeHeight) {
        ByteBuffer buffer = plane.getBuffer();
        int rowStride = plane.getRowStride();
        int pixelStride = plane.getPixelStride();
        buffer.clear();
        if (pixelStride == 1) {
            for (int row = 0; row < planeHeight; row++) {
                buffer.position(row * rowStride);
                buffer.put(data, row * planeWidth, planeWidth);
            }
        } else {
            for (int row = 0; row < planeHeight; row++) {
                int rowBase = row * rowStride;
                int dataBase = row * planeWidth;
                for (int col = 0; col < planeWidth; col++) {
                    buffer.put(rowBase + col * pixelStride, data[dataBase + col]);
                }
            }
        }
    }

    /** Feeds PCM chunks to the AAC encoder with exact timestamps. */
    private static class AudioFeeder {
        final AudioEngine.Pcm audio;
        final int totalFrames;
        int framesFed = 0;
        boolean eosQueued = false;

        AudioFeeder(AudioEngine.Pcm audio) {
            this.audio = audio;
            this.totalFrames = audio.data.length / audio.channels;
        }

        /** @return true if an input buffer was queued. */
        boolean feed(MediaCodec codec) throws Exception {
            int index = codec.dequeueInputBuffer(0);
            if (index < 0) {
                return false;
            }
            if (framesFed >= totalFrames) {
                long pts = (long) totalFrames * 1000000L / audio.sampleRate;
                codec.queueInputBuffer(index, 0, 0, pts,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                eosQueued = true;
                return true;
            }
            ByteBuffer in = codec.getInputBuffer(index);
            if (in == null) {
                throw new Exception(Strings.t("កម្មវិធីរក្សាទុកសម្លេងមានបញ្ហា។"));
            }
            int maxFramesByBuffer = in.capacity() / (audio.channels * 2);
            if (maxFramesByBuffer <= 0) {
                throw new Exception(Strings.t("កម្មវិធីរក្សាទុកសម្លេងមានបញ្ហា។"));
            }
            int chunkFrames = Math.min(4096,
                    Math.min(maxFramesByBuffer, totalFrames - framesFed));
            in.clear();
            in.order(ByteOrder.nativeOrder());
            ShortBuffer sb = in.asShortBuffer();
            sb.put(audio.data, framesFed * audio.channels,
                    chunkFrames * audio.channels);
            long pts = (long) framesFed * 1000000L / audio.sampleRate;
            codec.queueInputBuffer(index, 0, chunkFrames * audio.channels * 2, pts, 0);
            framesFed += chunkFrames;
            return true;
        }
    }

    // ------------------------------------------------------------------
    // Image loading and YUV conversion
    // ------------------------------------------------------------------

    /**
     * Loads the image, applies EXIF rotation if present, and returns a
     * bitmap center-cropped/scaled to encoder dimensions. When both
     * target dimensions are &gt; 0 the result is exactly that size
     * (each clamped to 240..1920 and made even); otherwise the long
     * side is at most 720, both dimensions even and at least 240.
     */
    private static Bitmap loadBitmap(Context ctx, Uri uri,
                                     int targetWidth, int targetHeight)
            throws Exception {
        boolean exactSize = targetWidth > 0 && targetHeight > 0;
        // Bounds first, to choose a downsampling factor.
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        InputStream in = null;
        try {
            in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) {
                throw new Exception(Strings.t("បើករូបភាពមិនបានទេ។"));
            }
            BitmapFactory.decodeStream(in, null, bounds);
        } catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().startsWith(Strings.t("បើករូបភាព"))) {
                throw e;
            }
            throw new Exception(Strings.t("អានរូបភាពមិនបានទេ៖ ")
                    + e.getMessage(), e);
        } finally {
            closeQuietly(in);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new Exception(Strings.t("ឯកសារនេះមិនមែនជារូបភាពដែលគាំទ្រទេ។"));
        }

        // Decode at least as large as the output's long side, so an
        // explicit 1080p target is not built from a 720p decode,
        // but never full-size: a 50 MP photo is downsampled first.
        // GIF: BitmapFactory decodes the first frame only; the
        // screen labels this honestly.
        int decodeLongSide = exactSize
                ? Math.max(clampTargetDimension(targetWidth),
                        clampTargetDimension(targetHeight))
                : MAX_LONG_SIDE;
        int sampleSize = FileLogic.sampleSizeFor(
                bounds.outWidth, bounds.outHeight, decodeLongSide);

        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sampleSize;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap decoded = null;
        in = null;
        try {
            in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) {
                throw new Exception(Strings.t("បើករូបភាពមិនបានទេ។"));
            }
            decoded = BitmapFactory.decodeStream(in, null, opts);
        } finally {
            closeQuietly(in);
        }
        if (decoded == null) {
            throw new Exception(Strings.t("បើករូបភាពមិនបានទេ។"));
        }

        decoded = applyExifRotation(ctx, uri, decoded);

        int srcW = decoded.getWidth();
        int srcH = decoded.getHeight();
        int targetW;
        int targetH;
        if (exactSize) {
            targetW = clampTargetDimension(targetWidth);
            targetH = clampTargetDimension(targetHeight);
        } else {
            int srcLong = Math.max(srcW, srcH);
            double scale;
            if (srcLong > MAX_LONG_SIDE) {
                scale = (double) MAX_LONG_SIDE / srcLong;
            } else if (srcLong < MIN_DIMENSION) {
                scale = (double) MIN_DIMENSION / srcLong;
            } else {
                scale = 1.0;
            }
            targetW = evenClamp((int) Math.round(srcW * scale));
            targetH = evenClamp((int) Math.round(srcH * scale));
        }

        if (targetW == srcW && targetH == srcH) {
            // Already exact size; still copy so the caller can recycle
            // a bitmap it owns outright.
            Bitmap copy = decoded.copy(Bitmap.Config.ARGB_8888, false);
            decoded.recycle();
            if (copy == null) {
                throw new Exception(Strings.t("រៀបចំរូបភាពមិនបានទេ។"));
            }
            return copy;
        }

        // Center-crop source to the target aspect ratio, then scale.
        double targetAspect = (double) targetW / targetH;
        int cropW = srcW;
        int cropH = srcH;
        if ((double) srcW / srcH > targetAspect) {
            cropW = Math.max(1, (int) Math.round(srcH * targetAspect));
        } else {
            cropH = Math.max(1, (int) Math.round(srcW / targetAspect));
        }
        int left = (srcW - cropW) / 2;
        int top = (srcH - cropH) / 2;

        Bitmap target = Bitmap.createBitmap(targetW, targetH,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(target);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        canvas.drawBitmap(decoded,
                new Rect(left, top, left + cropW, top + cropH),
                new Rect(0, 0, targetW, targetH), paint);
        decoded.recycle();
        return target;
    }

    /** Explicit target dimension: clamped to [240, 1920], made even. */
    private static int clampTargetDimension(int value) {
        int clamped = Math.max(MIN_DIMENSION,
                Math.min(MAX_TARGET_DIMENSION, value));
        return (clamped / 2) * 2;
    }

    /**
     * Video bitrate scaled by pixel count from the 720p baseline
     * (1280x720 = 2.5 Mbps, so 1920x1080 &asymp; 5.6 Mbps),
     * clamped to 0.4..8 Mbps.
     */
    private static int bitRateForSize(int width, int height) {
        double pixels = (double) width * (double) height;
        long bitRate = Math.round(VIDEO_BIT_RATE * pixels / (1280.0 * 720.0));
        if (bitRate < 400000L) {
            bitRate = 400000L;
        }
        if (bitRate > 8000000L) {
            bitRate = 8000000L;
        }
        return (int) bitRate;
    }

    /** Even dimension, clamped to [240, 720]. */
    private static int evenClamp(int value) {
        int even = (value / 2) * 2;
        if (even < MIN_DIMENSION) {
            even = MIN_DIMENSION;
        }
        if (even > MAX_LONG_SIDE) {
            even = MAX_LONG_SIDE;
        }
        return even;
    }

    /** Applies EXIF orientation (rotate + mirror); best-effort. */
    private static Bitmap applyExifRotation(Context ctx, Uri uri, Bitmap bitmap) {
        InputStream in = null;
        try {
            in = ctx.getContentResolver().openInputStream(uri);
            if (in == null) {
                return bitmap;
            }
            ExifInterface exif = new ExifInterface(in);
            int orientation = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL);
            // All 8 orientations, including mirrored (2,4,5,7):
            // rotate-only left those images mirrored.
            int[] tr = FileLogic.exifTransform(orientation);
            if (tr[0] == 0 && tr[1] == 0) return bitmap;
            Matrix matrix = new Matrix();
            matrix.postRotate(tr[0]);
            if (tr[1] == 1) matrix.postScale(-1f, 1f);
            Bitmap rotated = Bitmap.createBitmap(bitmap, 0, 0,
                    bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (rotated != bitmap) {
                bitmap.recycle();
            }
            return rotated;
        } catch (Exception e) {
            // EXIF is optional; keep the unrotated bitmap.
            return bitmap;
        } finally {
            closeQuietly(in);
        }
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * Converts an ARGB bitmap to YUV420 planar (BT.601 limited range),
     * chroma subsampled by averaging each 2x2 block. Width and height
     * must be even.
     */
    private static void convertToYuv420(Bitmap bitmap, byte[] yPlane,
                                        byte[] uPlane, byte[] vPlane) {
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);

        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            int r = (p >> 16) & 0xFF;
            int g = (p >> 8) & 0xFF;
            int b = p & 0xFF;
            int y = ((66 * r + 129 * g + 25 * b + 128) >> 8) + 16;
            yPlane[i] = (byte) clamp255(y);
        }
        int chromaWidth = width / 2;
        for (int by = 0; by < height / 2; by++) {
            for (int bx = 0; bx < chromaWidth; bx++) {
                int base = (by * 2) * width + bx * 2;
                int r = 0;
                int g = 0;
                int b = 0;
                for (int dy = 0; dy < 2; dy++) {
                    for (int dx = 0; dx < 2; dx++) {
                        int p = pixels[base + dy * width + dx];
                        r += (p >> 16) & 0xFF;
                        g += (p >> 8) & 0xFF;
                        b += p & 0xFF;
                    }
                }
                r /= 4;
                g /= 4;
                b /= 4;
                int u = ((-38 * r - 74 * g + 112 * b + 128) >> 8) + 128;
                int v = ((112 * r - 94 * g - 18 * b + 128) >> 8) + 128;
                int idx = by * chromaWidth + bx;
                uPlane[idx] = (byte) clamp255(u);
                vPlane[idx] = (byte) clamp255(v);
            }
        }
    }

    private static int clamp255(int value) {
        if (value < 0) {
            return 0;
        }
        if (value > 255) {
            return 255;
        }
        return value;
    }
}
