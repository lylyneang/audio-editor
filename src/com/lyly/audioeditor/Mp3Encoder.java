package com.lyly.audioeditor;

import java.io.File;

/**
 * Real MP3 encoding via bundled LAME 3.100 (LGPL, see About /
 * native/LICENSE-LAME.txt) compiled for arm64-v8a. Android has no
 * built-in MP3 encoder, so this native library does the work.
 * On non-arm64 devices the library will not load and encode()
 * throws a clear translated error instead of faking an MP3.
 */
public final class Mp3Encoder {
    private static final boolean LOADED;
    static {
        boolean ok = false;
        try {
            System.loadLibrary("mp3enc");
            ok = true;
        } catch (Throwable t) {
            ok = false;
        }
        LOADED = ok;
    }

    private Mp3Encoder() { }

    public static boolean isAvailable() { return LOADED; }

    private static native int nativeEncode(short[] interleavedPcm,
            int channels, int sampleRate, int bitrateKbps, String outPath);

    /**
     * Actual MP3 bitrate for a sample rate. MPEG-1 rates
     * (&gt;= 32 kHz) allow 192 kbps; MPEG-2 rates (16/22.05/24 kHz)
     * cap at 160 kbps and MPEG-2.5 rates (8/11.025/12 kHz) at
     * 64 kbps — claiming 192 kbps there would be false.
     */
    public static int bitrateForRate(int sampleRate) {
        if (sampleRate >= 32000) return 192;
        if (sampleRate >= 16000) return 160;
        return 64;
    }

    /**
     * Rate the MP3 will actually use: exotic rates are resampled
     * to the nearest standard MP3 rate; 22.05/24 kHz stereo is
     * upsampled to 32 kHz so it really encodes at 192 kbps;
     * very low rates keep their truthful lower bitrate instead
     * of wasting space on upsampled silence-bandwidth.
     */
    public static int outputRateFor(int sampleRate, int channels) {
        final int[] standard = {8000, 11025, 12000, 16000, 22050,
                24000, 32000, 44100, 48000};
        int rate = sampleRate;
        boolean isStandard = false;
        for (int r : standard) if (r == rate) isStandard = true;
        if (!isStandard) {
            if (rate < 8000) {
                rate = 8000;
            } else if (rate > 48000) {
                rate = 48000;
            } else {
                int best = standard[0];
                for (int r : standard) {
                    if (Math.abs(r - rate) < Math.abs(best - rate)) {
                        best = r;
                    }
                }
                rate = best;
            }
        }
        if (channels >= 2 && (rate == 22050 || rate == 24000)) {
            rate = 32000;
        }
        return rate;
    }

    /** Encodes PCM to a real .mp3 file (up to 192 kbps; see
     *  {@link #bitrateForRate}). */
    public static void encode(AudioEngine.Pcm pcm, File out) throws Exception {
        if (pcm == null || out == null) {
            throw new Exception(Strings.t("គ្មានឯកសារចេញទេ។"));
        }
        if (!LOADED) {
            throw new Exception(Strings.t(
                "ទូរស័ព្ទនេះមិនអាចបង្កើត MP3 បានទេ (ត្រូវការ arm64)។ សូមរក្សាទុកជា WAV វិញ។"));
        }
        int channels = (pcm.channels == 1) ? 1 : 2;
        AudioEngine.Pcm p = pcm;
        if (pcm.channels != channels) {
            p = AudioEngine.resample(pcm, pcm.sampleRate, channels);
        }
        // Standard MP3 rate (anti-aliased resample if needed),
        // then the truthful bitrate for that rate.
        int rate = outputRateFor(p.sampleRate, channels);
        if (rate != p.sampleRate) {
            p = AudioEngine.resample(p, rate, channels);
        }
        File parent = out.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        // Memory bounded: input is capped by AudioEngine
        // MAX_SAMPLES, no extra Java copy is made here (the
        // original is dropped before encoding when a resample
        // replaced it), and native LAME encodes in 8192-frame
        // chunks with a fixed output buffer (mp3enc.c).
        short[] data = p.data;
        p = null;
        pcm = null;
        int rc = nativeEncode(data, channels, rate,
                bitrateForRate(rate), out.getAbsolutePath());
        if (rc != 0 || !out.exists() || out.length() == 0) {
            if (out.exists()) out.delete();
            throw new Exception(Strings.t("បង្កើតឯកសារ MP3 មិនបានទេ។"));
        }
    }
}
