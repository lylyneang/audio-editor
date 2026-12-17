package com.lyly.audioeditor;

import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.ShortBuffer;
import java.util.Arrays;
import java.util.Locale;

/**
 * Audio decoding / encoding and pure-PCM editing operations.
 *
 * <p>PCM data is always interleaved signed 16-bit samples:
 * frame 0 channel 0, frame 0 channel 1, frame 1 channel 0, ...
 * All editing operations return a new {@link Pcm} and never modify
 * their inputs. No external dependencies; minSdk 24 APIs only.</p>
 */
public class AudioEngine {

    /** Maximum decoded length accepted by {@link #decode}. */
    private static final long MAX_DURATION_SEC = 60L * 60L; // 60 minutes
    /** Absolute sample cap, protects against absurd channel/rate combos. */
    private static final long MAX_SAMPLES = 200000000L; // ~400 MB PCM ceiling for 4 GB phones
    private static final long NO_PROGRESS_TIMEOUT_MS = 30000L;

    /** Interleaved 16-bit PCM audio. */
    public static class Pcm {
        public int sampleRate;
        public int channels;
        /** Interleaved 16-bit samples. */
        public short[] data;

        public Pcm(int sampleRate, int channels, short[] data) {
            this.sampleRate = sampleRate;
            this.channels = channels;
            this.data = (data != null) ? data : new short[0];
        }

        public double durationSec() {
            if (sampleRate <= 0 || channels <= 0 || data == null) {
                return 0.0;
            }
            return (double) (data.length / channels) / (double) sampleRate;
        }
    }

    private AudioEngine() {
    }

    // ------------------------------------------------------------------
    // Decoding
    // ------------------------------------------------------------------

    /**
     * Decodes the first audio track of the given file (audio file or
     * video file) to interleaved 16-bit PCM using MediaExtractor +
     * MediaCodec.
     *
     * @throws Exception with a clear message if there is no audio track,
     *                   the format is unsupported, or the audio is longer
     *                   than 60 minutes.
     */
    public static Pcm decode(Context ctx, Uri uri) throws Exception {
        if (ctx == null || uri == null) {
            throw new Exception(Strings.t("មិនបានជ្រើសឯកសារសម្លេងទេ។"));
        }
        ParcelFileDescriptor pfd = null;
        MediaExtractor extractor = null;
        MediaCodec codec = null;
        try {
            try {
                pfd = ctx.getContentResolver().openFileDescriptor(uri, "r");
            } catch (Exception e) {
                throw new Exception(Strings.t("បើកឯកសារមិនបានទេ៖ ") + e.getMessage(), e);
            }
            if (pfd == null) {
                throw new Exception(Strings.t("បើកឯកសារមិនបានទេ។"));
            }
            extractor = new MediaExtractor();
            try {
                extractor.setDataSource(pfd.getFileDescriptor());
            } catch (Exception e) {
                throw new Exception(Strings.t("ឯកសារមិនគាំទ្រ ឬខូច។"), e);
            }

            int trackIndex = -1;
            MediaFormat trackFormat = null;
            String mime = null;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String m = null;
                try {
                    m = f.getString(MediaFormat.KEY_MIME);
                } catch (Exception ignored) {
                }
                if (m != null && m.startsWith("audio/")) {
                    trackIndex = i;
                    trackFormat = f;
                    mime = m;
                    break;
                }
            }
            if (trackIndex < 0 || trackFormat == null) {
                throw new Exception(Strings.t("រកមិនឃើញសម្លេងក្នុងឯកសារនេះទេ។"));
            }
            extractor.selectTrack(trackIndex);

            int sampleRate = getIntOr(trackFormat, MediaFormat.KEY_SAMPLE_RATE, 44100);
            int channels = getIntOr(trackFormat, MediaFormat.KEY_CHANNEL_COUNT, 2);
            int pcmEncoding = getIntOr(trackFormat, MediaFormat.KEY_PCM_ENCODING,
                    AudioFormat.ENCODING_PCM_16BIT);
            if (sampleRate <= 0) {
                sampleRate = 44100;
            }
            if (channels <= 0 || channels > 8) {
                throw new Exception(Strings.t("ចំនួនឆានែលមិនគាំទ្រ៖ ") + channels);
            }

            try {
                codec = MediaCodec.createDecoderByType(mime);
            } catch (Exception e) {
                throw new Exception(Strings.t("ទូរស័ព្ទគ្មានកម្មវិធីបើកទម្រង់សម្លេង ") + mime + Strings.t(" ទេ។"), e);
            }
            try {
                codec.configure(trackFormat, null, null, 0);
                codec.start();
            } catch (Exception e) {
                throw new Exception(Strings.t("ចាប់ផ្តើមបើកសម្លេង ") + mime + Strings.t(" មិនបានទេ។"), e);
            }

            short[] buffer = new short[1 << 16];
            int sampleCount = 0;
            boolean inputEos = false;
            boolean outputEos = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long lastProgress = System.currentTimeMillis();

            while (!outputEos) {
                boolean progressed = false;

                if (!inputEos) {
                    int inIndex = codec.dequeueInputBuffer(10000);
                    if (inIndex >= 0) {
                        progressed = true;
                        ByteBuffer in = codec.getInputBuffer(inIndex);
                        if (in == null) {
                            throw new Exception(Strings.t("កម្មវិធីបើកសម្លេងមានបញ្ហា។"));
                        }
                        in.clear();
                        int size = extractor.readSampleData(in, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputEos = true;
                        } else {
                            long pts = extractor.getSampleTime();
                            codec.queueInputBuffer(inIndex, 0, size, Math.max(0L, pts), 0);
                            extractor.advance();
                        }
                    }
                }

                int outIndex = codec.dequeueOutputBuffer(info, 10000);
                if (outIndex >= 0) {
                    progressed = true;
                    if (info.size > 0
                            && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ByteBuffer out = codec.getOutputBuffer(outIndex);
                        if (out != null) {
                            out.position(info.offset);
                            out.limit(info.offset + info.size);
                            out.order(ByteOrder.nativeOrder());

                            // Work out how many interleaved samples this is.
                            int incoming;
                            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                incoming = info.size / 4;
                            } else if (pcmEncoding == AudioFormat.ENCODING_PCM_8BIT) {
                                incoming = info.size;
                            } else {
                                // 16-bit is the default / expected encoding.
                                incoming = info.size / 2;
                            }
                            // Only whole frames.
                            if (channels > 0) {
                                incoming -= (incoming % channels);
                            }

                            long totalAfter = (long) sampleCount + incoming;
                            long framesAfter = (channels > 0)
                                    ? totalAfter / channels : totalAfter;
                            if (framesAfter > (MAX_DURATION_SEC + 1) * (long) sampleRate
                                    || totalAfter > MAX_SAMPLES) {
                                codec.releaseOutputBuffer(outIndex, false);
                                throw new Exception(
                                        Strings.t("ឯកសារវែងពេក កែមិនបានទេ។ សូមប្រើឯកសារខ្លីជាងនេះ។"));
                            }
                            buffer = ensureCapacity(buffer, sampleCount + incoming);

                            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                FloatBuffer fb = out.asFloatBuffer();
                                for (int i = 0; i < incoming; i++) {
                                    float v = fb.get(i);
                                    if (Float.isNaN(v)) {
                                        v = 0f;
                                    }
                                    buffer[sampleCount + i] =
                                            clampShort(Math.round(v * 32767f));
                                }
                            } else if (pcmEncoding == AudioFormat.ENCODING_PCM_8BIT) {
                                for (int i = 0; i < incoming; i++) {
                                    int unsigned = out.get(info.offset + i) & 0xFF;
                                    buffer[sampleCount + i] =
                                            clampShort((unsigned - 128) << 8);
                                }
                            } else {
                                ShortBuffer sb = out.asShortBuffer();
                                sb.get(buffer, sampleCount, incoming);
                            }
                            sampleCount += incoming;
                        }
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    codec.releaseOutputBuffer(outIndex, false);
                    if (eos) {
                        outputEos = true;
                    }
                } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    progressed = true;
                    MediaFormat outFormat = codec.getOutputFormat();
                    int sr = getIntOr(outFormat, MediaFormat.KEY_SAMPLE_RATE, sampleRate);
                    int ch = getIntOr(outFormat, MediaFormat.KEY_CHANNEL_COUNT, channels);
                    int enc = getIntOr(outFormat, MediaFormat.KEY_PCM_ENCODING, pcmEncoding);
                    if (sr > 0) {
                        sampleRate = sr;
                    }
                    if (ch > 0 && ch <= 8) {
                        channels = ch;
                    }
                    pcmEncoding = enc;
                } else if (outIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                    progressed = true;
                }

                if (progressed) {
                    lastProgress = System.currentTimeMillis();
                } else if (System.currentTimeMillis() - lastProgress
                        > NO_PROGRESS_TIMEOUT_MS) {
                    throw new Exception(Strings.t("បើកសម្លេងយូរពេក បានឈប់។ សូមសាកឯកសារខ្លីជាងនេះ។"));
                }
            }

            if (sampleCount == 0) {
                throw new Exception(Strings.t("រកសម្លេងក្នុងឯកសារនេះមិនឃើញទេ។"));
            }
            // Trim to whole frames.
            sampleCount -= (sampleCount % channels);
            short[] data = (buffer.length == sampleCount)
                    ? buffer : Arrays.copyOf(buffer, sampleCount);
            return new Pcm(sampleRate, channels, data);
        } catch (OutOfMemoryError e) {
            throw new Exception(
                    Strings.t("ឯកសារវែងពេកសម្រាប់ទូរស័ព្ទនេះ (អង្គចងចាំមិនគ្រប់)។ សូមប្រើឯកសារខ្លីជាងនេះ។"), e);
        } catch (Exception e) {
            // Re-throw our own clear messages unchanged; wrap codec errors.
            if (e.getMessage() != null && e.getMessage().length() > 0
                    && !(e instanceof MediaCodec.CodecException)) {
                throw e;
            }
            throw new Exception(Strings.t("បើកសម្លេងមិនបានទេ៖ ") + e.getMessage(), e);
        } finally {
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
            if (extractor != null) {
                try {
                    extractor.release();
                } catch (Exception ignored) {
                }
            }
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /**
     * Returns the duration in seconds of the first audio track, or -1
     * if it cannot be determined. Never throws.
     */
    public static double probeDurationSec(Context ctx, Uri uri) {
        if (ctx == null || uri == null) {
            return -1;
        }
        ParcelFileDescriptor pfd = null;
        MediaExtractor extractor = null;
        try {
            pfd = ctx.getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) {
                return -1;
            }
            extractor = new MediaExtractor();
            extractor.setDataSource(pfd.getFileDescriptor());
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat f = extractor.getTrackFormat(i);
                String m = null;
                try {
                    m = f.getString(MediaFormat.KEY_MIME);
                } catch (Exception ignored) {
                }
                if (m != null && m.startsWith("audio/")) {
                    try {
                        long durationUs = f.getLong(MediaFormat.KEY_DURATION);
                        if (durationUs > 0) {
                            return durationUs / 1000000.0;
                        }
                    } catch (Exception ignored) {
                    }
                    return -1;
                }
            }
            return -1;
        } catch (Exception e) {
            return -1;
        } finally {
            if (extractor != null) {
                try {
                    extractor.release();
                } catch (Exception ignored) {
                }
            }
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // AAC encoding (M4A / MP4 container)
    // ------------------------------------------------------------------

    /**
     * Encodes PCM as AAC-LC in an MPEG-4 (.m4a) file:
     * 128 kbps stereo, 96 kbps mono. Non-standard sample rates are
     * resampled to 44.1 kHz and more than 2 channels are downmixed
     * to stereo first. On failure the partial file is deleted.
     */
    public static void encodeAac(Pcm pcm, File out) throws Exception {
        if (pcm == null || pcm.data == null || pcm.data.length == 0) {
            throw new Exception(Strings.t("គ្មានសម្លេងសម្រាប់រក្សាទុកទេ (ឯកសារទទេ)។"));
        }
        if (out == null) {
            throw new Exception(Strings.t("គ្មានឯកសារចេញទេ។"));
        }
        Pcm prepared = prepareForAac(pcm);
        int sampleRate = prepared.sampleRate;
        int channels = prepared.channels;
        int totalFrames = prepared.data.length / channels;

        File parent = out.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        if (out.exists()) {
            out.delete();
        }

        MediaCodec codec = null;
        MediaMuxer muxer = null;
        boolean muxerStarted = false;
        boolean success = false;
        try {
            MediaFormat format = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, channels == 2 ? 128000 : 96000);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32768);

            try {
                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                codec.start();
            } catch (Exception e) {
                throw new Exception(Strings.t("ចាប់ផ្តើមរក្សាទុកសម្លេងមិនបានទេ៖ ") + e.getMessage(), e);
            }
            try {
                muxer = new MediaMuxer(out.getAbsolutePath(),
                        MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            } catch (Exception e) {
                throw new Exception(Strings.t("បង្កើតឯកសារចេញមិនបានទេ៖ ") + e.getMessage(), e);
            }

            int trackIndex = -1;
            int framesFed = 0;
            boolean inputEos = false;
            boolean outputEos = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            long lastProgress = System.currentTimeMillis();

            while (!outputEos) {
                boolean progressed = false;

                if (!inputEos) {
                    int inIndex = codec.dequeueInputBuffer(10000);
                    if (inIndex >= 0) {
                        progressed = true;
                        ByteBuffer in = codec.getInputBuffer(inIndex);
                        if (in == null) {
                            throw new Exception(Strings.t("កម្មវិធីរក្សាទុកសម្លេងមានបញ្ហា។"));
                        }
                        if (framesFed >= totalFrames) {
                            long pts = (long) totalFrames * 1000000L / sampleRate;
                            codec.queueInputBuffer(inIndex, 0, 0, pts,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputEos = true;
                        } else {
                            int maxFramesByBuffer = in.capacity() / (channels * 2);
                            if (maxFramesByBuffer <= 0) {
                                throw new Exception(Strings.t("កម្មវិធីរក្សាទុកសម្លេងមានបញ្ហា។"));
                            }
                            int chunkFrames = Math.min(4096,
                                    Math.min(maxFramesByBuffer, totalFrames - framesFed));
                            in.clear();
                            in.order(ByteOrder.nativeOrder());
                            ShortBuffer sb = in.asShortBuffer();
                            sb.put(prepared.data, framesFed * channels,
                                    chunkFrames * channels);
                            long pts = (long) framesFed * 1000000L / sampleRate;
                            codec.queueInputBuffer(inIndex, 0,
                                    chunkFrames * channels * 2, pts, 0);
                            framesFed += chunkFrames;
                        }
                    }
                }

                int outIndex = codec.dequeueOutputBuffer(info, 10000);
                if (outIndex >= 0) {
                    progressed = true;
                    if (info.size > 0
                            && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        if (!muxerStarted) {
                            throw new Exception(
                                    Strings.t("កម្មវិធីរក្សាទុកសម្លេងមានបញ្ហា។"));
                        }
                        ByteBuffer encoded = codec.getOutputBuffer(outIndex);
                        if (encoded != null) {
                            encoded.position(info.offset);
                            encoded.limit(info.offset + info.size);
                            muxer.writeSampleData(trackIndex, encoded, info);
                        }
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    codec.releaseOutputBuffer(outIndex, false);
                    if (eos) {
                        outputEos = true;
                    }
                } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    progressed = true;
                    if (muxerStarted) {
                        throw new Exception(Strings.t("កម្មវិធីរក្សាទុកសម្លេងមានបញ្ហា។"));
                    }
                    trackIndex = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                } else if (outIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                    progressed = true;
                }

                if (progressed) {
                    lastProgress = System.currentTimeMillis();
                } else if (System.currentTimeMillis() - lastProgress
                        > NO_PROGRESS_TIMEOUT_MS) {
                    throw new Exception(Strings.t("រក្សាទុកសម្លេងយូរពេក បានឈប់។"));
                }
            }

            if (!muxerStarted) {
                throw new Exception(Strings.t("រក្សាទុកសម្លេងមិនបានទេ។"));
            }
            muxer.stop();
            muxerStarted = false;
            success = true;
        } catch (OutOfMemoryError e) {
            throw new Exception(Strings.t("អង្គចងចាំមិនគ្រប់សម្រាប់រក្សាទុកសម្លេងនេះទេ។"), e);
        } catch (Exception e) {
            if (e.getMessage() != null && e.getMessage().length() > 0
                    && !(e instanceof MediaCodec.CodecException)) {
                throw e;
            }
            throw new Exception(Strings.t("រក្សាទុកសម្លេងមិនបានទេ៖ ") + e.getMessage(), e);
        } finally {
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
            if (muxer != null) {
                // If muxerStarted is still true here, stop() was never
                // reached cleanly; release() alone is the safe teardown.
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

    /**
     * Returns PCM the AAC encoder can accept directly: 1 or 2 channels
     * and a standard AAC sample rate (otherwise resampled to 44.1 kHz).
     */
    private static Pcm prepareForAac(Pcm pcm) {
        int channels = (pcm.channels == 1) ? 1 : 2;
        int rate = isStandardAacRate(pcm.sampleRate) ? pcm.sampleRate : 44100;
        if (rate == pcm.sampleRate && channels == pcm.channels) {
            return pcm;
        }
        return resample(pcm, rate, channels);
    }

    private static boolean isStandardAacRate(int rate) {
        switch (rate) {
            case 8000:
            case 11025:
            case 12000:
            case 16000:
            case 22050:
            case 24000:
            case 32000:
            case 44100:
            case 48000:
                return true;
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------
    // Pure PCM operations
    // ------------------------------------------------------------------

    /**
     * Resamples with linear interpolation and converts between mono
     * and stereo (other channel counts: extra channels are dropped,
     * missing channels duplicate the last source channel, downmix to
     * mono averages all channels).
     */
    public static Pcm resample(Pcm in, int targetRate, int targetChannels) {
        checkPcm(in);
        if (targetRate <= 0) {
            throw new IllegalArgumentException("Target sample rate must be positive.");
        }
        if (targetChannels <= 0 || targetChannels > 8) {
            throw new IllegalArgumentException("Target channel count must be 1-8.");
        }
        int inChannels = in.channels;
        int inFrames = in.data.length / inChannels;
        if (inFrames == 0) {
            return new Pcm(targetRate, targetChannels, new short[0]);
        }
        if (in.sampleRate == targetRate && inChannels == targetChannels) {
            return new Pcm(targetRate, targetChannels,
                    Arrays.copyOf(in.data, inFrames * inChannels));
        }
        int outFrames = (int) Math.max(1L,
                Math.round((double) inFrames * targetRate / in.sampleRate));
        short[] out = new short[outFrames * targetChannels];
        double step = (double) in.sampleRate / (double) targetRate;
        float[] interpolated = new float[inChannels];

        for (int i = 0; i < outFrames; i++) {
            double pos = i * step;
            int frame0 = (int) pos;
            if (frame0 >= inFrames - 1) {
                frame0 = inFrames - 1;
                for (int c = 0; c < inChannels; c++) {
                    interpolated[c] = in.data[frame0 * inChannels + c];
                }
            } else {
                float frac = (float) (pos - frame0);
                for (int c = 0; c < inChannels; c++) {
                    float a = in.data[frame0 * inChannels + c];
                    float b = in.data[(frame0 + 1) * inChannels + c];
                    interpolated[c] = a + (b - a) * frac;
                }
            }
            for (int c = 0; c < targetChannels; c++) {
                float v;
                if (targetChannels == 1 && inChannels > 1) {
                    float sum = 0f;
                    for (int sc = 0; sc < inChannels; sc++) {
                        sum += interpolated[sc];
                    }
                    v = sum / inChannels;
                } else if (inChannels == 1) {
                    v = interpolated[0];
                } else {
                    v = interpolated[Math.min(c, inChannels - 1)];
                }
                out[i * targetChannels + c] = clampShort(Math.round(v));
            }
        }
        return new Pcm(targetRate, targetChannels, out);
    }

    /** Returns the slice [startSec, endSec), clamped to the audio. */
    public static Pcm trim(Pcm in, double startSec, double endSec) {
        checkPcm(in);
        int frames = in.data.length / in.channels;
        int startFrame = clampFrame(startSec, in.sampleRate, frames);
        int endFrame = clampFrame(endSec, in.sampleRate, frames);
        if (endFrame <= startFrame) {
            return new Pcm(in.sampleRate, in.channels, new short[0]);
        }
        short[] out = Arrays.copyOfRange(in.data,
                startFrame * in.channels, endFrame * in.channels);
        return new Pcm(in.sampleRate, in.channels, out);
    }

    /** Appends b after a; b is resampled to a's rate/channels first. */
    public static Pcm concat(Pcm a, Pcm b) {
        checkPcm(a);
        checkPcm(b);
        Pcm bb = resample(b, a.sampleRate, a.channels);
        int aSamples = (a.data.length / a.channels) * a.channels;
        short[] out = new short[aSamples + bb.data.length];
        System.arraycopy(a.data, 0, out, 0, aSamples);
        System.arraycopy(bb.data, 0, out, aSamples, bb.data.length);
        return new Pcm(a.sampleRate, a.channels, out);
    }

    /**
     * Mixes a and b with per-source volume factors. b is resampled to
     * a's rate/channels; the result is as long as the longer input and
     * samples are clamped to 16-bit range.
     */
    public static Pcm mix(Pcm a, Pcm b, double volA, double volB) {
        checkPcm(a);
        checkPcm(b);
        checkFinite(volA, "volA");
        checkFinite(volB, "volB");
        Pcm bb = resample(b, a.sampleRate, a.channels);
        int channels = a.channels;
        int aFrames = a.data.length / channels;
        int bFrames = bb.data.length / channels;
        int outFrames = Math.max(aFrames, bFrames);
        short[] out = new short[outFrames * channels];
        for (int i = 0; i < outFrames * channels; i++) {
            double va = (i < aFrames * channels) ? a.data[i] * volA : 0.0;
            double vb = (i < bFrames * channels) ? bb.data[i] * volB : 0.0;
            out[i] = clampShort(Math.round(va + vb));
        }
        return new Pcm(a.sampleRate, channels, out);
    }

    /**
     * Inserts ins into base at atSec (clamped to the base length);
     * ins is resampled to base's rate/channels first.
     */
    public static Pcm insert(Pcm base, Pcm ins, double atSec) {
        checkPcm(base);
        checkPcm(ins);
        Pcm ii = resample(ins, base.sampleRate, base.channels);
        int channels = base.channels;
        int baseFrames = base.data.length / channels;
        int atFrame = clampFrame(atSec, base.sampleRate, baseFrames);
        short[] out = new short[baseFrames * channels + ii.data.length];
        System.arraycopy(base.data, 0, out, 0, atFrame * channels);
        System.arraycopy(ii.data, 0, out, atFrame * channels, ii.data.length);
        System.arraycopy(base.data, atFrame * channels, out,
                atFrame * channels + ii.data.length,
                (baseFrames - atFrame) * channels);
        return new Pcm(base.sampleRate, channels, out);
    }

    /** Multiplies every sample by factor, clamped to 16-bit range. */
    public static Pcm gain(Pcm in, double factor) {
        checkPcm(in);
        checkFinite(factor, "factor");
        int samples = (in.data.length / in.channels) * in.channels;
        short[] out = new short[samples];
        for (int i = 0; i < samples; i++) {
            out[i] = clampShort(Math.round(in.data[i] * factor));
        }
        return new Pcm(in.sampleRate, in.channels, out);
    }

    /**
     * Applies linear fade-in / fade-out ramps. Each fade length is
     * clamped to the audio duration; negative or NaN lengths are
     * treated as 0 (no fade on that side). The first sample of a
     * fade-in and the last sample of a fade-out are silent, samples
     * outside both ramps are unchanged, and where the ramps overlap
     * their gains multiply.
     */
    public static Pcm fade(Pcm in, double fadeInSec, double fadeOutSec) {
        checkPcm(in);
        int channels = in.channels;
        int frames = in.data.length / channels;
        short[] out = new short[frames * channels];
        int fadeInFrames = clampSecToFrames(fadeInSec, in.sampleRate, frames);
        int fadeOutFrames = clampSecToFrames(fadeOutSec, in.sampleRate, frames);
        for (int f = 0; f < frames; f++) {
            double gain = 1.0;
            if (fadeInFrames > 0 && f < fadeInFrames) {
                gain *= (double) f / (double) fadeInFrames;
            }
            int fromEnd = frames - 1 - f;
            if (fadeOutFrames > 0 && fromEnd < fadeOutFrames) {
                gain *= (double) fromEnd / (double) fadeOutFrames;
            }
            for (int c = 0; c < channels; c++) {
                int idx = f * channels + c;
                out[idx] = (gain == 1.0) ? in.data[idx]
                        : clampShort(Math.round(in.data[idx] * gain));
            }
        }
        return new Pcm(in.sampleRate, channels, out);
    }

    /** Maximum absolute sample value, 0..32768 (0 for silence/empty). */
    public static int peak(Pcm in) {
        checkPcm(in);
        int samples = (in.data.length / in.channels) * in.channels;
        int max = 0;
        for (int i = 0; i < samples; i++) {
            int v = Math.abs((int) in.data[i]);
            if (v > max) {
                max = v;
            }
        }
        return max;
    }

    /**
     * Scales the audio so its peak reaches {@code targetPeak}, a
     * fraction of full scale clamped to 0.1..1.0 (1.0 = peak 32767).
     * Silence (or empty audio) is returned as an unchanged copy.
     */
    public static Pcm normalize(Pcm in, double targetPeak) {
        checkPcm(in);
        checkFinite(targetPeak, "targetPeak");
        double target = Math.max(0.1, Math.min(1.0, targetPeak));
        int currentPeak = peak(in);
        if (currentPeak == 0) {
            return copyPcm(in);
        }
        return gain(in, target * 32767.0 / currentPeak);
    }

    /**
     * Appends b after a with a linear crossfade over the overlap:
     * b is resampled to a's rate/channels, the result is
     * a + b - crossfade long, and inside the overlap a fades out
     * while b fades in (gains sum to 1). The crossfade length is
     * clamped to the shorter input; 0 (or negative/NaN) is a plain
     * {@link #concat}.
     */
    public static Pcm crossfadeConcat(Pcm a, Pcm b, double crossfadeSec) {
        checkPcm(a);
        checkPcm(b);
        Pcm bb = resample(b, a.sampleRate, a.channels);
        int channels = a.channels;
        int aFrames = a.data.length / channels;
        int bFrames = bb.data.length / channels;
        int overlap = clampSecToFrames(crossfadeSec, a.sampleRate,
                Math.min(aFrames, bFrames));
        if (overlap == 0) {
            return concat(a, bb);
        }
        int outFrames = aFrames + bFrames - overlap;
        short[] out = new short[outFrames * channels];
        int overlapStart = aFrames - overlap;
        System.arraycopy(a.data, 0, out, 0, overlapStart * channels);
        for (int i = 0; i < overlap; i++) {
            double t = (i + 1.0) / (overlap + 1.0);
            for (int c = 0; c < channels; c++) {
                double va = a.data[(overlapStart + i) * channels + c] * (1.0 - t);
                double vb = bb.data[i * channels + c] * t;
                out[(overlapStart + i) * channels + c] =
                        clampShort(Math.round(va + vb));
            }
        }
        System.arraycopy(bb.data, overlap * channels, out,
                aFrames * channels, (bFrames - overlap) * channels);
        return new Pcm(a.sampleRate, channels, out);
    }

    /**
     * Joins parts in order, crossfading each join by
     * {@code crossfadeSec} (see {@link #crossfadeConcat}). A single
     * part is returned as a copy.
     *
     * @throws IllegalArgumentException if parts is null or empty.
     */
    public static Pcm concatMany(Pcm[] parts, double crossfadeSec) {
        if (parts == null || parts.length == 0) {
            throw new IllegalArgumentException(Strings.t("គ្មានសម្លេងសម្រាប់ភ្ជាប់ទេ។"));
        }
        checkPcm(parts[0]);
        Pcm result = copyPcm(parts[0]);
        for (int i = 1; i < parts.length; i++) {
            result = crossfadeConcat(result, parts[i], crossfadeSec);
        }
        return result;
    }

    /**
     * Mixes b over a starting {@code delaySec} after a starts, with
     * per-source volume factors. b is resampled to a's
     * rate/channels; the result is long enough to cover both, and
     * samples are clamped to 16-bit range. The delay is clamped to
     * &gt;= 0 (negative or NaN delay means b starts together with a;
     * b never starts before a).
     */
    public static Pcm mixDelayed(Pcm a, Pcm b, double volA, double volB,
                                 double delaySec) {
        checkPcm(a);
        checkPcm(b);
        checkFinite(volA, "volA");
        checkFinite(volB, "volB");
        if (Double.isInfinite(delaySec)) {
            throw new IllegalArgumentException("delaySec must be a finite number.");
        }
        Pcm bb = resample(b, a.sampleRate, a.channels);
        int channels = a.channels;
        int aFrames = a.data.length / channels;
        int bFrames = bb.data.length / channels;
        long delayFrames = (Double.isNaN(delaySec) || delaySec <= 0)
                ? 0L : Math.round(delaySec * a.sampleRate);
        long outFramesLong = Math.max((long) aFrames, delayFrames + bFrames);
        if (outFramesLong > (Integer.MAX_VALUE - 8) / channels) {
            throw new IllegalArgumentException(Strings.t("សម្លេងវែងពេក។"));
        }
        int outFrames = (int) outFramesLong;
        int delay = (int) delayFrames;
        short[] out = new short[outFrames * channels];
        for (int f = 0; f < outFrames; f++) {
            for (int c = 0; c < channels; c++) {
                double v = 0.0;
                if (f < aFrames) {
                    v += a.data[f * channels + c] * volA;
                }
                int bf = f - delay;
                if (bf >= 0 && bf < bFrames) {
                    v += bb.data[bf * channels + c] * volB;
                }
                out[f * channels + c] = clampShort(Math.round(v));
            }
        }
        return new Pcm(a.sampleRate, channels, out);
    }

    /**
     * Mixes any number of tracks, each scaled by its volume in
     * {@code vols}. The first track defines the sample rate and
     * channel count; the others are resampled to match. The result
     * is as long as the longest track, with samples clamped to
     * 16-bit range.
     *
     * @throws IllegalArgumentException if tracks is null/empty or
     *         vols does not have exactly one entry per track.
     */
    public static Pcm mixMany(Pcm[] tracks, double[] vols) {
        if (tracks == null || tracks.length == 0) {
            throw new IllegalArgumentException(Strings.t("គ្មានសម្លេងសម្រាប់លាយទេ។"));
        }
        if (vols == null || vols.length != tracks.length) {
            throw new IllegalArgumentException(
                    Strings.t("ចំនួនកម្រិតសម្លេងមិនត្រូវនឹងចំនួនសម្លេងទេ។"));
        }
        checkPcm(tracks[0]);
        int channels = tracks[0].channels;
        Pcm[] prepared = new Pcm[tracks.length];
        prepared[0] = tracks[0];
        int outFrames = tracks[0].data.length / channels;
        for (int i = 0; i < tracks.length; i++) {
            checkFinite(vols[i], "vols[" + i + "]");
            if (i > 0) {
                checkPcm(tracks[i]);
                prepared[i] = resample(tracks[i],
                        tracks[0].sampleRate, channels);
                outFrames = Math.max(outFrames,
                        prepared[i].data.length / channels);
            }
        }
        short[] out = new short[outFrames * channels];
        // Accumulate in chunks so long multi-track mixes do not need
        // a full-length double buffer.
        final int chunkSamples = 65536;
        double[] acc = new double[Math.min(chunkSamples, out.length)];
        for (int start = 0; start < out.length; start += chunkSamples) {
            int len = Math.min(chunkSamples, out.length - start);
            Arrays.fill(acc, 0, len, 0.0);
            for (int t = 0; t < prepared.length; t++) {
                if (vols[t] == 0.0) {
                    continue;
                }
                int trackSamples = (prepared[t].data.length / channels) * channels;
                int overlap = Math.min(len, trackSamples - start);
                for (int i = 0; i < overlap; i++) {
                    acc[i] += prepared[t].data[start + i] * vols[t];
                }
            }
            for (int i = 0; i < len; i++) {
                out[start + i] = clampShort(Math.round(acc[i]));
            }
        }
        return new Pcm(tracks[0].sampleRate, channels, out);
    }

    /**
     * Splits the audio into {@code parts} consecutive pieces of
     * near-equal length (frame counts differ by at most 1) covering
     * the whole audio with no samples lost: the pieces' frame
     * counts sum to the original frame count.
     *
     * @throws IllegalArgumentException if parts is outside 2..8.
     */
    public static Pcm[] splitEqual(Pcm in, int parts) {
        checkPcm(in);
        if (parts < 2 || parts > 8) {
            throw new IllegalArgumentException(
                    Strings.t("ចំនួនផ្នែកត្រូវនៅចន្លោះ 2 ដល់ 8។"));
        }
        int channels = in.channels;
        int frames = in.data.length / channels;
        int base = frames / parts;
        int remainder = frames % parts;
        Pcm[] out = new Pcm[parts];
        int startFrame = 0;
        for (int i = 0; i < parts; i++) {
            int partFrames = base + (i < remainder ? 1 : 0);
            short[] data = Arrays.copyOfRange(in.data,
                    startFrame * channels, (startFrame + partFrames) * channels);
            out[i] = new Pcm(in.sampleRate, channels, data);
            startFrame += partFrames;
        }
        return out;
    }

    /** Copy of a Pcm, trimmed to whole frames. */
    private static Pcm copyPcm(Pcm in) {
        int samples = (in.data.length / in.channels) * in.channels;
        return new Pcm(in.sampleRate, in.channels,
                Arrays.copyOf(in.data, samples));
    }

    /**
     * Seconds to a frame count clamped to [0, maxFrames];
     * negative or NaN seconds give 0.
     */
    private static int clampSecToFrames(double sec, int sampleRate,
                                        int maxFrames) {
        if (Double.isNaN(sec) || sec <= 0) {
            return 0;
        }
        long frames = Math.round(sec * sampleRate);
        if (frames > maxFrames) {
            return maxFrames;
        }
        return (int) frames;
    }

    /**
     * Basic noise cleanup: a one-pole high-pass filter at ~80 Hz
     * (removes rumble / handling noise) followed by a smoothed noise
     * gate. The gate threshold is derived from the 20th-percentile
     * window RMS (an estimate of the background noise floor), quiet
     * sections are attenuated to about 12% rather than muted, and the
     * gain envelope is smoothed to avoid clicks/pumping.
     *
     * <p>This is intentionally simple: it helps with steady hiss and
     * rumble in pauses, but it is not spectral noise reduction and
     * will not remove noise that overlaps loud speech.</p>
     */
    public static Pcm noiseClean(Pcm in) {
        return noiseClean(in, 0.5);
    }

    /**
     * {@link #noiseClean(Pcm)} with adjustable strength, clamped to
     * 0..1 (NaN means the default 0.5). Stronger means a higher gate
     * threshold and deeper attenuation of quiet sections (down to
     * silence at 1.0); weaker is gentler. Strength 0.5 is exactly
     * the original {@link #noiseClean(Pcm)} behavior.
     */
    public static Pcm noiseClean(Pcm in, double strength) {
        checkPcm(in);
        double s = Double.isNaN(strength) ? 0.5
                : Math.max(0.0, Math.min(1.0, strength));
        // Gate parameters, centered so s = 0.5 reproduces the
        // original constants (2.5x floor, 120 min, 0.6 cap, 0.12
        // closed gain) exactly.
        double thresholdMult = 2.5 + (s - 0.5) * 2.0;   // 1.5 .. 3.5
        double minThreshold = 120.0 + (s - 0.5) * 120.0; // 60 .. 180
        double thresholdCap = 0.6 + (s - 0.5) * 0.4;     // 0.4 .. 0.8 of RMS
        double closedGain = 0.12 - (s - 0.5) * 0.24;     // 0.24 .. 0.0
        int channels = in.channels;
        int frames = in.data.length / channels;
        short[] out = new short[frames * channels];
        if (frames == 0) {
            return new Pcm(in.sampleRate, channels, out);
        }

        // 1) One-pole high-pass, ~80 Hz, per channel.
        double rc = 1.0 / (2.0 * Math.PI * 80.0);
        double dt = 1.0 / in.sampleRate;
        double alpha = rc / (rc + dt);
        double[] prevIn = new double[channels];
        double[] prevOut = new double[channels];
        for (int f = 0; f < frames; f++) {
            for (int c = 0; c < channels; c++) {
                int idx = f * channels + c;
                double x = in.data[idx];
                double y = alpha * (prevOut[c] + x - prevIn[c]);
                prevIn[c] = x;
                prevOut[c] = y;
                out[idx] = clampShort(Math.round(y));
            }
        }

        // 2) Window RMS (20 ms windows) on the filtered signal.
        int windowFrames = Math.max(64, in.sampleRate / 50);
        int windows = (frames + windowFrames - 1) / windowFrames;
        double[] rms = new double[windows];
        double totalSquare = 0.0;
        for (int w = 0; w < windows; w++) {
            int start = w * windowFrames;
            int end = Math.min(frames, start + windowFrames);
            double sum = 0.0;
            for (int f = start; f < end; f++) {
                for (int c = 0; c < channels; c++) {
                    double v = out[f * channels + c];
                    sum += v * v;
                }
            }
            int count = (end - start) * channels;
            rms[w] = (count > 0) ? Math.sqrt(sum / count) : 0.0;
            totalSquare += sum;
        }
        double overallRms = Math.sqrt(totalSquare / (frames * (double) channels));
        if (overallRms < 200.0) {
            // Whole recording is very quiet; gating would only damage it.
            return new Pcm(in.sampleRate, channels, out);
        }

        double[] sorted = Arrays.copyOf(rms, windows);
        Arrays.sort(sorted);
        double noiseFloor = sorted[(int) (0.20 * (windows - 1))];
        double threshold = Math.max(minThreshold, noiseFloor * thresholdMult);
        threshold = Math.min(threshold, overallRms * thresholdCap);

        // Gate open/closed per window, dilated by 2 windows each side
        // so word onsets/tails are not chopped.
        boolean[] open = new boolean[windows];
        for (int w = 0; w < windows; w++) {
            if (rms[w] >= threshold) {
                for (int k = Math.max(0, w - 2);
                     k <= Math.min(windows - 1, w + 2); k++) {
                    open[k] = true;
                }
            }
        }

        // 3) Apply smoothed gate gain (fast attack, slower release).
        double attackCoeff = 1.0 - Math.exp(-1.0 / (in.sampleRate * 0.005));
        double releaseCoeff = 1.0 - Math.exp(-1.0 / (in.sampleRate * 0.080));
        double gateGain = open[0] ? 1.0 : closedGain;
        for (int f = 0; f < frames; f++) {
            int w = Math.min(windows - 1, f / windowFrames);
            double target = open[w] ? 1.0 : closedGain;
            double coeff = (target > gateGain) ? attackCoeff : releaseCoeff;
            gateGain += (target - gateGain) * coeff;
            for (int c = 0; c < channels; c++) {
                int idx = f * channels + c;
                out[idx] = clampShort(Math.round(out[idx] * gateGain));
            }
        }
        return new Pcm(in.sampleRate, channels, out);
    }

    // ------------------------------------------------------------------
    // Effects (EQ / pitch / echo / ring modulation / reverb) and WAV
    // ------------------------------------------------------------------

    /**
     * 5-band equalizer. {@code gainsDb} must have exactly 5 entries,
     * for bands at 60 / 230 / 910 / 3600 / 14000 Hz (low shelf,
     * three peaking filters with Q ~ 1.0, high shelf; RBJ biquads).
     * Each gain is clamped to -12..+12 dB and a NaN gain counts as
     * 0 dB. All-zero gains return an exact copy (filtering skipped).
     * Processing is per channel in double precision; the output is
     * clamped to 16-bit range and the same length as the input.
     *
     * @throws IllegalArgumentException if gainsDb is null or does
     *         not have exactly 5 entries.
     */
    public static Pcm equalizer(Pcm in, double[] gainsDb) {
        checkPcm(in);
        if (gainsDb == null || gainsDb.length != 5) {
            throw new IllegalArgumentException(
                    Strings.t("សម្លេង EQ ត្រូវមាន 5 ក្រុម (60/230/910/3600/14000 Hz)។"));
        }
        final double[] freqs = {60.0, 230.0, 910.0, 3600.0, 14000.0};
        double[] gains = new double[5];
        boolean allZero = true;
        for (int i = 0; i < 5; i++) {
            gains[i] = Double.isNaN(gainsDb[i]) ? 0.0
                    : Math.max(-12.0, Math.min(12.0, gainsDb[i]));
            if (gains[i] != 0.0) {
                allZero = false;
            }
        }
        int channels = in.channels;
        int frames = in.data.length / channels;
        if (allZero || frames == 0) {
            return copyPcm(in);
        }
        // Coefficients per band; null = band skipped (0 dB).
        double[][] coeff = new double[5][];
        for (int b = 0; b < 5; b++) {
            if (gains[b] != 0.0) {
                coeff[b] = biquadCoefficients(b, freqs[b], gains[b],
                        in.sampleRate);
            }
        }
        // Per-channel biquad state: [channel][band * 4 + {x1,x2,y1,y2}].
        double[][] state = new double[channels][5 * 4];
        short[] out = new short[frames * channels];
        for (int f = 0; f < frames; f++) {
            for (int c = 0; c < channels; c++) {
                int idx = f * channels + c;
                double v = in.data[idx];
                for (int b = 0; b < 5; b++) {
                    double[] k = coeff[b];
                    if (k == null) {
                        continue;
                    }
                    int s = b * 4;
                    double y = k[0] * v + k[1] * state[c][s]
                            + k[2] * state[c][s + 1]
                            - k[3] * state[c][s + 2]
                            - k[4] * state[c][s + 3];
                    state[c][s + 1] = state[c][s];
                    state[c][s] = v;
                    state[c][s + 3] = state[c][s + 2];
                    state[c][s + 2] = y;
                    v = y;
                }
                out[idx] = clampShort(Math.round(v));
            }
        }
        return new Pcm(in.sampleRate, channels, out);
    }

    /**
     * RBJ biquad coefficients {b0, b1, b2, a1, a2} (normalized by
     * a0) for EQ band 0 (low shelf), bands 1-3 (peaking, Q = 1.0)
     * or band 4 (high shelf; shelf slope S = 1). The center
     * frequency is kept below Nyquist for low sample rates.
     */
    private static double[] biquadCoefficients(int band, double freqHz,
                                               double gainDb,
                                               int sampleRate) {
        double freq = Math.min(freqHz, sampleRate * 0.45);
        double a = Math.pow(10.0, gainDb / 40.0);
        double w0 = 2.0 * Math.PI * freq / sampleRate;
        double cos = Math.cos(w0);
        double sin = Math.sin(w0);
        double alpha;
        double b0, b1, b2, a0, a1, a2;
        if (band == 0 || band == 4) {
            alpha = sin / 2.0 * Math.sqrt(2.0); // S = 1
            double twoSqrtAAlpha = 2.0 * Math.sqrt(a) * alpha;
            if (band == 0) { // low shelf
                b0 = a * ((a + 1) - (a - 1) * cos + twoSqrtAAlpha);
                b1 = 2 * a * ((a - 1) - (a + 1) * cos);
                b2 = a * ((a + 1) - (a - 1) * cos - twoSqrtAAlpha);
                a0 = (a + 1) + (a - 1) * cos + twoSqrtAAlpha;
                a1 = -2 * ((a - 1) + (a + 1) * cos);
                a2 = (a + 1) + (a - 1) * cos - twoSqrtAAlpha;
            } else { // high shelf
                b0 = a * ((a + 1) + (a - 1) * cos + twoSqrtAAlpha);
                b1 = -2 * a * ((a - 1) + (a + 1) * cos);
                b2 = a * ((a + 1) + (a - 1) * cos - twoSqrtAAlpha);
                a0 = (a + 1) - (a - 1) * cos + twoSqrtAAlpha;
                a1 = 2 * ((a - 1) - (a + 1) * cos);
                a2 = (a + 1) - (a - 1) * cos - twoSqrtAAlpha;
            }
        } else { // peaking, Q = 1.0
            alpha = sin / 2.0;
            b0 = 1 + alpha * a;
            b1 = -2 * cos;
            b2 = 1 - alpha * a;
            a0 = 1 + alpha / a;
            a1 = -2 * cos;
            a2 = 1 - alpha / a;
        }
        return new double[]{b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0};
    }

    /**
     * Resample-based pitch shift: {@code factor} &gt; 1 raises the
     * pitch and shortens the audio, &lt; 1 lowers the pitch and
     * lengthens it (duration scales by 1/factor). The factor is
     * clamped to 0.25..4.0; 1.0 returns an exact copy. Linear
     * interpolation, per channel.
     *
     * @throws IllegalArgumentException if factor is NaN or infinite.
     */
    public static Pcm pitchShift(Pcm in, double factor) {
        checkPcm(in);
        checkFiniteKhmer(factor, "factor");
        double f = Math.max(0.25, Math.min(4.0, factor));
        int channels = in.channels;
        int inFrames = in.data.length / channels;
        if (f == 1.0 || inFrames == 0) {
            return copyPcm(in);
        }
        long outFramesLong = Math.max(1L, Math.round(inFrames / f));
        if (outFramesLong > (Integer.MAX_VALUE - 8) / channels) {
            throw new IllegalArgumentException(Strings.t("សម្លេងវែងពេក។"));
        }
        int outFrames = (int) outFramesLong;
        short[] out = new short[outFrames * channels];
        for (int i = 0; i < outFrames; i++) {
            double pos = i * f;
            int frame0 = (int) pos;
            if (frame0 >= inFrames - 1) {
                for (int c = 0; c < channels; c++) {
                    out[i * channels + c] =
                            in.data[(inFrames - 1) * channels + c];
                }
            } else {
                double frac = pos - frame0;
                for (int c = 0; c < channels; c++) {
                    double a = in.data[frame0 * channels + c];
                    double b = in.data[(frame0 + 1) * channels + c];
                    out[i * channels + c] =
                            clampShort(Math.round(a + (b - a) * frac));
                }
            }
        }
        return new Pcm(in.sampleRate, channels, out);
    }

    /**
     * Feedback echo. The dry signal is kept and repeats are added
     * every {@code delaySec} (clamped 0.01..2 s), each repeat scaled
     * by {@code decay} (clamped 0..0.9) relative to the previous
     * one and by {@code mix} (clamped 0..1) overall. The output is
     * extended with a tail of at least ~3 delay lengths, longer
     * until the repeats decay below audibility, capped at 10 s of
     * extension. Mix 0 returns a copy of the same length.
     *
     * @throws IllegalArgumentException if any parameter is NaN or
     *         infinite.
     */
    public static Pcm echo(Pcm in, double delaySec, double decay,
                           double mix) {
        checkPcm(in);
        checkFiniteKhmer(delaySec, "delaySec");
        checkFiniteKhmer(decay, "decay");
        checkFiniteKhmer(mix, "mix");
        double delay = Math.max(0.01, Math.min(2.0, delaySec));
        double fb = Math.max(0.0, Math.min(0.9, decay));
        double wet = Math.max(0.0, Math.min(1.0, mix));
        int channels = in.channels;
        int inFrames = in.data.length / channels;
        if (wet == 0.0 || inFrames == 0) {
            return copyPcm(in);
        }
        int delayFrames = Math.max(1,
                (int) Math.round(delay * in.sampleRate));
        int repeats = 3;
        if (fb > 0.0) {
            repeats = Math.max(3,
                    (int) Math.ceil(Math.log(0.001) / Math.log(fb)));
        }
        long extension = Math.min(10L * in.sampleRate,
                (long) repeats * delayFrames);
        long outFramesLong = (long) inFrames + extension;
        if (outFramesLong > (Integer.MAX_VALUE - 8) / channels) {
            throw new IllegalArgumentException(Strings.t("សម្លេងវែងពេក។"));
        }
        int outFrames = (int) outFramesLong;
        short[] out = new short[outFrames * channels];
        // Feedback delay line, one ring buffer per channel.
        double[][] line = new double[channels][delayFrames];
        for (int f = 0; f < outFrames; f++) {
            int slot = f % delayFrames;
            for (int c = 0; c < channels; c++) {
                double dry = (f < inFrames) ? in.data[f * channels + c] : 0.0;
                double echoSample = line[c][slot];
                line[c][slot] = dry + fb * echoSample;
                out[f * channels + c] =
                        clampShort(Math.round(dry + wet * echoSample));
            }
        }
        return new Pcm(in.sampleRate, channels, out);
    }

    /**
     * Ring modulation ("robot voice"): the signal is multiplied by
     * a sine carrier at {@code freqHz} (clamped 1..500 Hz) and
     * blended with the dry signal by {@code mix} (clamped 0..1):
     * out = dry*(1-mix) + dry*sin(2*pi*f*t)*mix. Mix 1 is the
     * classic ring-modulated sound; mix 0 returns an exact copy.
     *
     * @throws IllegalArgumentException if a parameter is NaN or
     *         infinite.
     */
    public static Pcm ringModulate(Pcm in, double freqHz, double mix) {
        checkPcm(in);
        checkFiniteKhmer(freqHz, "freqHz");
        checkFiniteKhmer(mix, "mix");
        double freq = Math.max(1.0, Math.min(500.0, freqHz));
        double wet = Math.max(0.0, Math.min(1.0, mix));
        int channels = in.channels;
        int frames = in.data.length / channels;
        if (wet == 0.0 || frames == 0) {
            return copyPcm(in);
        }
        short[] out = new short[frames * channels];
        double phaseStep = 2.0 * Math.PI * freq / in.sampleRate;
        for (int f = 0; f < frames; f++) {
            double carrier = Math.sin(phaseStep * f);
            double gain = (1.0 - wet) + wet * carrier;
            for (int c = 0; c < channels; c++) {
                int idx = f * channels + c;
                out[idx] = clampShort(Math.round(in.data[idx] * gain));
            }
        }
        return new Pcm(in.sampleRate, channels, out);
    }

    /**
     * Simple Schroeder-style reverb: 4 parallel feedback comb
     * filters feeding 2 series allpass filters, per channel.
     * {@code amount} (clamped 0..1) controls the wet mix and the
     * comb feedback; a tail of about 2 s * amount is appended so
     * the reverb can ring out. Amount 0 returns an exact copy.
     *
     * @throws IllegalArgumentException if amount is NaN or infinite.
     */
    public static Pcm reverb(Pcm in, double amount) {
        checkPcm(in);
        checkFiniteKhmer(amount, "amount");
        double amt = Math.max(0.0, Math.min(1.0, amount));
        int channels = in.channels;
        int inFrames = in.data.length / channels;
        if (amt == 0.0 || inFrames == 0) {
            return copyPcm(in);
        }
        long extension = Math.round(2.0 * amt * in.sampleRate);
        long outFramesLong = (long) inFrames + extension;
        if (outFramesLong > (Integer.MAX_VALUE - 8) / channels) {
            throw new IllegalArgumentException(Strings.t("សម្លេងវែងពេក។"));
        }
        int outFrames = (int) outFramesLong;
        short[] out = new short[outFrames * channels];

        // Delay lengths in samples at 44.1 kHz, scaled to the rate.
        final int[] combBase = {1557, 1617, 1491, 1422};
        final int[] allpassBase = {225, 556};
        double scale = in.sampleRate / 44100.0;
        double feedback = 0.62 + 0.30 * amt; // 0.62 .. 0.92
        double dryGain = 1.0 - 0.3 * amt;
        double wetGain = amt;

        double[][][] combBuf = new double[channels][combBase.length][];
        int[][] combIdx = new int[channels][combBase.length];
        double[][][] apBuf = new double[channels][allpassBase.length][];
        int[][] apIdx = new int[channels][allpassBase.length];
        for (int c = 0; c < channels; c++) {
            for (int i = 0; i < combBase.length; i++) {
                // Slight per-channel offset decorrelates stereo.
                int len = Math.max(1,
                        (int) Math.round(combBase[i] * scale) + c * 23);
                combBuf[c][i] = new double[len];
            }
            for (int i = 0; i < allpassBase.length; i++) {
                int len = Math.max(1,
                        (int) Math.round(allpassBase[i] * scale) + c * 11);
                apBuf[c][i] = new double[len];
            }
        }

        final double allpassGain = 0.5;
        for (int f = 0; f < outFrames; f++) {
            for (int c = 0; c < channels; c++) {
                double dry = (f < inFrames) ? in.data[f * channels + c] : 0.0;
                double combIn = dry * 0.35; // headroom for feedback build-up
                double wet = 0.0;
                for (int i = 0; i < combBase.length; i++) {
                    double[] buf = combBuf[c][i];
                    int slot = combIdx[c][i];
                    double y = buf[slot];
                    buf[slot] = combIn + y * feedback;
                    combIdx[c][i] = (slot + 1) % buf.length;
                    wet += y;
                }
                wet /= combBase.length;
                for (int i = 0; i < allpassBase.length; i++) {
                    double[] buf = apBuf[c][i];
                    int slot = apIdx[c][i];
                    double delayed = buf[slot];
                    double y = -allpassGain * wet + delayed;
                    buf[slot] = wet + allpassGain * y;
                    apIdx[c][i] = (slot + 1) % buf.length;
                    wet = y;
                }
                out[f * channels + c] = clampShort(Math.round(
                        dry * dryGain + wet * wetGain));
            }
        }
        return new Pcm(in.sampleRate, channels, out);
    }

    /** Finite check with a Khmer message, for the effect APIs. */
    private static void checkFiniteKhmer(double value, String name) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException(
                    Strings.t("តម្លៃ (") + name + Strings.t(") មិនត្រឹមត្រូវទេ។"));
        }
    }

    // ------------------------------------------------------------------
    // Mastering (v1.8): tone EQ + stereo width + compression/limiter
    // + loudness normalization. Pure PCM, JVM-testable.
    // ------------------------------------------------------------------

    /** RMS loudness estimate in dBFS (rough LUFS-like, ungated). */
    public static double rmsDbfs(Pcm in) {
        checkPcm(in);
        if (in.data.length == 0) return -120.0;
        double sum = 0;
        for (short s : in.data) { double v = s / 32768.0; sum += v * v; }
        double rms = Math.sqrt(sum / in.data.length);
        if (rms <= 0) return -120.0;
        return 20.0 * Math.log10(rms);
    }

    /** Peak level in dBFS. */
    public static double peakDbfs(Pcm in) {
        checkPcm(in);
        int p = peak(in);
        if (p <= 0) return -120.0;
        return 20.0 * Math.log10(p / 32768.0);
    }


    /** AI Mastering analysis + chosen settings (on-device algorithm). */
    public static class AiMaster {
        public double loudnessDb, peakDb, dynamicRangeDb;
        public double bassPct, midPct, treblePct, stereoWidth;
        public int preset; // 0 Loud, 1 Clear, 2 Warm, 3 Punchy
        public double targetDb, ceilingDb, width, bassDb, trebleDb;
        public double comp, deEss; // 0..1
    }

    /**
     * On-device AI mastering analysis: measures loudness, peak,
     * dynamic range (crest), spectral balance (one-pole low/high
     * split at ~200 Hz / ~4 kHz) and stereo width (side/mid RMS),
     * then chooses preset + settings. No internet/server.
     */
    public static AiMaster aiAnalyze(Pcm in) {
        checkPcm(in);
        AiMaster a = new AiMaster();
        a.loudnessDb = rmsDbfs(in);
        a.peakDb = peakDbfs(in);
        a.dynamicRangeDb = Math.max(0, a.peakDb - a.loudnessDb);
        int ch = Math.max(1, in.channels);
        int frames = in.data.length / ch;
        double sr = Math.max(8000, in.sampleRate);
        double aLow = 1 - Math.exp(-2 * Math.PI * 200.0 / sr);
        double aHigh = 1 - Math.exp(-2 * Math.PI * 4000.0 / sr);
        double[] lp = new double[ch], lp2 = new double[ch];
        double eLow = 0, eMid = 0, eHigh = 0, eMidCh = 0, eSide = 0;
        for (int f = 0; f < frames; f++) {
            double l = in.data[f * ch] / 32768.0;
            double r = ch > 1 ? in.data[f * ch + 1] / 32768.0 : l;
            for (int c = 0; c < ch; c++) {
                double v = in.data[f * ch + c] / 32768.0;
                lp[c] += aLow * (v - lp[c]);          // bass band
                lp2[c] += aHigh * (v - lp2[c]);       // below treble
                double bass = lp[c], treb = v - lp2[c];
                double mid = lp2[c] - lp[c];
                eLow += bass * bass; eMid += mid * mid; eHigh += treb * treb;
            }
            double midCh = (l + r) / 2, side = (l - r) / 2;
            eMidCh += midCh * midCh; eSide += side * side;
        }
        double tot = eLow + eMid + eHigh;
        if (tot <= 0) { a.bassPct = a.midPct = a.treblePct = 100.0 / 3; }
        else {
            a.bassPct = 100 * eLow / tot;
            a.midPct = 100 * eMid / tot;
            a.treblePct = 100 * eHigh / tot;
        }
        a.stereoWidth = (ch < 2 || eMidCh <= 0) ? 0
                : Math.sqrt(eSide / eMidCh);

        // Decision rules.
        boolean quiet = a.loudnessDb < -20;
        boolean dynamic = a.dynamicRangeDb > 18;
        boolean bassHeavy = a.bassPct > 55, bassWeak = a.bassPct < 18;
        boolean dull = a.treblePct < 8, harsh = a.treblePct > 35;
        if (quiet && !dynamic) { a.preset = 0; a.targetDb = -11; }
        else if (bassWeak && !bassHeavy) { a.preset = 3; a.targetDb = -12; }
        else if (dull || harsh) { a.preset = 1; a.targetDb = -13; }
        else if (dynamic) { a.preset = 2; a.targetDb = -15; }
        else { a.preset = 1; a.targetDb = -13; }
        a.ceilingDb = a.peakDb > -1.5 ? -1.5 : -1.0;
        a.bassDb = bassHeavy ? -3 : bassWeak ? 3.5 : 1;
        a.trebleDb = harsh ? -2.5 : dull ? 3.5 : 1.5;
        if (ch < 2) a.width = 1.0;
        else if (a.stereoWidth < 0.25) a.width = 1.3;
        else if (a.stereoWidth > 0.85) a.width = 0.9;
        else a.width = 1.1;
        a.comp = dynamic ? 0.75 : quiet ? 0.55 : 0.45;
        a.deEss = harsh ? 0.7 : 0.3;
        return a;
    }

    /**
     * Mastering chain. bassDb/trebleDb tone (-12..+12), width
     * 0..2 (1 = unchanged, stereo only), loudnessTargetDb RMS
     * target (-24..-6), ceilingDb limiter ceiling (-6..0).
     * Order: tone EQ -> stereo width -> soft-knee compression
     * toward loudness target -> lookahead-free limiter (fast
     * attack envelope) -> final ceiling clamp. Never clips above
     * ceiling; input not modified.
     */
    public static Pcm mastering(Pcm in, double bassDb, double trebleDb,
                                double width, double loudnessTargetDb,
                                double ceilingDb) {
        return soundMastering(in, bassDb, trebleDb, width,
                loudnessTargetDb, ceilingDb, 0.5, 0.3);
    }

    /**
     * Sound Mastering chain (v1.16): high-pass 30 Hz -> 5-band EQ
     * -> de-esser (dynamic HF above ~5 kHz) -> stereo width ->
     * compressor (threshold/ratio envelope, comp 0..1) ->
     * loudness toward target (LUFS approx, default -14) ->
     * limiter ceiling. Never clips above ceiling.
     */
    public static Pcm soundMastering(Pcm in, double bassDb, double trebleDb,
                                double width, double loudnessTargetDb,
                                double ceilingDb, double comp, double deEss) {
        checkPcm(in);
        if (in.data.length == 0) return copyPcm(in);
        int ch0 = Math.max(1, in.channels);
        double sr0 = Math.max(8000, in.sampleRate);
        // High-pass 30 Hz (rumble removal), one-pole per channel.
        double hpA = 1.0 / (1.0 + 2.0 * Math.PI * 30.0 / sr0);
        short[] hp = new short[in.data.length];
        double[] prevIn = new double[ch0], prevOut = new double[ch0];
        for (int i = 0; i < in.data.length; i++) {
            int c = i % ch0;
            double x = in.data[i];
            double y = hpA * (prevOut[c] + x - prevIn[c]);
            prevIn[c] = x; prevOut[c] = y;
            hp[i] = clampShort(Math.round(y));
        }
        Pcm cleaned = new Pcm(in.sampleRate, in.channels, hp);
        Pcm eq = masteringCore(cleaned, bassDb, trebleDb, width,
                loudnessTargetDb, ceilingDb, comp, deEss);
        return eq;
    }

    private static Pcm masteringCore(Pcm in, double bassDb, double trebleDb,
                                double width, double loudnessTargetDb,
                                double ceilingDb, double compAmt,
                                double deEssAmt) {
        checkPcm(in);
        double bass = clampDb(bassDb), treb = clampDb(trebleDb);
        double w = Double.isNaN(width) ? 1.0 : Math.max(0.0, Math.min(2.0, width));
        double target = Double.isNaN(loudnessTargetDb) ? -14.0
                : Math.max(-24.0, Math.min(-6.0, loudnessTargetDb));
        double ceil = Double.isNaN(ceilingDb) ? -1.0
                : Math.max(-6.0, Math.min(0.0, ceilingDb));
        if (in.data.length == 0) return copyPcm(in);

        // 1) Tone EQ via existing 5-band equalizer (bass = 60+230,
        //    treble = 3.6k+14k shelves).
        Pcm p = equalizer(in, new double[]{bass, bass * 0.6, 0, treb * 0.6, treb});

        // 2) Stereo width (mid/side).
        int ch = p.channels;
        short[] data = Arrays.copyOf(p.data, p.data.length);
        if (ch == 2 && w != 1.0) {
            for (int i = 0; i + 1 < data.length; i += 2) {
                double l = data[i], r = data[i + 1];
                double mid = (l + r) / 2.0, side = (l - r) / 2.0 * w;
                data[i] = clampShort(Math.round(mid + side));
                data[i + 1] = clampShort(Math.round(mid - side));
            }
        }
        p = new Pcm(p.sampleRate, ch, data);

        // 2b) De-esser: dynamic reduction of HF above ~5 kHz.
        double de = Double.isNaN(deEssAmt) ? 0
                : Math.max(0, Math.min(1, deEssAmt));
        if (de > 0) {
            double sr = Math.max(8000, p.sampleRate);
            double aLp = 1 - Math.exp(-2 * Math.PI * 5000.0 / sr);
            double[] lp = new double[ch];
            double env = 0;
            double atk = Math.exp(-1.0 / Math.max(1, sr * 0.001));
            double rel = Math.exp(-1.0 / Math.max(1, sr * 0.08));
            short[] outD = new short[p.data.length];
            int fr = p.data.length / ch;
            for (int f = 0; f < fr; f++) {
                double hfPeak = 0;
                double[] hf = new double[ch];
                for (int c = 0; c < ch; c++) {
                    double x = p.data[f * ch + c];
                    lp[c] += aLp * (x - lp[c]);
                    hf[c] = x - lp[c];
                    hfPeak = Math.max(hfPeak, Math.abs(hf[c]));
                }
                env = hfPeak > env ? atk * env + (1 - atk) * hfPeak
                        : rel * env + (1 - rel) * hfPeak;
                double thresh = 32768.0 * Math.pow(10, -18.0 / 20.0);
                double red = env > thresh
                        ? Math.max(0.25, 1 - de * 0.75 * (1 - thresh / env))
                        : 1.0;
                for (int c = 0; c < ch; c++)
                    outD[f * ch + c] = clampShort(Math.round(
                            p.data[f * ch + c] - hf[c] * (1 - red)));
            }
            p = new Pcm(p.sampleRate, ch, outD);
        }

        // 2c) Compressor: threshold -18 dB, ratio 1..4 by compAmt.
        double compA = Double.isNaN(compAmt) ? 0
                : Math.max(0, Math.min(1, compAmt));
        if (compA > 0) {
            double sr = Math.max(8000, p.sampleRate);
            double ratio = 1 + 3 * compA;
            double threshDb = -18.0;
            double envDb = -120;
            double atkC = Math.exp(-1.0 / Math.max(1, sr * 0.003));
            double relC = Math.exp(-1.0 / Math.max(1, sr * 0.15));
            short[] outC = new short[p.data.length];
            int fr = p.data.length / ch;
            for (int f = 0; f < fr; f++) {
                double peak = 0;
                for (int c = 0; c < ch; c++)
                    peak = Math.max(peak, Math.abs(p.data[f * ch + c]));
                double peakDb = peak <= 0 ? -120
                        : 20 * Math.log10(peak / 32768.0);
                double coef = peakDb > envDb ? atkC : relC;
                envDb = coef * envDb + (1 - coef) * peakDb;
                double grDb = envDb > threshDb
                        ? -(envDb - threshDb) * (1 - 1 / ratio) : 0;
                double g = Math.pow(10, grDb / 20.0);
                for (int c = 0; c < ch; c++)
                    outC[f * ch + c] = clampShort(Math.round(
                            p.data[f * ch + c] * g));
            }
            p = new Pcm(p.sampleRate, ch, outC);
        }

        // 3) Loudness toward target (LUFS approx) + soft knee.
        double rms = rmsDbfs(p);
        if (rms > -119.0) {
            double wantDb = target - rms;
            // Compress: apply full gain up to +12 dB, half beyond.
            double gainDb = wantDb > 12 ? 12 + (wantDb - 12) * 0.5
                    : wantDb < -12 ? -12 + (wantDb + 12) * 0.5 : wantDb;
            double g = Math.pow(10.0, gainDb / 20.0);
            // Soft-knee per-sample compression above -12 dBFS so
            // loud parts are tamed before the limiter.
            double knee = 32768.0 * Math.pow(10.0, -12.0 / 20.0);
            short[] out = new short[p.data.length];
            for (int i = 0; i < p.data.length; i++) {
                double v = p.data[i] * g;
                double a = Math.abs(v);
                if (a > knee) {
                    double over = a - knee;
                    double comp = knee + over / (1.0 + over / (32768.0 - knee) * 3.0);
                    v = Math.signum(v) * comp;
                }
                out[i] = clampShort(Math.round(v));
            }
            p = new Pcm(p.sampleRate, ch, out);
        }

        // 4) Limiter: envelope gain reduction, ceiling enforced.
        double ceilLin = 32767.0 * Math.pow(10.0, ceil / 20.0);
        int frames = p.data.length / ch;
        double env = 1.0;
        double attack = Math.exp(-1.0 / Math.max(1.0, p.sampleRate * 0.001));
        double release = Math.exp(-1.0 / Math.max(1.0, p.sampleRate * 0.1));
        short[] out = new short[p.data.length];
        for (int f = 0; f < frames; f++) {
            double framePeak = 0;
            for (int c = 0; c < ch; c++) {
                framePeak = Math.max(framePeak, Math.abs(p.data[f * ch + c]));
            }
            double need = framePeak > ceilLin ? ceilLin / framePeak : 1.0;
            if (need < env) env = attack * env + (1 - attack) * need;
            else env = release * env + (1 - release) * need;
            if (env > 1.0) env = 1.0;
            for (int c = 0; c < ch; c++) {
                double v = p.data[f * ch + c] * env;
                if (v > ceilLin) v = ceilLin;
                if (v < -ceilLin) v = -ceilLin;
                out[f * ch + c] = clampShort(Math.round(v));
            }
        }
        return new Pcm(p.sampleRate, ch, out);
    }

    private static double clampDb(double v) {
        return Double.isNaN(v) ? 0.0 : Math.max(-12.0, Math.min(12.0, v));
    }

    /**
     * The 44-byte RIFF/WAVE header for 16-bit PCM audio with the
     * given format and data-chunk size in bytes. The RIFF chunk
     * size accounts for the pad byte that follows an odd-sized
     * data chunk.
     *
     * @throws IllegalArgumentException on an invalid format/size.
     */
    public static byte[] wavHeader(int sampleRate, int channels,
                                   int dataBytes) {
        if (sampleRate <= 0 || channels <= 0 || channels > 8
                || dataBytes < 0) {
            throw new IllegalArgumentException(
                    Strings.t("ទម្រង់សម្លេង WAV មិនត្រឹមត្រូវទេ។"));
        }
        byte[] h = new byte[44];
        putAscii(h, 0, "RIFF");
        putLe32(h, 4, 36L + dataBytes + (dataBytes & 1));
        putAscii(h, 8, "WAVE");
        putAscii(h, 12, "fmt ");
        putLe32(h, 16, 16);                    // fmt chunk size
        putLe16(h, 20, 1);                     // audio format: PCM
        putLe16(h, 22, channels);
        putLe32(h, 24, sampleRate);
        putLe32(h, 28, (long) sampleRate * channels * 2); // byte rate
        putLe16(h, 32, channels * 2);          // block align
        putLe16(h, 34, 16);                    // bits per sample
        putAscii(h, 36, "data");
        putLe32(h, 40, dataBytes);
        return h;
    }

    /**
     * Writes the PCM as a 16-bit WAV file (RIFF/WAVE header +
     * little-endian interleaved samples). Empty audio writes a
     * valid 44-byte file. On failure the partial file is deleted.
     *
     * @throws java.io.IOException if the file cannot be written.
     */
    public static void writeWav(Pcm pcm, java.io.File out)
            throws java.io.IOException {
        checkPcm(pcm);
        if (out == null) {
            throw new IllegalArgumentException(Strings.t("គ្មានឯកសារចេញទេ។"));
        }
        int samples = (pcm.data.length / pcm.channels) * pcm.channels;
        long dataBytesLong = (long) samples * 2L;
        if (dataBytesLong > Integer.MAX_VALUE - 64L) {
            throw new IllegalArgumentException(Strings.t("សម្លេងវែងពេក។"));
        }
        int dataBytes = (int) dataBytesLong;
        java.io.File parent = out.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        boolean success = false;
        java.io.OutputStream stream = null;
        try {
            stream = new java.io.BufferedOutputStream(
                    new java.io.FileOutputStream(out));
            stream.write(wavHeader(pcm.sampleRate, pcm.channels, dataBytes));
            byte[] chunk = new byte[8192];
            int pos = 0;
            for (int i = 0; i < samples; i++) {
                int v = pcm.data[i];
                chunk[pos++] = (byte) (v & 0xFF);
                chunk[pos++] = (byte) ((v >> 8) & 0xFF);
                if (pos == chunk.length) {
                    stream.write(chunk);
                    pos = 0;
                }
            }
            if (pos > 0) {
                stream.write(chunk, 0, pos);
            }
            if ((dataBytes & 1) != 0) {
                stream.write(0); // RIFF pad byte for odd data sizes
            }
            stream.flush();
            success = true;
        } catch (java.io.IOException e) {
            throw e;
        } catch (RuntimeException e) {
            throw e;
        } finally {
            if (stream != null) {
                try {
                    stream.close();
                } catch (java.io.IOException ignored) {
                    // A close failure after a successful flush still
                    // counts as failure only if nothing was written;
                    // the delete below uses the success flag as-is.
                }
            }
            if (!success && out.exists()) {
                out.delete();
            }
        }
    }

    private static void putAscii(byte[] dst, int offset, String text) {
        for (int i = 0; i < text.length(); i++) {
            dst[offset + i] = (byte) text.charAt(i);
        }
    }

    private static void putLe16(byte[] dst, int offset, int value) {
        dst[offset] = (byte) (value & 0xFF);
        dst[offset + 1] = (byte) ((value >> 8) & 0xFF);
    }

    private static void putLe32(byte[] dst, int offset, long value) {
        dst[offset] = (byte) (value & 0xFF);
        dst[offset + 1] = (byte) ((value >> 8) & 0xFF);
        dst[offset + 2] = (byte) ((value >> 16) & 0xFF);
        dst[offset + 3] = (byte) ((value >> 24) & 0xFF);
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static void checkPcm(Pcm pcm) {
        if (pcm == null || pcm.data == null) {
            throw new IllegalArgumentException(Strings.t("គ្មានទិន្នន័យសម្លេងទេ។"));
        }
        if (pcm.sampleRate <= 0 || pcm.channels <= 0) {
            throw new IllegalArgumentException(String.format(Locale.US,
                    "Invalid audio format: %d Hz, %d channels.",
                    pcm.sampleRate, pcm.channels));
        }
    }

    private static void checkFinite(double value, String name) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            throw new IllegalArgumentException(name + " must be a finite number.");
        }
    }

    private static int clampFrame(double sec, int sampleRate, int frames) {
        if (Double.isNaN(sec) || sec <= 0) {
            return 0;
        }
        long frame = Math.round(sec * sampleRate);
        if (frame > frames) {
            return frames;
        }
        return (int) frame;
    }

    private static short clampShort(long value) {
        if (value > 32767) {
            return 32767;
        }
        if (value < -32768) {
            return -32768;
        }
        return (short) value;
    }

    private static short[] ensureCapacity(short[] buffer, int needed) {
        if (buffer.length >= needed) {
            return buffer;
        }
        long newLength = buffer.length;
        while (newLength < needed) {
            newLength = newLength + (newLength >> 2) + 65536; // gentler growth, less peak RAM
            if (newLength > Integer.MAX_VALUE - 8) {
                newLength = Integer.MAX_VALUE - 8;
                break;
            }
        }
        return Arrays.copyOf(buffer, (int) newLength);
    }

    /**
     * MediaFormat.getInteger throws if the key is absent and
     * containsKey() needs API 29, so guard with try/catch for minSdk 24.
     */
    private static int getIntOr(MediaFormat format, String key, int fallback) {
        try {
            return format.getInteger(key);
        } catch (Exception e) {
            return fallback;
        }
    }
}
