package com.lyly.audioeditor;

/**
 * Real-time preview DSP. Pure Java (no Android imports) so the JVM
 * test suite can exercise it. One Engine processes frames in place;
 * Params fields are volatile and may be changed from the UI thread
 * at any moment — the next audio block picks the change up, so
 * tapping a preset/slider changes the sound DURING playback with
 * no restart and no position reset.
 *
 * The Sound Mastering chain here is THE mastering chain: export
 * (AudioEngine.soundMastering) runs this same Engine over the file
 * in blocks, with the loudness gain/correction measured from the
 * actual file by AudioEngine.masteringPlan. Preview uses the same
 * measured plan for the decoded preview region, so preview and
 * export match in level and peak ceiling.
 *
 * Chain: voice FX (ring/echo/reverb; pitch is a read-rate in the
 * player) -> noise clean (high-pass + adaptive gate) -> 5-band EQ
 * -> mastering (30 Hz high-pass -> 5-band tone EQ -> stereo width
 * -> de-esser -> compressor -> measured loudness gain -> soft knee
 * -> limiter envelope -> correction gain -> ceiling clamp) ->
 * gain/normalize -> soft limit. A/B bypass crossfades to the dry
 * original (loudness-matched, click-free); the wet chain keeps
 * running while bypassed so echo/reverb state is never stale.
 */
public final class LiveDsp {
    private LiveDsp() { }

    public static final class Params {
        public volatile boolean bypass;          // A/B: true = dry original
        public volatile boolean abMatch = true;  // loudness-match dry in A/B
        public volatile int voiceFx = -1;        // -1 none, 0 Deep 1 Chipmunk 2 Robot 3 Echo 4 Reverb
        public volatile double voiceStrength = 0.6;
        public volatile boolean eqOn;
        public volatile double[] eqDb = new double[5];
        public volatile double gainFactor = 1.0;
        public volatile double normalizeDb;      // measured normalize gain (preview)
        public volatile boolean normalizeOn;     // preview applies measured-peak normalize
        public volatile boolean noiseOn;
        public volatile double noiseStrength = 0.5;
        /** Adaptive gate threshold (RMS units) measured from the file
         *  by AudioEngine.noiseGateThreshold; -1 = gate bypassed
         *  (whole file very quiet), -2 = not measured yet. */
        public volatile double noiseThreshold = -2.0;
        public volatile boolean masterOn;
        public volatile double masterBassDb, masterTrebDb;
        public volatile double masterWidth = 1.0;
        public volatile double masterCeilingDb = -1.0;
        public volatile double masterTargetDb = -14.0;
        /** Loudness gain measured from the actual file (plan), dB. */
        public volatile double masterGainDb;
        /** Post-limiter correction gain from the plan, dB. */
        public volatile double masterCorrectionDb;
        public volatile double masterComp = 0.5;   // compressor 0..1
        public volatile double masterDeEss = 0.3;  // de-esser 0..1
        /** Measurement only: stop mastering after the compressor
         *  (pre-loudness signal) for AudioEngine.masteringPlan. */
        public volatile boolean masterMeasurePre;
        public volatile double loopStartSec = -1, loopEndSec = -1; // trim loop
        public volatile double fadeInSec, fadeOutSec; // trim/split fades (player)
        public volatile double insertFadeSec;         // insert track fade (player)
        // Measured from the decoded preview tracks at load (player).
        public volatile double measuredPeak;          // linear 0..32768
        public volatile double measuredRmsDb = -120;
        // Multi-track live mix (Mix / Multi / Insert / Merge)
        public volatile double[] trackGain = new double[]{1,1,1,1,1,1,1,1};
        public volatile double[] trackDelaySec = new double[8];
        public volatile boolean sequence;        // Merge: tracks one after another
        public volatile double seqCrossfadeSec;  // Merge crossfade
        /** Multi: muted slots are excluded from preview duration
         *  and format exactly as export excludes them (distinct
         *  from volume 0, which export still includes). */
        public volatile boolean[] trackMuted = new boolean[8];
        /** Insert: true splice (base, inserted, base) instead of
         *  overlay mix; insertAtSec is the splice point. */
        public volatile boolean insertMode;
        public volatile double insertAtSec;
        /** Convert: force preview rate/channels to the chosen
         *  output format (0 = best format of the tracks). */
        public volatile int forceRate;
        public volatile int forceChannels;
        /** Normalize boost cap, linear (0 = no cap). Noise screen
         *  caps it so hiss is not re-amplified to full scale. */
        public volatile double normalizeMaxGain;
        /** Volume screen: normalize before the boost, as export. */
        public volatile boolean normalizeBeforeGain;
        /** False for tools whose export does not soft-limit
         *  (Trim/Split/Merge/Insert/Convert): preview peaks then
         *  match export exactly instead of being compressed. */
        public volatile boolean softLimitOn = true;
    }

    /**
     * Merge timeline, identical to export concatMany: each join's
     * crossfade is clamped to the shorter side (accumulated result
     * vs next track), so a crossfade longer than a track can
     * never scramble the order or make duration negative.
     *
     * @return {offsets[], overlaps[]} in frames; overlaps[0] = 0,
     *         overlaps[i] = crossfade frames before track i.
     */
    public static double[][] sequenceTimeline(int[] trackFrames,
                                              double crossfadeFrames) {
        int n = trackFrames.length;
        double[] offsets = new double[n];
        double[] overlaps = new double[n];
        double resultFrames = 0;
        for (int i = 0; i < n; i++) {
            if (i == 0) {
                offsets[i] = 0;
                resultFrames = trackFrames[i];
            } else {
                double xf = Double.isNaN(crossfadeFrames)
                        ? 0 : Math.max(0, crossfadeFrames);
                double overlap = Math.min(xf,
                        Math.min(resultFrames, trackFrames[i]));
                overlaps[i] = overlap;
                offsets[i] = resultFrames - overlap;
                resultFrames += trackFrames[i] - overlap;
            }
        }
        return new double[][]{offsets, overlaps};
    }

    /** Total Merge duration in frames for the timeline above. */
    public static double sequenceDurationFrames(int[] trackFrames,
                                                double crossfadeFrames) {
        if (trackFrames.length == 0) return 0;
        double[][] tl = sequenceTimeline(trackFrames, crossfadeFrames);
        int last = trackFrames.length - 1;
        return tl[0][last] + trackFrames[last];
    }

    /**
     * Gain of track t at timeline position posFrames in a Merge,
     * matching iterative export crossfades: the track fades in
     * over its own join overlap, and every later join fades the
     * accumulated result (including this track) out over its
     * overlap. Gains of all tracks sum to 1 in overlaps.
     */
    public static double sequenceGain(int t, double posFrames,
                                      double[] offsets,
                                      double[] overlaps) {
        double g = 1.0;
        if (t > 0 && overlaps[t] > 0) {
            double src = posFrames - offsets[t];
            if (src < overlaps[t]) {
                g *= clamp((src + 1.0) / (overlaps[t] + 1.0), 0, 1);
            }
        }
        for (int j = t + 1; j < offsets.length; j++) {
            if (overlaps[j] <= 0) continue;
            double src = posFrames - offsets[j];
            if (src >= 0 && src < overlaps[j]) {
                g *= 1.0 - clamp((src + 1.0) / (overlaps[j] + 1.0), 0, 1);
            }
        }
        return g;
    }

    /**
     * Insert splice mapping: at timeline position posFrames,
     * returns {trackIndex, sourceFrame} — base before the splice
     * point, inserted track, then base resumed. Total duration
     * is baseFrames + insertFrames. atFrames is clamped to the
     * base length, exactly as export insert().
     */
    public static double[] insertMap(double posFrames, double atFrames,
                                     int baseFrames, int insertFrames) {
        double at = clamp(atFrames, 0, baseFrames);
        if (posFrames < at) return new double[]{0, posFrames};
        if (posFrames < at + insertFrames) {
            return new double[]{1, posFrames - at};
        }
        return new double[]{0, posFrames - insertFrames};
    }

    /** Playback read-rate for pitch presets (matches offline pitchShift). */
    public static double rateFor(Params p) {
        if (p == null || p.bypass) return 1.0;
        double s = clamp(p.voiceStrength, 0, 1);
        if (p.voiceFx == 0) return 1.0 - 0.45 * s;   // Deep
        if (p.voiceFx == 1) return 1.0 + 0.9 * s;    // Chipmunk
        return 1.0;
    }

    /** Robot ring-mod mix: strength 0 = dry, 1 = full ring. */
    public static double robotMix(double strength) {
        return clamp(strength, 0, 1);
    }

    /** Echo feedback for a strength (shared preview/export). */
    public static double echoFeedback(double strength) {
        return 0.3 + 0.5 * clamp(strength, 0, 1);
    }

    /** Echo wet level: strength 0 = dry; 0.6 keeps the old 0.55. */
    public static double echoWet(double strength) {
        double s = clamp(strength, 0, 1);
        if (s <= 0) return 0;
        return s < 0.6 ? 0.55 * s / 0.6 : 0.55 + 0.15 * (s - 0.6) / 0.4;
    }

    /** Echo tail seconds appended by export / previewed after the end. */
    public static double echoTailSec(double strength) {
        if (echoWet(strength) <= 0) return 0;
        double fb = echoFeedback(strength);
        int repeats = Math.max(3,
                (int) Math.ceil(Math.log(0.001) / Math.log(fb)));
        return Math.min(10.0, repeats * 0.25);
    }

    /** Reverb tail seconds (amount = strength; 0 = dry, no tail). */
    public static double reverbTailSec(double strength) {
        return 2.0 * clamp(strength, 0, 1);
    }

    /** Extra preview duration so echo/reverb tails are heard. */
    public static double tailSec(Params p) {
        if (p == null || p.bypass) return 0;
        if (p.voiceFx == 3) return echoTailSec(p.voiceStrength);
        if (p.voiceFx == 4) return reverbTailSec(p.voiceStrength);
        return 0;
    }

    /**
     * Soft limiter: identity below 90% of ceiling, then an
     * algebraic knee asymptoting to the ceiling — never
     * hard-clips, never exceeds, peaks keep their shape.
     */
    public static double softLimit(double x, double ceiling) {
        double a = Math.abs(x);
        double knee = ceiling * 0.9;
        if (a <= knee) return x;
        double over = (a - knee) / (ceiling - knee);
        double y = knee + (ceiling - knee) * over / (1.0 + over);
        return x < 0 ? -y : y;
    }

    /** Clamp a trim loop to [0,duration]; returns {start,end} seconds. */
    public static double[] clampLoop(double start, double end, double duration) {
        double d = Math.max(0, duration);
        double a = Double.isNaN(start) ? 0 : clamp(start, 0, d);
        double b = (Double.isNaN(end) || end <= 0) ? d : clamp(end, 0, d);
        if (b <= a) { b = d; if (b <= a) a = 0; }
        return new double[]{a, b};
    }

    /**
     * Slider steps (x0.1 s) covering a duration without truncating
     * the tail: ceil, so the last partial 0.1 s stays reachable
     * (floor would cut up to 0.099 s off the end).
     */
    public static int sliderSteps(double durSec) {
        if (Double.isNaN(durSec) || durSec <= 0) return 1;
        return Math.max(1, (int) Math.ceil(durSec * 10));
    }

    static double clamp(double v, double lo, double hi) {
        if (Double.isNaN(v)) return lo;
        return Math.max(lo, Math.min(hi, v));
    }

    public static final class Engine {
        private final int rate, channels;
        // coefficients derived from rate, computed once
        private final double gainCoeff, bypassCoeff, matchCoeff, rmsCoeff;
        private final double hp30Alpha, hp80Alpha;
        private final double deAttack, deRelease, compAttack, compRelease, deLpCoeff;
        private final double limAttack, limRelease;
        private final double gateAttack, gateRelease, gateEnvCoeff;
        // EQ biquads: [band] coeff + [ch] state
        private double[][] eqCoeff; private final double[][] eqState;
        private double[] lastEqDb;
        // mastering tone EQ (5-band) + 30 Hz high-pass
        private double[][] mEqCoeff; private final double[][] mEqState;
        private double lastBass = 999, lastTreb = 999;
        private final double[] mHpPrevIn, mHpPrevOut;
        // noise: one-pole HP + adaptive gate
        private final double[] hpPrevIn, hpPrevOut;
        private double gateEnvSq, gateGain = 1.0;
        private boolean gatePrimed;
        // voice
        private double ringPhase;
        private final double[][] echoBuf; private int echoPos;
        private final double[][][] combBuf; private final int[][] combPos;
        private final double[][][] apBuf; private final int[][] apPos;
        // gain / A/B / mastering dynamics
        private double smoothGain = 1.0, smoothCorr = 1.0;
        private double smoothNorm = 1.0;
        private boolean gainPrimed;
        private double bypassMix; // 0 = wet, 1 = dry
        private double dryEnvSq, wetEnvSq, matchGain = 1.0;
        private final double[] deLp; private double deEnv;
        private double compEnvLin; private boolean compPrimed;
        private double compGain = 1.0, compGainTarget = 1.0;
        private int compCounter;
        private double limiterEnv = 1.0;
        // scratch (no per-frame allocation)
        private final double[] v = new double[2];
        private final double[] dry = new double[2];
        private final double[] hf = new double[2];
        private double[] blockScratch;

        public Engine(int sampleRate, int channels) {
            this.rate = sampleRate > 0 ? sampleRate : 44100;
            this.channels = Math.max(1, Math.min(2, channels));
            gainCoeff = 1 - Math.exp(-1.0 / (rate * 0.010));
            bypassCoeff = 1 - Math.exp(-1.0 / (rate * 0.015));
            matchCoeff = 1 - Math.exp(-1.0 / (rate * 0.20));
            rmsCoeff = 1 - Math.exp(-1.0 / (rate * 0.40));
            hp30Alpha = 1.0 / (1.0 + 2.0 * Math.PI * 30.0 / rate);
            hp80Alpha = 1.0 / (1.0 + 2.0 * Math.PI * 80.0 / rate);
            deAttack = Math.exp(-1.0 / Math.max(1, rate * 0.001));
            deRelease = Math.exp(-1.0 / Math.max(1, rate * 0.08));
            deLpCoeff = 1 - Math.exp(-2 * Math.PI * 5000.0 / rate);
            compAttack = Math.exp(-1.0 / Math.max(1, rate * 0.003));
            compRelease = Math.exp(-1.0 / Math.max(1, rate * 0.15));
            limAttack = Math.exp(-1.0 / Math.max(1.0, rate * 0.001));
            limRelease = Math.exp(-1.0 / Math.max(1.0, rate * 0.1));
            gateAttack = 1.0 - Math.exp(-1.0 / (rate * 0.005));
            gateRelease = 1.0 - Math.exp(-1.0 / (rate * 0.080));
            gateEnvCoeff = 1.0 - Math.exp(-1.0 / (rate * 0.010));
            eqState = new double[this.channels][5 * 4];
            mEqState = new double[this.channels][5 * 4];
            mHpPrevIn = new double[this.channels];
            mHpPrevOut = new double[this.channels];
            hpPrevIn = new double[this.channels];
            hpPrevOut = new double[this.channels];
            deLp = new double[this.channels];
            echoBuf = new double[this.channels][Math.max(1, rate / 4)]; // 0.25 s
            int[] combLens = {1557, 1617, 1491, 1422};
            combBuf = new double[this.channels][4][];
            combPos = new int[this.channels][4];
            for (int c = 0; c < this.channels; c++)
                for (int i = 0; i < 4; i++)
                    combBuf[c][i] = new double[Math.max(16,
                            (int) Math.round(combLens[i] * rate / 44100.0) + c * 23)];
            int[] apLens = {225, 556};
            apBuf = new double[this.channels][2][];
            apPos = new int[this.channels][2];
            for (int c = 0; c < this.channels; c++)
                for (int i = 0; i < 2; i++)
                    apBuf[c][i] = new double[Math.max(8,
                            (int) Math.round(apLens[i] * rate / 44100.0) + c * 11)];
        }

        /** Clear all state (seek / new file / replay from start).
         *  Gains re-prime to their targets on the next frame, so
         *  there is no first-50ms blast at the wrong level. */
        public void reset(Params p) {
            for (int c = 0; c < channels; c++) {
                java.util.Arrays.fill(eqState[c], 0);
                java.util.Arrays.fill(mEqState[c], 0);
                mHpPrevIn[c] = mHpPrevOut[c] = 0;
                hpPrevIn[c] = hpPrevOut[c] = 0;
                deLp[c] = 0;
            }
            resetFx();
            gateEnvSq = 0; gateGain = 1.0; gatePrimed = false;
            deEnv = 0; compEnvLin = 0; compPrimed = false;
            compGain = compGainTarget = 1.0; compCounter = 0;
            limiterEnv = 1.0;
            gainPrimed = false;
            bypassMix = (p != null && p.bypass) ? 1.0 : 0.0;
            dryEnvSq = wetEnvSq = 0; matchGain = 1.0;
        }

        /** Clear echo/reverb/ring state only. */
        public void resetFx() {
            ringPhase = 0; echoPos = 0;
            for (int c = 0; c < channels; c++) {
                java.util.Arrays.fill(echoBuf[c], 0);
                for (int i = 0; i < 4; i++) {
                    java.util.Arrays.fill(combBuf[c][i], 0);
                    combPos[c][i] = 0;
                }
                for (int i = 0; i < 2; i++) {
                    java.util.Arrays.fill(apBuf[c][i], 0);
                    apPos[c][i] = 0;
                }
            }
        }

        private void refreshEq(double[] db) {
            boolean same = lastEqDb != null;
            if (same) for (int i = 0; i < 5; i++)
                if (Math.abs(lastEqDb[i] - db[i]) > 0.001) { same = false; break; }
            if (same) return;
            lastEqDb = db.clone();
            eqCoeff = eqCoeffs(db, rate);
        }

        private void refreshMasterEq(double bass, double treb) {
            if (Math.abs(bass - lastBass) < 0.001
                    && Math.abs(treb - lastTreb) < 0.001 && mEqCoeff != null)
                return;
            lastBass = bass; lastTreb = treb;
            double[] db = {bass, bass * 0.6, 0, treb * 0.6, treb};
            mEqCoeff = eqCoeffs(db, rate);
        }

        private static double[][] eqCoeffs(double[] db, int rate) {
            double[] freqs = {60, 230, 910, 3600, 14000};
            double[][] coeff = new double[5][];
            for (int b = 0; b < 5; b++) {
                double g = clamp(db[b], -12, 12);
                // Band at/above Nyquist: skipped, not clamped down
                // to a different frequency (matches export EQ).
                coeff[b] = (g == 0 || freqs[b] >= rate / 2.0)
                        ? null : biquad(b, freqs[b], g, rate);
            }
            return coeff;
        }

        private void runEq(double[][] coeff, double[][] state) {
            if (coeff == null) return;
            for (int c = 0; c < channels; c++) {
                double x = v[c];
                for (int b = 0; b < 5; b++) {
                    double[] k = coeff[b];
                    if (k == null) continue;
                    int st = b * 4;
                    double y = k[0] * x + k[1] * state[c][st]
                            + k[2] * state[c][st + 1]
                            - k[3] * state[c][st + 2]
                            - k[4] * state[c][st + 3];
                    state[c][st + 1] = state[c][st];
                    state[c][st] = x;
                    state[c][st + 3] = state[c][st + 2];
                    state[c][st + 2] = y;
                    x = y;
                }
                v[c] = x;
            }
        }

        /** Process interleaved shorts in place, frames frames. */
        public void process(short[] buf, int frames, Params p) {
            int n = frames * channels;
            if (blockScratch == null || blockScratch.length < n)
                blockScratch = new double[n];
            for (int i = 0; i < n; i++) blockScratch[i] = buf[i];
            processDouble(blockScratch, frames, p);
            for (int i = 0; i < n; i++)
                buf[i] = (short) clamp(Math.round(blockScratch[i]),
                        -32768, 32767);
        }

        /** Process interleaved doubles in place (export/measurement). */
        public void processDouble(double[] buf, int frames, Params p) {
            if (p.eqOn) refreshEq(p.eqDb);
            if (p.masterOn) refreshMasterEq(p.masterBassDb, p.masterTrebDb);
            double targetGain = clamp(p.gainFactor, 0, 4)
                    * Math.pow(10.0, clamp(p.normalizeDb, -24, 24) / 20.0);
            // Normalize is its own gain, applied after the soft
            // limiter (or before the boost on the Volume screen),
            // measured from the actual processed peak and capped
            // where the tool caps it — same order as export, so
            // preview peak = export peak, no clipping baked in.
            double targetNorm = 1.0;
            if (p.normalizeOn && p.measuredPeak > 0) {
                targetNorm = 0.95 * 32767.0 / p.measuredPeak;
                if (targetNorm > 1.0 && p.normalizeMaxGain > 0)
                    targetNorm = Math.min(targetNorm, p.normalizeMaxGain);
            }
            if (p.masterOn && !p.masterMeasurePre)
                targetGain *= Math.pow(10.0,
                        clamp(p.masterGainDb, -24, 24) / 20.0);
            double targetCorr = p.masterOn
                    ? Math.pow(10.0, clamp(p.masterCorrectionDb, -12, 12) / 20.0)
                    : 1.0;
            if (!gainPrimed) {
                smoothGain = targetGain;
                smoothCorr = targetCorr;
                smoothNorm = targetNorm;
                gainPrimed = true;
            }
            double ceil = 32767.0 * Math.pow(10.0,
                    clamp(p.masterCeilingDb, -12, 0) / 20.0);
            double knee = 32768.0 * Math.pow(10.0, -12.0 / 20.0);
            double s = clamp(p.voiceStrength, 0, 1);
            double noiseS = clamp(p.noiseStrength, 0, 1);
            double gateThresh = p.noiseThreshold;
            if (gateThresh < -1.5) gateThresh = 150 + noiseS * 900; // unmeasured fallback
            double closed = 0.24 - noiseS * 0.24;
            double bypassTarget = p.bypass ? 1.0 : 0.0;
            boolean matchOn = p.abMatch
                    && Math.abs(p.gainFactor - 1.0) < 0.001
                    && Math.abs(p.normalizeDb) < 0.01 && !p.normalizeOn;
            for (int f = 0; f < frames; f++) {
                smoothGain += (targetGain - smoothGain) * gainCoeff;
                smoothCorr += (targetCorr - smoothCorr) * gainCoeff;
                smoothNorm += (targetNorm - smoothNorm) * gainCoeff;
                bypassMix += (bypassTarget - bypassMix) * bypassCoeff;
                if (Math.abs(bypassTarget - bypassMix) < 0.01)
                    bypassMix = bypassTarget;
                for (int c = 0; c < channels; c++) {
                    dry[c] = buf[f * channels + c];
                    v[c] = dry[c];
                }
                // Voice FX (exact export formulas; strength 0 = dry)
                if (p.voiceFx == 2 && s > 0) { // Robot ring mod
                    double m = Math.sin(ringPhase);
                    ringPhase += 2 * Math.PI * (30 + 70 * s) / rate;
                    double mix = robotMix(s);
                    for (int c = 0; c < channels; c++)
                        v[c] = v[c] * (1 - mix) + v[c] * m * mix;
                } else if (p.voiceFx == 3 && s > 0) { // Echo
                    double fb = echoFeedback(s), wet = echoWet(s);
                    for (int c = 0; c < channels; c++) {
                        double echoSample = echoBuf[c][echoPos];
                        echoBuf[c][echoPos] = v[c] + fb * echoSample;
                        v[c] = v[c] + wet * echoSample;
                    }
                    echoPos = (echoPos + 1) % echoBuf[0].length;
                } else if (p.voiceFx == 4 && s > 0) { // Reverb
                    double feedback = 0.62 + 0.30 * s;
                    double dryGain = 1.0 - 0.3 * s;
                    for (int c = 0; c < channels; c++) {
                        double combIn = v[c] * 0.35, wet = 0;
                        for (int i = 0; i < 4; i++) {
                            double[] cb = combBuf[c][i];
                            int pos = combPos[c][i];
                            double y = cb[pos];
                            cb[pos] = combIn + y * feedback;
                            combPos[c][i] = (pos + 1) % cb.length;
                            wet += y;
                        }
                        wet /= 4;
                        for (int i = 0; i < 2; i++) {
                            double[] ab = apBuf[c][i];
                            int pos = apPos[c][i];
                            double delayed = ab[pos];
                            double y = -0.5 * wet + delayed;
                            ab[pos] = wet + 0.5 * y;
                            apPos[c][i] = (pos + 1) % ab.length;
                            wet = y;
                        }
                        v[c] = v[c] * dryGain + wet * s;
                    }
                }
                // Noise clean: HP 80 Hz + adaptive gate (same
                // threshold/closed gain/attack/release as export).
                if (p.noiseOn) {
                    double ms = 0;
                    for (int c = 0; c < channels; c++) {
                        double y = hp80Alpha * (hpPrevOut[c] + v[c] - hpPrevIn[c]);
                        hpPrevIn[c] = v[c]; hpPrevOut[c] = y; v[c] = y;
                        ms += y * y;
                    }
                    ms /= channels;
                    if (!gatePrimed) {
                        gateEnvSq = ms;
                        gateGain = (gateThresh < 0
                                || Math.sqrt(ms) >= gateThresh) ? 1.0 : closed;
                        gatePrimed = true;
                    } else {
                        gateEnvSq += (ms - gateEnvSq) * gateEnvCoeff;
                        double target = (gateThresh < 0
                                || Math.sqrt(gateEnvSq) >= gateThresh)
                                ? 1.0 : closed;
                        gateGain += (target - gateGain)
                                * (target > gateGain ? gateAttack : gateRelease);
                    }
                    for (int c = 0; c < channels; c++) v[c] *= gateGain;
                }
                // EQ screen
                if (p.eqOn) runEq(eqCoeff, eqState);
                // Sound Mastering chain (same as export)
                if (p.masterOn) {
                    for (int c = 0; c < channels; c++) { // HP 30 Hz
                        double y = hp30Alpha
                                * (mHpPrevOut[c] + v[c] - mHpPrevIn[c]);
                        mHpPrevIn[c] = v[c]; mHpPrevOut[c] = y; v[c] = y;
                    }
                    runEq(mEqCoeff, mEqState);       // tone EQ
                    if (channels == 2) {             // stereo width
                        double mid = (v[0] + v[1]) / 2, side = (v[0] - v[1]) / 2;
                        side *= clamp(p.masterWidth, 0, 2);
                        v[0] = mid + side; v[1] = mid - side;
                    }
                    double de = clamp(p.masterDeEss, 0, 1); // de-esser
                    if (de > 0) {
                        double aLp = deLpCoeff;
                        double hfPeak = 0;
                        for (int c = 0; c < channels; c++) {
                            deLp[c] += aLp * (v[c] - deLp[c]);
                            hf[c] = v[c] - deLp[c];
                            hfPeak = Math.max(hfPeak, Math.abs(hf[c]));
                        }
                        double coef = hfPeak > deEnv ? deAttack : deRelease;
                        deEnv = coef * deEnv + (1 - coef) * hfPeak;
                        double thresh = 32768.0 * Math.pow(10, -18.0 / 20.0);
                        double red = deEnv > thresh
                                ? Math.max(0.25, 1 - de * 0.75 * (1 - thresh / deEnv))
                                : 1.0;
                        for (int c = 0; c < channels; c++)
                            v[c] -= hf[c] * (1 - red);
                    }
                    double compA = clamp(p.masterComp, 0, 1); // compressor
                    if (compA > 0) {
                        // Linear peak envelope, threshold -18 dB,
                        // ratio 1..4; gain recomputed at control
                        // rate (every 32 frames, frame-count aligned
                        // so preview and export stay identical).
                        double peak = 0;
                        for (int c = 0; c < channels; c++)
                            peak = Math.max(peak, Math.abs(v[c]));
                        if (!compPrimed) {
                            compEnvLin = peak; // no first-transient blast
                            compPrimed = true;
                        } else {
                            double coef = peak > compEnvLin
                                    ? compAttack : compRelease;
                            compEnvLin = coef * compEnvLin
                                    + (1 - coef) * peak;
                        }
                        if ((compCounter++ & 31) == 0) {
                            double thresh = 32768.0
                                    * Math.pow(10, -18.0 / 20.0);
                            if (compEnvLin > thresh) {
                                double ratio = 1 + 3 * compA;
                                compGainTarget = Math.pow(
                                        thresh / compEnvLin,
                                        1 - 1 / ratio);
                            } else {
                                compGainTarget = 1.0;
                            }
                        }
                        compGain += (compGainTarget - compGain) * 0.05;
                        for (int c = 0; c < channels; c++) v[c] *= compGain;
                    }
                }
                if (p.masterOn && p.masterMeasurePre) {
                    // Pre-loudness signal for plan measurement.
                    for (int c = 0; c < channels; c++)
                        buf[f * channels + c] = v[c];
                    continue;
                }
                if (p.normalizeBeforeGain && !p.masterOn)
                    for (int c = 0; c < channels; c++) v[c] *= smoothNorm;
                for (int c = 0; c < channels; c++) v[c] *= smoothGain;
                if (p.masterOn) {
                    // Soft knee above -12 dBFS, then limiter envelope,
                    // correction gain, hard ceiling clamp.
                    double framePeak = 0;
                    for (int c = 0; c < channels; c++) {
                        double a = Math.abs(v[c]);
                        if (a > knee) {
                            double over = a - knee;
                            double comp = knee + over
                                    / (1.0 + over / (32768.0 - knee) * 1.5);
                            v[c] = Math.signum(v[c]) * comp;
                        }
                        framePeak = Math.max(framePeak, Math.abs(v[c]));
                    }
                    double need = framePeak > ceil ? ceil / framePeak : 1.0;
                    if (need < limiterEnv)
                        limiterEnv = limAttack * limiterEnv
                                + (1 - limAttack) * need;
                    else
                        limiterEnv = limRelease * limiterEnv
                                + (1 - limRelease) * need;
                    if (limiterEnv > 1.0) limiterEnv = 1.0;
                    for (int c = 0; c < channels; c++) {
                        double out = v[c] * limiterEnv * smoothCorr;
                        if (out > ceil) out = ceil;
                        if (out < -ceil) out = -ceil;
                        v[c] = out;
                    }
                } else if (p.softLimitOn) {
                    for (int c = 0; c < channels; c++)
                        v[c] = softLimit(v[c], 32767.0);
                }
                if (!p.normalizeBeforeGain && !p.masterOn
                        && p.normalizeOn) {
                    for (int c = 0; c < channels; c++) {
                        v[c] *= smoothNorm;
                        // Safety clamp only: with a measured peak
                        // this never engages in steady state.
                        if (v[c] > 32767.0) v[c] = 32767.0;
                        if (v[c] < -32768.0) v[c] = -32768.0;
                    }
                }
                // A/B: crossfade wet <-> dry original, dry level
                // matched to wet loudness (within +/-6 dB).
                double dryMs = 0, wetMs = 0;
                for (int c = 0; c < channels; c++) {
                    dryMs += dry[c] * dry[c];
                    wetMs += v[c] * v[c];
                }
                dryEnvSq += (dryMs / channels - dryEnvSq) * rmsCoeff;
                wetEnvSq += (wetMs / channels - wetEnvSq) * rmsCoeff;
                double matchTarget = 1.0;
                if (matchOn && dryEnvSq > 10000 && wetEnvSq > 10000)
                    matchTarget = clamp(Math.sqrt(wetEnvSq / dryEnvSq),
                            0.5, 2.0);
                matchGain += (matchTarget - matchGain) * matchCoeff;
                for (int c = 0; c < channels; c++) {
                    double dryOut = dry[c] * (matchOn ? matchGain : 1.0);
                    buf[f * channels + c] = bypassMix == 0 ? v[c]
                            : bypassMix == 1 ? dryOut
                            : v[c] * (1 - bypassMix) + dryOut * bypassMix;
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
