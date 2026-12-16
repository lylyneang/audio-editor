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

    /** Encodes PCM to a real .mp3 file (192 kbps). */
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
        // LAME supports 8000..48000 Hz; resample exotic rates.
        int rate = p.sampleRate;
        if (rate < 8000 || rate > 48000) {
            rate = 44100;
            p = AudioEngine.resample(p, rate, channels);
        }
        File parent = out.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        int rc = nativeEncode(p.data, channels, rate, 192,
                out.getAbsolutePath());
        if (rc != 0 || !out.exists() || out.length() == 0) {
            if (out.exists()) out.delete();
            throw new Exception(Strings.t("បង្កើតឯកសារ MP3 មិនបានទេ។"));
        }
    }
}
