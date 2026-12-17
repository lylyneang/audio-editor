package com.lyly.audioeditor;

/**
 * Real-time preview DSP (v1.15). Pure Java (no Android imports) so
 * the JVM test suite can exercise it. One Engine processes frames
 * in place; Params fields are volatile and may be changed from the
 * UI thread at any moment — the next audio block picks the change
 * up, so tapping a preset/slider changes the sound DURING playback
 * with no restart and no position reset.
 *
 * Chain: voice FX (ring/echo/reverb; pitch is a read-rate in the
 * player) -> noise clean (high-pass + gate) -> 5-band EQ ->
 * mastering (bass/treble shelves, stereo width, ceiling) -> gain.
 * Bypass (A/B) returns the dry signal and read-rate 1.0.
 */
public final class LiveDsp {
    private LiveDsp() { }

    public static final class Params {
        public volatile boolean bypass;          // A/B: true = dry original
        public volatile int voiceFx = -1;        // -1 none, 0 Deep 1 Chipmunk 2 Robot 3 Echo 4 Reverb
        public volatile double voiceStrength = 0.6;
        public volatile boolean eqOn;
        public volatile double[] eqDb = new double[5];
        public volatile double gainFactor = 1.0;
        public volatile boolean noiseOn;
        public volatile double noiseStrength = 0.5;
        public volatile boolean masterOn;
        public volatile double masterBassDb, masterTrebDb;
        public volatile double masterWidth = 1.0;
        public volatile double masterCeilingDb = -1.0;
        public volatile double masterGainDb;     // loudness approx gain
        public volatile double masterComp = 0.5;   // compressor 0..1
        public volatile double masterDeEss = 0.3;  // de-esser 0..1
        public volatile double loopStartSec = -1, loopEndSec = -1; // trim loop
        // Multi-track live mix (Mix / Multi / Insert / Merge)
        public volatile double[] trackGain = new double[]{1,1,1,1,1,1,1,1};
        public volatile double[] trackDelaySec = new double[8];
        public volatile boolean sequence;        // Merge: tracks one after another
        public volatile double seqCrossfadeSec;  // Merge crossfade
    }

    /** Playback read-rate for pitch presets (matches offline pitchShift). */
    public static double rateFor(Params p) {
        if (p == null || p.bypass) return 1.0;
        double s = clamp(p.voiceStrength, 0, 1);
        if (p.voiceFx == 0) return 1.0 - 0.45 * s;   // Deep
        if (p.voiceFx == 1) return 1.0 + 0.9 * s;    // Chipmunk
        return 1.0;
    }

    /** Clamp a trim loop to [0,duration]; returns {start,end} seconds. */
    public static double[] clampLoop(double start, double end, double duration) {
        double d = Math.max(0, duration);
        double a = Double.isNaN(start) ? 0 : clamp(start, 0, d);
        double b = (Double.isNaN(end) || end <= 0) ? d : clamp(end, 0, d);
        if (b <= a) { b = d; if (b <= a) a = 0; }
        return new double[]{a, b};
    }

    static double clamp(double v, double lo, double hi) {
        if (Double.isNaN(v)) return lo;
        return Math.max(lo, Math.min(hi, v));
    }

    public static final class Engine {
        private final int rate, channels;
        // EQ biquads: [ch][band] coeff + state
        private double[][][] eqCoeff; private double[][] eqState;
        private double[] lastEqDb;
        // mastering shelves (band0/band4 style)
        private double[][] mCoeff; private double[][] mState;
        private double lastBass = 999, lastTreb = 999;
        // noise: one-pole HP + gate envelope
        private double[] hpPrevIn, hpPrevOut, gateEnv;
        private double gateGain = 1.0;
        // voice
        private double ringPhase;
        private double[][] echoBuf; private int echoPos;
        private double[][][] combBuf; private int[][] combPos;
        private double[][][] apBuf; private int[][] apPos;
        private double smoothGain = 1.0;
        private double[] deLp; private double deEnv, compEnvDb = -120;

        public Engine(int sampleRate, int channels) {
            this.rate = sampleRate > 0 ? sampleRate : 44100;
            this.channels = Math.max(1, Math.min(2, channels));
            eqState = new double[this.channels][5 * 4];
            mState = new double[this.channels][2 * 4];
            hpPrevIn = new double[this.channels];
            hpPrevOut = new double[this.channels];
            gateEnv = new double[this.channels];
            deLp = new double[this.channels];
            echoBuf = new double[this.channels][this.rate]; // 1 s
            int[] combLens = {1557, 1617, 1491, 1422};
            combBuf = new double[this.channels][4][];
            combPos = new int[this.channels][4];
            for (int c = 0; c < this.channels; c++)
                for (int i = 0; i < 4; i++)
                    combBuf[c][i] = new double[Math.max(16,
                            combLens[i] * this.rate / 44100)];
            int[] apLens = {225, 556};
            apBuf = new double[this.channels][2][];
            apPos = new int[this.channels][2];
            for (int c = 0; c < this.channels; c++)
                for (int i = 0; i < 2; i++)
                    apBuf[c][i] = new double[Math.max(8,
                            apLens[i] * this.rate / 44100)];
        }

        private void refreshEq(double[] db) {
            boolean same = lastEqDb != null;
            if (same) for (int i = 0; i < 5; i++)
                if (Math.abs(lastEqDb[i] - db[i]) > 0.01) { same = false; break; }
            if (same) return;
            lastEqDb = db.clone();
            double[] freqs = {60, 230, 910, 3600, 14000};
            eqCoeff = new double[5][][];
            for (int b = 0; b < 5; b++) {
                double g = clamp(db[b], -12, 12);
                eqCoeff[b] = (g == 0) ? null
                        : new double[][]{biquad(b, freqs[b], g, rate)};
            }
        }

        private void refreshMaster(double bass, double treb) {
            if (Math.abs(bass - lastBass) < 0.01
                    && Math.abs(treb - lastTreb) < 0.01) return;
            lastBass = bass; lastTreb = treb;
            mCoeff = new double[2][];
            mCoeff[0] = bass == 0 ? null : biquad(0, 120, clamp(bass, -12, 12), rate);
            mCoeff[1] = treb == 0 ? null : biquad(4, 8000, clamp(treb, -12, 12), rate);
        }

        /** Process interleaved shorts in place, frames frames. */
        public void process(short[] buf, int frames, Params p) {
            if (p.bypass) return;
            if (p.eqOn) refreshEq(p.eqDb);
            if (p.masterOn) refreshMaster(p.masterBassDb, p.masterTrebDb);
            double targetGain = clamp(p.gainFactor, 0, 4);
            if (p.masterOn)
                targetGain *= Math.pow(10.0, clamp(p.masterGainDb, -12, 18) / 20.0);
            double ceil = p.masterOn
                    ? 32767.0 * Math.pow(10.0, clamp(p.masterCeilingDb, -12, 0) / 20.0)
                    : 32767.0;
            double s = clamp(p.voiceStrength, 0, 1);
            int echoDelay = Math.max(1, (int) (0.25 * rate));
            double hpAlpha = 1.0 / (1.0 + 2.0 * Math.PI * 80.0 / rate);
            double noiseS = clamp(p.noiseStrength, 0, 1);
            double gateThresh = 150 + noiseS * 900;      // approx floor
            double closed = 0.24 - noiseS * 0.24;
            for (int f = 0; f < frames; f++) {
                smoothGain += (targetGain - smoothGain) * 0.002; // no clicks
                double[] v = new double[channels];
                for (int c = 0; c < channels; c++)
                    v[c] = buf[f * channels + c];
                // Voice FX
                if (p.voiceFx == 2) { // Robot ring mod
                    ringPhase += 2 * Math.PI * (30 + 70 * s) / rate;
                    double m = Math.sin(ringPhase);
                    double mix = 0.3 + 0.7 * s;
                    for (int c = 0; c < channels; c++)
                        v[c] = v[c] * (1 - mix) + v[c] * m * mix;
                } else if (p.voiceFx == 3) { // Echo
                    for (int c = 0; c < channels; c++) {
                        int rp = (echoPos - echoDelay + echoBuf[c].length)
                                % echoBuf[c].length;
                        double wet = echoBuf[c][rp];
                        echoBuf[c][echoPos] = v[c] + wet * (0.3 + 0.5 * s) * 0.7;
                        v[c] = v[c] * 0.72 + wet * 0.55;
                    }
                    echoPos = (echoPos + 1) % echoBuf[0].length;
                } else if (p.voiceFx == 4) { // Reverb (Freeverb-lite)
                    for (int c = 0; c < channels; c++) {
                        double in = v[c] * 0.5, acc = 0;
                        for (int i = 0; i < 4; i++) {
                            double[] cb = combBuf[c][i];
                            int pos = combPos[c][i];
                            double out = cb[pos];
                            cb[pos] = in + out * (0.70 + 0.25 * s);
                            combPos[c][i] = (pos + 1) % cb.length;
                            acc += out;
                        }
                        double wet = acc * 0.25;
                        for (int i = 0; i < 2; i++) {
                            double[] ab = apBuf[c][i];
                            int pos = apPos[c][i];
                            double out = -wet + ab[pos];
                            ab[pos] = wet + out * 0.5;
                            apPos[c][i] = (pos + 1) % ab.length;
                            wet = out;
                        }
                        v[c] = v[c] * (1 - 0.55 * s) + wet * 0.9 * s;
                    }
                }
                // Noise clean: HP + gate (approximation, as offline)
                if (p.noiseOn) {
                    double env = 0;
                    for (int c = 0; c < channels; c++) {
                        double y = hpAlpha * (hpPrevOut[c] + v[c] - hpPrevIn[c]);
                        hpPrevIn[c] = v[c]; hpPrevOut[c] = y; v[c] = y;
                        gateEnv[c] += (Math.abs(y) - gateEnv[c]) * 0.005;
                        env = Math.max(env, gateEnv[c]);
                    }
                    double target = env >= gateThresh ? 1.0 : closed;
                    gateGain += (target - gateGain)
                            * (target > gateGain ? 0.02 : 0.002);
                    for (int c = 0; c < channels; c++) v[c] *= gateGain;
                }
                // EQ
                if (p.eqOn && eqCoeff != null) {
                    for (int c = 0; c < channels; c++) {
                        double x = v[c];
                        for (int b = 0; b < 5; b++) {
                            if (eqCoeff[b] == null) continue;
                            double[] k = eqCoeff[b][0];
                            int st = b * 4;
                            double y = k[0] * x + k[1] * eqState[c][st]
                                    + k[2] * eqState[c][st + 1]
                                    - k[3] * eqState[c][st + 2]
                                    - k[4] * eqState[c][st + 3];
                            eqState[c][st + 1] = eqState[c][st];
                            eqState[c][st] = x;
                            eqState[c][st + 3] = eqState[c][st + 2];
                            eqState[c][st + 2] = y;
                            x = y;
                        }
                        v[c] = x;
                    }
                }
                // Mastering shelves + width
                if (p.masterOn) {
                    if (mCoeff != null) for (int c = 0; c < channels; c++) {
                        double x = v[c];
                        for (int b = 0; b < 2; b++) {
                            if (mCoeff[b] == null) continue;
                            double[] k = mCoeff[b];
                            int st = b * 4;
                            double y = k[0] * x + k[1] * mState[c][st]
                                    + k[2] * mState[c][st + 1]
                                    - k[3] * mState[c][st + 2]
                                    - k[4] * mState[c][st + 3];
                            mState[c][st + 1] = mState[c][st];
                            mState[c][st] = x;
                            mState[c][st + 3] = mState[c][st + 2];
                            mState[c][st + 2] = y;
                            x = y;
                        }
                        v[c] = x;
                    }
                    if (channels == 2) {
                        double mid = (v[0] + v[1]) / 2, side = (v[0] - v[1]) / 2;
                        side *= clamp(p.masterWidth, 0, 2);
                        v[0] = mid + side; v[1] = mid - side;
                    }
                    // De-esser: dynamic HF (>5 kHz) reduction.
                    double de = clamp(p.masterDeEss, 0, 1);
                    if (de > 0) {
                        double aLp = 1 - Math.exp(-2 * Math.PI * 5000.0 / rate);
                        double hfPeak = 0; double[] hf = new double[channels];
                        for (int c = 0; c < channels; c++) {
                            deLp[c] += aLp * (v[c] - deLp[c]);
                            hf[c] = v[c] - deLp[c];
                            hfPeak = Math.max(hfPeak, Math.abs(hf[c]));
                        }
                        double coef = hfPeak > deEnv ? 0.9 : 0.999;
                        deEnv = coef * deEnv + (1 - coef) * hfPeak;
                        double thresh = 32768.0 * Math.pow(10, -18.0 / 20.0);
                        double red = deEnv > thresh
                                ? Math.max(0.25, 1 - de * 0.75 * (1 - thresh / deEnv))
                                : 1.0;
                        for (int c = 0; c < channels; c++)
                            v[c] -= hf[c] * (1 - red);
                    }
                    // Compressor: threshold -18 dB, ratio 1..4.
                    double compA = clamp(p.masterComp, 0, 1);
                    if (compA > 0) {
                        double peak = 0;
                        for (int c = 0; c < channels; c++)
                            peak = Math.max(peak, Math.abs(v[c]));
                        double peakDb = peak <= 0 ? -120
                                : 20 * Math.log10(peak / 32768.0);
                        double coef = peakDb > compEnvDb ? 0.97 : 0.9995;
                        compEnvDb = coef * compEnvDb + (1 - coef) * peakDb;
                        if (compEnvDb > -18.0) {
                            double ratio = 1 + 3 * compA;
                            double grDb = -(compEnvDb + 18.0) * (1 - 1 / ratio);
                            double g = Math.pow(10, grDb / 20.0);
                            for (int c = 0; c < channels; c++) v[c] *= g;
                        }
                    }
                }
                for (int c = 0; c < channels; c++) {
                    double out = v[c] * smoothGain;
                    if (out > ceil) out = ceil + (out - ceil) * 0.1; // soft limit
                    if (out < -ceil) out = -ceil + (out + ceil) * 0.1;
                    buf[f * channels + c] = (short) clamp(
                            Math.round(out), -32768, 32767);
                }
            }
        }

        private static double[] biquad(int band, double freqHz,
                                       double gainDb, int sampleRate) {
            double freq = Math.min(freqHz, sampleRate * 0.45);
            double a = Math.pow(10.0, gainDb / 40.0);
            double w0 = 2.0 * Math.PI * freq / sampleRate;
            double cos = Math.cos(w0), sin = Math.sin(w0);
            double alpha, b0, b1, b2, a0, a1, a2;
            if (band == 0 || band == 4) {
                alpha = sin / 2.0 * Math.sqrt(2.0);
                double t = 2.0 * Math.sqrt(a) * alpha;
                if (band == 0) {
                    b0 = a * ((a + 1) - (a - 1) * cos + t);
                    b1 = 2 * a * ((a - 1) - (a + 1) * cos);
                    b2 = a * ((a + 1) - (a - 1) * cos - t);
                    a0 = (a + 1) + (a - 1) * cos + t;
                    a1 = -2 * ((a - 1) + (a + 1) * cos);
                    a2 = (a + 1) + (a - 1) * cos - t;
                } else {
                    b0 = a * ((a + 1) + (a - 1) * cos + t);
                    b1 = -2 * a * ((a - 1) + (a + 1) * cos);
                    b2 = a * ((a + 1) + (a - 1) * cos - t);
                    a0 = (a + 1) - (a - 1) * cos + t;
                    a1 = 2 * ((a - 1) - (a + 1) * cos);
                    a2 = (a + 1) - (a - 1) * cos - t;
                }
            } else {
                alpha = sin / 2.0;
                b0 = 1 + alpha * a; b1 = -2 * cos; b2 = 1 - alpha * a;
                a0 = 1 + alpha / a; a1 = -2 * cos; a2 = 1 - alpha / a;
            }
            return new double[]{b0 / a0, b1 / a0, b2 / a0, a1 / a0, a2 / a0};
        }
    }
}
