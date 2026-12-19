package com.lyly.audioeditor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure decisions for files / Recorder / TTS / STT / Video /
 * lifecycle (audit 55-70). No Android imports, so every rule is
 * JVM-tested in tests/TestMain.java. MainActivity / VideoMaker /
 * AudioEngine only apply these decisions.
 */
public final class FileLogic {
    private FileLogic() { }

    // ---- TTS (60) -------------------------------------------------
    /** Truthful pitch/speed range: never 0% (silent / frozen). */
    public static final int TTS_MIN_PERCENT = 25;
    public static final int TTS_MAX_PERCENT = 200;

    /** Slider progress 0..175 -> percent 25..200. */
    public static int ttsPercent(int progress) {
        int p = TTS_MIN_PERCENT + progress;
        if (p < TTS_MIN_PERCENT) return TTS_MIN_PERCENT;
        if (p > TTS_MAX_PERCENT) return TTS_MAX_PERCENT;
        return p;
    }

    /** Percent -> slider progress (clamped to the same range). */
    public static int ttsProgress(int percent) {
        int p = percent;
        if (p < TTS_MIN_PERCENT) p = TTS_MIN_PERCENT;
        if (p > TTS_MAX_PERCENT) p = TTS_MAX_PERCENT;
        return p - TTS_MIN_PERCENT;
    }

    /**
     * Split long text into chunks of at most maxChars for TTS
     * (engines silently drop text past ~4000 chars). Splits on
     * sentence ends first, then spaces; a single over-long word is
     * hard-split. No chunk is empty; joining chunks with a space
     * keeps every word.
     */
    public static List<String> chunkText(String text, int maxChars) {
        List<String> out = new ArrayList<String>();
        if (text == null) return out;
        String t = text.trim();
        if (t.isEmpty()) return out;
        int max = Math.max(50, maxChars);
        while (t.length() > max) {
            int cut = -1;
            // Prefer the last sentence end inside the window.
            for (int i = Math.min(max, t.length()) - 1; i > max / 3; i--) {
                char c = t.charAt(i);
                if (c == '.' || c == '!' || c == '?' || c == '\n'
                        || c == '។' || c == '。') {
                    cut = i + 1;
                    break;
                }
            }
            if (cut < 0) {
                int sp = t.lastIndexOf(' ', max);
                if (sp > max / 3) cut = sp;
            }
            if (cut <= 0) cut = max; // one huge word: hard split
            String chunk = t.substring(0, cut).trim();
            if (!chunk.isEmpty()) out.add(chunk);
            t = t.substring(cut).trim();
        }
        if (!t.isEmpty()) out.add(t);
        return out;
    }

    // ---- Image preview / VideoMaker (56, 70) ----------------------
    /**
     * BitmapFactory inSampleSize (power of two) so the decoded
     * long side is under 2*maxLongSide: a 50 MP photo preview
     * decodes to ~720-1440 px, never full size.
     */
    public static int sampleSizeFor(int width, int height,
                                    int maxLongSide) {
        int longSide = Math.max(width, height);
        int max = Math.max(16, maxLongSide);
        int sample = 1;
        while (longSide / (sample * 2) >= max) sample *= 2;
        return sample;
    }

    /**
     * EXIF orientation (1-8) -> {rotateDegrees, flipHorizontal}.
     * Apply as: matrix.postRotate(deg); if flip postScale(-1,1).
     * Covers the mirrored orientations (2,4,5,7) that a
     * rotate-only fix leaves mirrored.
     */
    public static int[] exifTransform(int orientation) {
        switch (orientation) {
            case 2: return new int[]{0, 1};    // flip horizontal
            case 3: return new int[]{180, 0};  // rotate 180
            case 4: return new int[]{180, 1};  // flip vertical
            case 5: return new int[]{90, 1};   // transpose
            case 6: return new int[]{90, 0};   // rotate 90 CW
            case 7: return new int[]{270, 1};  // transverse
            case 8: return new int[]{270, 0};  // rotate 270 CW
            default: return new int[]{0, 0};   // 1 / unknown
        }
    }

    public static boolean isGif(String mime, String name) {
        if (mime != null && mime.toLowerCase(Locale.US)
                .contains("gif")) return true;
        return name != null && name.toLowerCase(Locale.US)
                .endsWith(".gif");
    }

    // ---- Temp / partial files (55, 59) ----------------------------
    /**
     * Files that must never be listed as outputs/recordings and
     * are cleaned on startup: job temps, TTS temps, in-progress
     * recordings (.part.m4a, so process death leaves a marked
     * corrupt file that is removed, not a playable-looking m4a).
     */
    public static boolean isTempFile(String name) {
        if (name == null) return false;
        String n = name.toLowerCase(Locale.US);
        return n.startsWith(".tmp-") || n.startsWith("tts-tmp-")
                || n.endsWith(".part") || n.contains(".part.")
                || n.endsWith(".partial");
    }

    /** In-progress recording name for a final rec-*.m4a name. */
    public static String recordingPartName(String finalName) {
        if (finalName != null && finalName.toLowerCase(Locale.US)
                .endsWith(".m4a")) {
            return finalName.substring(0, finalName.length() - 4)
                    + ".part.m4a";
        }
        return finalName + ".part";
    }

    /** Final name for a .part.m4a in-progress recording. */
    public static String recordingFinalName(String partName) {
        if (partName != null && partName.toLowerCase(Locale.US)
                .endsWith(".part.m4a")) {
            return partName.substring(0, partName.length() - 9)
                    + ".m4a";
        }
        return partName;
    }

    // ---- Recorder (55, 62) ----------------------------------------
    public static final long MAX_RECORD_MS = 15L * 60L * 1000L;
    public static final long MIN_FREE_BYTES = 20L * 1024 * 1024;
    /** Keep this much free while recording; stop before full. */
    public static final long KEEP_FREE_BYTES = 10L * 1024 * 1024;

    /** A finished recording worth keeping/listing. */
    public static boolean recordingUsable(long bytes, long elapsedMs) {
        return bytes > 2048 && elapsedMs >= 400;
    }

    /** 0 = keep going, 1 = max duration, 2 = storage low. */
    public static int recordingStopReason(long elapsedMs,
                                          long freeBytes) {
        if (elapsedMs >= MAX_RECORD_MS) return 1;
        if (freeBytes >= 0 && freeBytes < KEEP_FREE_BYTES) return 2;
        return 0;
    }

    public static boolean canStartRecording(long freeBytes) {
        return freeBytes < 0 || freeBytes >= MIN_FREE_BYTES;
    }

    // ---- STT errors (61) ------------------------------------------
    // Kinds, mapped from SpeechRecognizer error codes.
    public static final int STT_PERMISSION = 1;
    public static final int STT_NETWORK = 2;
    public static final int STT_LANGUAGE = 3;
    public static final int STT_NO_MATCH = 4;
    public static final int STT_TIMEOUT = 5;
    public static final int STT_BUSY = 6;
    public static final int STT_MIC = 7;
    public static final int STT_OTHER = 8;

    public static int sttErrorKind(int errorCode) {
        switch (errorCode) {
            case 9:  // ERROR_INSUFFICIENT_PERMISSIONS
                return STT_PERMISSION;
            case 1:  // ERROR_NETWORK_TIMEOUT
            case 2:  // ERROR_NETWORK
                return STT_NETWORK;
            case 12: // ERROR_LANGUAGE_NOT_SUPPORTED
            case 13: // ERROR_LANGUAGE_UNAVAILABLE
                return STT_LANGUAGE;
            case 7:  // ERROR_NO_MATCH
                return STT_NO_MATCH;
            case 6:  // ERROR_SPEECH_TIMEOUT
                return STT_TIMEOUT;
            case 8:  // ERROR_RECOGNIZER_BUSY
            case 10: // ERROR_TOO_MANY_REQUESTS
                return STT_BUSY;
            case 3:  // ERROR_AUDIO
                return STT_MIC;
            default: // 4 server, 5 client, 11 disconnected, ...
                return STT_OTHER;
        }
    }

    // ---- Storage / MediaStore (61, 63) ----------------------------
    public static final int COLLECTION_AUDIO = 0;
    public static final int COLLECTION_VIDEO = 1;
    public static final int COLLECTION_DOWNLOADS = 2;

    /** Which MediaStore collection a copy belongs in. Text must
     *  not go to the audio collection (insert fails silently). */
    public static int mediaCollectionFor(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".mp4")) return COLLECTION_VIDEO;
        if (n.endsWith(".txt")) return COLLECTION_DOWNLOADS;
        return COLLECTION_AUDIO;
    }

    public static String mimeForName(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".wav")) return "audio/wav";
        if (n.endsWith(".txt")) return "text/plain";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".m4a")) return "audio/mp4";
        return "audio/mp4";
    }

    /** Autoplay a finished result only when it is audio: a .txt
     *  (STT) or .mp4 must never hit the audio player. */
    public static boolean shouldAutoplay(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        return n.endsWith(".mp3") || n.endsWith(".wav")
                || n.endsWith(".m4a");
    }

    // ---- Save progress (v1.22, Lyly) ------------------------------
    // Saving after the ads finish must keep showing progress
    // until it is done; only then may the user leave. Percent is
    // real (bytes/frames/chunks written), never invented: an
    // unknown total is indeterminate (-1), and the shown percent
    // never goes backwards and never claims 100 before the save
    // (incl. the public copy) has actually finished.
    public static final int SAVE_PROGRESS_INDETERMINATE = -1;

    /** Real percent for done/total, 0..99; -1 if total unknown. */
    public static int savePercent(long done, long total) {
        if (total <= 0) return SAVE_PROGRESS_INDETERMINATE;
        long d = done < 0 ? 0 : Math.min(done, total);
        int pct = (int) (d * 100L / total);
        return Math.min(pct, 99);
    }

    /** Percent inside a phase mapped to [startPct, endPct]. */
    public static int savePhasePercent(int startPct, int endPct,
                                       long done, long total) {
        if (total <= 0) return SAVE_PROGRESS_INDETERMINATE;
        long d = done < 0 ? 0 : Math.min(done, total);
        int inner = (int) (d * 100L / total); // 0..100 in phase
        int start = Math.max(0, Math.min(99, startPct));
        int end = Math.max(start, Math.min(99, endPct));
        return Math.min(99, start + (end - start) * inner / 100);
    }

    /** Shown percent only moves forward; -1 keeps the old value. */
    public static int saveProgressMonotonic(int shown, int next) {
        if (next < 0) return shown;
        int clamped = Math.max(0, Math.min(99, next));
        return Math.max(shown, clamped);
    }

    /** Back / exit / tile navigation is blocked while saving. */
    public static boolean saveBlocksNavigation(boolean saving) {
        return saving;
    }

    // ---- Job completion (59) --------------------------------------
    public static final int JOB_DIALOG = 0; // same screen: dialog+play
    public static final int JOB_TOAST = 1;  // navigated: short toast
    public static final int JOB_SILENT = 2; // finishing: saved already

    public static int jobCompletion(boolean sameScreen,
                                    boolean finishing) {
        if (finishing) return JOB_SILENT;
        return sameScreen ? JOB_DIALOG : JOB_TOAST;
    }

    // ---- Decode range / PCM encodings (65) ------------------------
    /** Clamp a trim range to [0, duration]; empty if end<=start. */
    public static double[] clampRange(double startSec, double endSec,
                                      double durationSec) {
        double dur = (Double.isNaN(durationSec) || durationSec < 0)
                ? 0 : durationSec;
        double start = Double.isNaN(startSec) ? 0 : startSec;
        double end = Double.isNaN(endSec) ? dur : endSec;
        if (start < 0) start = 0;
        if (dur > 0 && start > dur) start = dur;
        if (dur > 0 && end > dur) end = dur;
        if (end < start) end = start;
        return new double[]{start, end};
    }

    // AudioFormat encoding values (literals: 24/32-bit are API 31+,
    // minSdk is 24, so do not reference the constants directly).
    public static final int ENC_PCM_16BIT = 2;
    public static final int ENC_PCM_8BIT = 3;
    public static final int ENC_PCM_FLOAT = 4;
    public static final int ENC_PCM_24BIT_PACKED = 21;
    public static final int ENC_PCM_32BIT = 22;

    /** Bytes per sample, or -1 for an encoding we cannot read
     *  (caller must fail clearly, never guess 16-bit). */
    public static int pcmBytesPerSample(int encoding) {
        switch (encoding) {
            case ENC_PCM_8BIT: return 1;
            case ENC_PCM_16BIT: return 2;
            case ENC_PCM_24BIT_PACKED: return 3;
            case ENC_PCM_FLOAT:
            case ENC_PCM_32BIT: return 4;
            default: return -1;
        }
    }

    /** Convert one raw sample (little-endian bytes already read
     *  into value) to 16-bit. value: unsigned byte for 8-bit,
     *  signed int for 24/32-bit. */
    public static short pcmSampleToShort(int encoding, int value) {
        switch (encoding) {
            case ENC_PCM_8BIT:
                return clampShort((value - 128) << 8);
            case ENC_PCM_24BIT_PACKED:
                return clampShort(value >> 8);
            case ENC_PCM_32BIT:
                return clampShort(value >> 16);
            default:
                return clampShort(value);
        }
    }

    public static short clampShort(int v) {
        if (v > 32767) return 32767;
        if (v < -32768) return -32768;
        return (short) v;
    }
}
