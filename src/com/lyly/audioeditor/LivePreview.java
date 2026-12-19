package com.lyly.audioeditor;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;

/**
 * Streaming live-preview player: decoded PCM tracks (capped at
 * decode time) are resampled to the best format of the active
 * tracks — highest rate (max 48 kHz for the phone output), stereo
 * if any active track is stereo — or to the forced Convert format,
 * then mixed / sequenced / spliced in real time exactly as export
 * combines them:
 *
 * - Merge: sequence with per-join crossfade clamped as export.
 * - Insert: true splice (base, inserted, base), duration adds.
 * - Multi: muted tracks excluded from duration/format as export;
 *   unmuting plays them immediately in the current format and the
 *   duration extends live.
 * - Mix/Multi sums accumulate in double precision and are
 *   soft-limited by LiveDsp, never flat-top clipped first.
 *
 * Params changes apply to the next small block (~23 ms) without
 * restarting or moving the play position. The normalize peak is
 * measured from the actual processed preview signal (same chain
 * as export), re-measured in the background when settings change.
 *
 * Lifecycle: one playback thread per preview object, created on
 * first play and reused across pause/end/replay (double Play can
 * never create a second AudioTrack). Pause/seek flush the track
 * immediately, so they are heard at once. Seek resets DSP state
 * (no stale echo/reverb tail). A/B bypass plays the true dry
 * original (Merge: plain join; Insert/Mix/Multi: first active
 * track). Stop/dispose never blocks the UI thread.
 */
public final class LivePreview {
    /** Preview decodes at most this many minutes per track. */
    static final double MAX_MINUTES = 8.0;
    private static final int BLOCK_FRAMES = 1024;

    interface Listener {
        void onError(String message);
    }

    private final AudioEngine.Pcm[] tracks;
    private final int[] slotOfTrack;
    private final int[] trackFrames;
    private final int rate, channels;
    private volatile LiveDsp.Params params;
    private final LiveDsp.Engine dsp;
    private final Context appContext;
    private volatile Listener listener;

    private final Object lock = new Object();
    private volatile Thread thread;
    private volatile AudioTrack track;
    private volatile boolean disposed;
    private volatile boolean playing;
    private volatile boolean flushRequested;
    private volatile boolean resetRequested;
    private volatile double posFrames;
    volatile boolean ended;

    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private boolean focusHeld;

    // reused scratch (no per-block allocation in the loop)
    private final double[] mixBuf;
    private final short[] buf;
    private final double[] frameScratch = new double[2];
    private final double[] rawScratch = new double[2];
    private double[][] cachedTimeline;
    private double cachedTimelineXf = -1;

    // effective-peak re-measurement state
    private final Object measureLock = new Object();
    private String measuredSig;
    private String measuringSig;
    private String pendingSig;

    public LivePreview(Context context, AudioEngine.Pcm[] in, int[] slotOfTrack,
                LiveDsp.Params params) {
        this.appContext = context != null
                ? context.getApplicationContext() : null;
        this.slotOfTrack = slotOfTrack;
        this.params = params;
        // Format from active (unmuted) tracks only, as export.
        java.util.List<AudioEngine.Pcm> active =
                new java.util.ArrayList<AudioEngine.Pcm>();
        double sumDur = 0, maxDur = 0;
        for (int t = 0; t < in.length; t++) {
            sumDur += in[t].durationSec();
            maxDur = Math.max(maxDur, in[t].durationSec());
            if (!isMuted(params, slotOfTrack[t])) active.add(in[t]);
        }
        if (active.isEmpty()) {
            for (AudioEngine.Pcm p : in) active.add(p);
        }
        double estDur = (params.sequence || params.insertMode)
                ? sumDur : maxDur;
        int[] fmt = AudioEngine.bestFormat(
                active.toArray(new AudioEngine.Pcm[0]), estDur);
        int r = Math.min(48000, fmt[0]);
        int ch = fmt[1];
        if (params.forceRate > 0) r = params.forceRate;
        if (params.forceChannels > 0) ch = params.forceChannels;
        rate = r;
        channels = Math.max(1, Math.min(2, ch));
        tracks = new AudioEngine.Pcm[in.length];
        trackFrames = new int[in.length];
        int maxFrames = (int) (MAX_MINUTES * 60 * rate);
        for (int t = 0; t < in.length; t++) {
            AudioEngine.Pcm p = in[t];
            if (p.sampleRate != rate || p.channels != channels)
                p = AudioEngine.resample(p, rate, channels);
            tracks[t] = p;
            // Cap is enforced at decode; this only bounds playback
            // if a longer PCM is handed in. No truncation copy.
            trackFrames[t] = Math.min(p.data.length / channels, maxFrames);
        }
        mixBuf = new double[BLOCK_FRAMES * channels];
        buf = new short[BLOCK_FRAMES * channels];
        dsp = new LiveDsp.Engine(rate, channels);
        dsp.reset(params);
        measureLevels();
    }

    private static boolean isMuted(LiveDsp.Params p, int slot) {
        return p != null && slot >= 0 && slot < p.trackMuted.length
                && p.trackMuted[slot];
    }

    public int sampleRate() { return rate; }
    public int channelCount() { return channels; }

    /** Dry peak/RMS + noise threshold at load; if normalize is on,
     *  the peak is then measured from the processed signal. */
    private void measureLevels() {
        AudioEngine.Pcm p = tracks[0];
        int n = Math.min(p.data.length, trackFrames[0] * channels);
        int peak = 0;
        double sumSq = 0;
        for (int i = 0; i < n; i++) {
            int v = Math.abs((int) p.data[i]);
            if (v > peak) peak = v;
            sumSq += (double) p.data[i] * p.data[i];
        }
        params.measuredPeak = peak;
        params.measuredRmsDb = (n == 0 || sumSq <= 0) ? -120
                : 20.0 * Math.log10(Math.sqrt(sumSq / n) / 32768.0);
        if (params.noiseOn) {
            params.noiseThreshold = AudioEngine.noiseGateThreshold(
                    p, params.noiseStrength);
            applyNoiseNormalizeCap(params);
        }
        if (params.normalizeOn && !params.masterOn) {
            double eff = measureEffectivePeak(params);
            if (eff > 0) params.measuredPeak = eff;
            synchronized (measureLock) {
                measuredSig = signature(params);
            }
        }
    }

    /** Noise normalize cap: +6 dB if gate bypassed (quiet hiss),
     *  +20 dB otherwise — same as export noiseCleanNormalize. */
    private static void applyNoiseNormalizeCap(LiveDsp.Params p) {
        if (p.noiseOn) {
            p.normalizeMaxGain = p.noiseThreshold < 0 ? 2.0 : 10.0;
        }
    }

    /** Re-measure the noise gate threshold after a strength change
     *  (background; the new threshold applies when ready). */
    void recomputeNoiseThreshold(final double strength) {
        final AudioEngine.Pcm p = tracks[0];
        new Thread(new Runnable() {
            @Override public void run() {
                double t = AudioEngine.noiseGateThreshold(p, strength);
                if (!disposed && params.noiseOn
                        && Math.abs(params.noiseStrength - strength) < 0.001) {
                    params.noiseThreshold = t;
                    applyNoiseNormalizeCap(params);
                    synchronized (measureLock) { measuredSig = null; }
                }
            }
        }, "noise-threshold").start();
    }

    AudioEngine.Pcm trackPcm(int index) {
        return tracks[Math.max(0, Math.min(tracks.length - 1, index))];
    }

    void setListener(Listener l) { listener = l; }

    /** Rebind to a rebuilt screen's Params, keeping position. */
    void setParams(LiveDsp.Params p) {
        if (p == null || p == params) return;
        // Carry measured values over to the new screen's params.
        p.bypass = params.bypass;
        p.measuredPeak = params.measuredPeak;
        p.measuredRmsDb = params.measuredRmsDb;
        if (p.noiseOn && params.noiseThreshold > -1.5) {
            p.noiseThreshold = params.noiseThreshold;
            applyNoiseNormalizeCap(p);
        }
        if (p.masterOn) {
            p.masterGainDb = params.masterGainDb;
            p.masterCorrectionDb = params.masterCorrectionDb;
        }
        params = p;
        synchronized (measureLock) { measuredSig = null; }
    }

    LiveDsp.Params params() { return params; }

    // ---- timeline ------------------------------------------------

    private int firstActiveTrack() {
        for (int t = 0; t < tracks.length; t++) {
            if (!isMuted(params, slotOfTrack[t])) return t;
        }
        return 0;
    }

    /** Duration in frames of the current timeline (no FX tail). */
    private double timelineFrames(LiveDsp.Params p) {
        if (p.bypass) {
            if (p.sequence) {
                double sum = 0;
                for (int f : trackFrames) sum += f;
                return sum;
            }
            return trackFrames[firstActiveTrack()];
        }
        if (p.sequence) {
            return LiveDsp.sequenceDurationFrames(trackFrames,
                    Math.max(0, p.seqCrossfadeSec * rate));
        }
        if (p.insertMode && tracks.length >= 2) {
            return (double) trackFrames[0] + trackFrames[1];
        }
        double end = 0;
        for (int t = 0; t < tracks.length; t++) {
            if (isMuted(p, slotOfTrack[t])) continue;
            int sl = slotOfTrack[t];
            double d = sl < p.trackDelaySec.length
                    ? Math.max(0, p.trackDelaySec[sl]) : 0;
            end = Math.max(end, d * rate + trackFrames[t]);
        }
        return end;
    }

    public double durationSec() {
        return timelineFrames(params) / rate + LiveDsp.tailSec(params);
    }

    double positionSec() { return posFrames / rate; }
    boolean isPlaying() { return playing && !disposed; }
    boolean isActive() { return !disposed && thread != null; }

    void seekSec(double sec) {
        posFrames = LiveDsp.clamp(sec, 0, durationSec()) * rate;
        ended = false;
        resetRequested = true;
        flushRequested = true;
        flushTrack();
    }

    /**
     * Render one timeline frame (all channels) into out[0..channels)
     * as unclamped doubles, exactly as export combines the tracks.
     * Loop-region fades are applied by the caller.
     */
    private void renderFrame(double pos, LiveDsp.Params p, double[] out) {
        for (int c = 0; c < channels; c++) out[c] = 0;
        if (p.bypass) {
            if (p.sequence) {
                double acc = 0;
                for (int t = 0; t < tracks.length; t++) {
                    if (pos >= acc && pos < acc + trackFrames[t]) {
                        addTrackSample(t, pos - acc, 1.0, out);
                        return;
                    }
                    acc += trackFrames[t];
                }
            } else {
                int t = firstActiveTrack();
                if (pos >= 0 && pos < trackFrames[t]) {
                    addTrackSample(t, pos, 1.0, out);
                }
            }
            return;
        }
        if (p.sequence) {
            double xf = Math.max(0, p.seqCrossfadeSec * rate);
            if (cachedTimeline == null || cachedTimelineXf != xf) {
                cachedTimeline = LiveDsp.sequenceTimeline(trackFrames, xf);
                cachedTimelineXf = xf;
            }
            double[][] tl = cachedTimeline;
            for (int t = 0; t < tracks.length; t++) {
                double src = pos - tl[0][t];
                if (src < 0 || src >= trackFrames[t]) continue;
                double g = LiveDsp.sequenceGain(t, pos, tl[0], tl[1]);
                if (g != 0) addTrackSample(t, src, g, out);
            }
            return;
        }
        if (p.insertMode && tracks.length >= 2) {
            double[] map = LiveDsp.insertMap(pos,
                    Math.max(0, p.insertAtSec) * rate,
                    trackFrames[0], trackFrames[1]);
            int t = (int) map[0];
            double src = map[1];
            if (src < 0 || src >= trackFrames[t]) return;
            if (t == 0) {
                addTrackSample(0, src, 1.0, out);
                return;
            }
            int sl = slotOfTrack[1];
            double vol = sl < p.trackGain.length ? p.trackGain[sl] : 1.0;
            double fadeGain = 1.0;
            double fadeF = Math.min(
                    Math.max(0, p.insertFadeSec * rate),
                    trackFrames[1]);
            if (fadeF > 0) {
                // Same ramps as export fade() on the insert.
                if (src < fadeF) fadeGain *= src / fadeF;
                double fromEnd = trackFrames[1] - 1 - src;
                if (fromEnd < fadeF) {
                    fadeGain *= Math.max(0, fromEnd) / fadeF;
                }
            }
            // Export order: gainSoftLimit(insert, vol), then fade.
            // Base samples are never soft-limited.
            rawScratch[0] = 0; rawScratch[1] = 0;
            addTrackSample(1, src, 1.0, rawScratch);
            double[] raw = rawScratch;
            for (int c = 0; c < channels; c++) {
                out[c] += LiveDsp.softLimit(raw[c] * vol, 32767.0)
                        * fadeGain;
            }
            return;
        }
        for (int t = 0; t < tracks.length; t++) {
            if (isMuted(p, slotOfTrack[t])) continue;
            int sl = slotOfTrack[t];
            double delay = sl < p.trackDelaySec.length
                    ? Math.max(0, p.trackDelaySec[sl]) * rate : 0;
            double src = pos - delay;
            if (src < 0 || src >= trackFrames[t]) continue;
            double g = sl < p.trackGain.length ? p.trackGain[sl] : 1.0;
            if (g != 0) addTrackSample(t, src, g, out);
        }
    }

    /** One rendered timeline frame (unclamped doubles), for
     *  tests and diagnostics. */
    public double[] previewFrame(double posSec) {
        double[] out = new double[channels];
        renderFrame(posSec * rate, params, out);
        return out;
    }

    private void addTrackSample(int t, double src, double gain,
                                double[] out) {
        int i0 = (int) src;
        if (i0 < 0 || i0 >= trackFrames[t]) return;
        double frac = src - i0;
        int i1 = Math.min(trackFrames[t] - 1, i0 + 1);
        for (int c = 0; c < channels; c++) {
            double a = tracks[t].data[i0 * channels + c];
            double b = tracks[t].data[i1 * channels + c];
            out[c] += (a + (b - a) * frac) * gain;
        }
    }

    // ---- effective peak (normalize preview = export) -------------

    private String signature(LiveDsp.Params p) {
        StringBuilder sb = new StringBuilder();
        sb.append(p.sequence).append('/').append(p.insertMode)
                .append('/').append(p.eqOn).append('/').append(p.noiseOn)
                .append('/').append(p.voiceFx).append('/')
                .append(Math.round(p.voiceStrength * 100)).append('/')
                .append(Math.round(p.noiseStrength * 100)).append('/')
                .append(Math.round(p.gainFactor * 100)).append('/')
                .append(Math.round(p.seqCrossfadeSec * 10)).append('/')
                .append(Math.round(p.insertAtSec * 10)).append('/')
                .append(Math.round(p.insertFadeSec * 100)).append('/')
                .append(Math.round(p.loopStartSec * 10)).append('/')
                .append(Math.round(p.loopEndSec * 10)).append('/')
                .append(Math.round(p.fadeInSec * 100)).append('/')
                .append(Math.round(p.fadeOutSec * 100)).append('/')
                .append(p.normalizeBeforeGain).append('/')
                .append(p.softLimitOn);
        for (double g : p.trackGain) sb.append('/').append(Math.round(g * 100));
        for (double d : p.trackDelaySec) sb.append('/').append(Math.round(d * 10));
        for (boolean m : p.trackMuted) sb.append(m ? "/1" : "/0");
        for (double e : p.eqDb) sb.append('/').append(Math.round(e * 10));
        return sb.toString();
    }

    /**
     * Called from the UI polling loop: if normalize is on and the
     * settings that affect the processed peak changed, re-measure
     * in the background (one at a time, latest settings win).
     */
    void maybeRemeasure() {
        LiveDsp.Params p = params;
        if (disposed || !p.normalizeOn || p.masterOn) return;
        final String sig = signature(p);
        synchronized (measureLock) {
            if (sig.equals(measuredSig) || sig.equals(measuringSig)) {
                return;
            }
            if (measuringSig != null) {
                pendingSig = sig;
                return;
            }
            measuringSig = sig;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                String current = sig;
                while (current != null && !disposed) {
                    double eff = measureEffectivePeak(params);
                    String next;
                    synchronized (measureLock) {
                        if (eff > 0 && current.equals(signature(params))) {
                            params.measuredPeak = eff;
                            measuredSig = current;
                        }
                        next = pendingSig;
                        pendingSig = null;
                        measuringSig = next;
                    }
                    current = next;
                }
            }
        }, "peak-measure").start();
    }

    /**
     * Peak of the processed preview signal with normalize off —
     * the same value export normalize measures after processing.
     * Simulates the timeline render + LiveDsp chain in blocks.
     */
    private double measureEffectivePeak(LiveDsp.Params src) {
        try {
            LiveDsp.Params p = copyParams(src);
            p.bypass = false;
            p.normalizeOn = false;
            if (p.normalizeBeforeGain) {
                // Volume: normalize measures the dry peak, before
                // boost and soft limiting.
                p.gainFactor = 1.0;
                p.softLimitOn = false;
            }
            double totalF = timelineFrames(p)
                    + LiveDsp.tailSec(p) * rate;
            double[] bounds = new double[2];
            loopBoundsFor(p, totalF, bounds);
            double start = bounds[0], end = bounds[1];
            if (end <= start) return -1;
            double readRate = LiveDsp.rateFor(p);
            LiveDsp.Engine engine = new LiveDsp.Engine(rate, channels);
            engine.reset(p);
            double[] block = new double[BLOCK_FRAMES * channels];
            double[] frame = new double[2];
            double peak = 0;
            double pos = start;
            double fadeInF = p.fadeInSec * rate;
            double fadeOutF = p.fadeOutSec * rate;
            boolean hasLoop = p.loopStartSec >= 0;
            while (pos < end && !disposed) {
                int filled = 0;
                while (filled < BLOCK_FRAMES && pos < end) {
                    renderFrame(pos, p, frame);
                    double fadeGain = 1.0;
                    if (hasLoop) {
                        if (fadeInF > 0 && pos - start < fadeInF)
                            fadeGain *= Math.max(0, (pos - start) / fadeInF);
                        if (fadeOutF > 0 && end - pos < fadeOutF)
                            fadeGain *= Math.max(0, (end - pos) / fadeOutF);
                    }
                    for (int c = 0; c < channels; c++) {
                        block[filled * channels + c] = frame[c] * fadeGain;
                    }
                    filled++;
                    pos += readRate;
                }
                engine.processDouble(block, filled, p);
                for (int i = 0; i < filled * channels; i++) {
                    double a = Math.abs(block[i]);
                    if (a > peak) peak = a;
                }
            }
            return peak;
        } catch (Throwable t) {
            return -1;
        }
    }

    private static LiveDsp.Params copyParams(LiveDsp.Params src) {
        LiveDsp.Params p = new LiveDsp.Params();
        p.bypass = src.bypass;
        p.abMatch = src.abMatch;
        p.voiceFx = src.voiceFx;
        p.voiceStrength = src.voiceStrength;
        p.eqOn = src.eqOn;
        p.eqDb = src.eqDb.clone();
        p.gainFactor = src.gainFactor;
        p.normalizeDb = src.normalizeDb;
        p.normalizeOn = src.normalizeOn;
        p.noiseOn = src.noiseOn;
        p.noiseStrength = src.noiseStrength;
        p.noiseThreshold = src.noiseThreshold;
        p.masterOn = src.masterOn;
        p.masterBassDb = src.masterBassDb;
        p.masterTrebDb = src.masterTrebDb;
        p.masterWidth = src.masterWidth;
        p.masterCeilingDb = src.masterCeilingDb;
        p.masterTargetDb = src.masterTargetDb;
        p.masterGainDb = src.masterGainDb;
        p.masterCorrectionDb = src.masterCorrectionDb;
        p.masterComp = src.masterComp;
        p.masterDeEss = src.masterDeEss;
        p.loopStartSec = src.loopStartSec;
        p.loopEndSec = src.loopEndSec;
        p.fadeInSec = src.fadeInSec;
        p.fadeOutSec = src.fadeOutSec;
        p.insertFadeSec = src.insertFadeSec;
        p.measuredPeak = src.measuredPeak;
        p.measuredRmsDb = src.measuredRmsDb;
        p.trackGain = src.trackGain.clone();
        p.trackDelaySec = src.trackDelaySec.clone();
        p.sequence = src.sequence;
        p.seqCrossfadeSec = src.seqCrossfadeSec;
        p.trackMuted = src.trackMuted.clone();
        p.insertMode = src.insertMode;
        p.insertAtSec = src.insertAtSec;
        p.forceRate = src.forceRate;
        p.forceChannels = src.forceChannels;
        p.normalizeMaxGain = src.normalizeMaxGain;
        p.normalizeBeforeGain = src.normalizeBeforeGain;
        p.softLimitOn = src.softLimitOn;
        return p;
    }

    // ---- playback --------------------------------------------------

    void play() {
        if (disposed) return;
        synchronized (lock) {
            if (ended || posFrames >= durationSec() * rate - 1) {
                posFrames = loopStartFrames();
                ended = false;
                resetRequested = true;
                flushRequested = true;
            }
            playing = true;
            if (thread == null) {
                thread = new Thread(new Runnable() {
                    @Override public void run() { loop(); }
                }, "live-preview");
                thread.setDaemon(true);
                thread.start();
            }
            lock.notifyAll();
        }
        requestFocus();
    }

    void pause() {
        playing = false;
        flushTrack(); // silence now, not after the queued buffer
        synchronized (lock) { lock.notifyAll(); }
    }

    boolean isDisposed() { return disposed; }

    /**
     * Stop and release; never joins/blocks the calling thread.
     * The playback thread owns the AudioTrack and releases it in
     * its finally block; stop only flags, flushes (unblocks a
     * queued write) and interrupts the wait. Safe to call twice
     * and from any thread.
     */
    void stop() {
        disposed = true;
        playing = false;
        flushTrack();
        synchronized (lock) { lock.notifyAll(); }
        Thread t = thread;
        if (t != null) t.interrupt();
        abandonFocus();
    }

    private void flushTrack() {
        AudioTrack t = track;
        if (t != null) {
            try { t.pause(); t.flush(); } catch (Exception ignored) { }
        }
    }

    private double loopStartFrames() {
        if (!params.bypass && params.loopStartSec >= 0) {
            double dur = durationSec();
            double a = LiveDsp.clamp(params.loopStartSec, 0, dur);
            return a * rate;
        }
        return 0;
    }

    private void loopBounds(double[] out) {
        loopBoundsFor(params, durationSec() * rate, out);
    }

    private void loopBoundsFor(LiveDsp.Params p, double totalF,
                               double[] out) {
        out[0] = 0;
        out[1] = totalF;
        if (!p.bypass && p.loopStartSec >= 0) {
            double dur = totalF / rate;
            double a = LiveDsp.clamp(p.loopStartSec, 0, dur);
            double b = (Double.isNaN(p.loopEndSec) || p.loopEndSec <= 0)
                    ? dur : LiveDsp.clamp(p.loopEndSec, 0, dur);
            if (b <= a) { b = dur; if (b <= a) a = 0; }
            out[0] = a * rate;
            out[1] = b * rate;
        }
    }

    private void requestFocus() {
        if (appContext == null || focusHeld) return;
        try {
            if (audioManager == null)
                audioManager = (AudioManager) appContext
                        .getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null) return;
            AudioManager.OnAudioFocusChangeListener change =
                    new AudioManager.OnAudioFocusChangeListener() {
                @Override public void onAudioFocusChange(int focusChange) {
                    if (focusChange == AudioManager.AUDIOFOCUS_LOSS
                            || focusChange
                                    == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                        focusHeld = false;
                        pause();
                    }
                }
            };
            int result;
            if (Build.VERSION.SDK_INT >= 26) {
                focusRequest = new AudioFocusRequest.Builder(
                        AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(
                                        AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setOnAudioFocusChangeListener(change)
                        .build();
                result = audioManager.requestAudioFocus(focusRequest);
            } else {
                result = audioManager.requestAudioFocus(change,
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
            }
            focusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        } catch (Exception ignored) {
        }
    }

    private void abandonFocus() {
        if (audioManager == null || !focusHeld) return;
        try {
            if (Build.VERSION.SDK_INT >= 26 && focusRequest != null)
                audioManager.abandonAudioFocusRequest(focusRequest);
            else
                audioManager.abandonAudioFocus(null);
        } catch (Exception ignored) {
        }
        focusHeld = false;
    }

    private void reportError(String message) {
        Listener l = listener;
        if (l != null) l.onError(message);
    }

    private void loop() {
        int channelMask = channels == 2
                ? AudioFormat.CHANNEL_OUT_STEREO
                : AudioFormat.CHANNEL_OUT_MONO;
        int minBuf = AudioTrack.getMinBufferSize(rate, channelMask,
                AudioFormat.ENCODING_PCM_16BIT);
        double[] loop = new double[2];
        try {
            track = new AudioTrack(
                    new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    new AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setChannelMask(channelMask)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    Math.max(minBuf, BLOCK_FRAMES * channels * 2 * 3),
                    AudioTrack.MODE_STREAM,
                    AudioManager.AUDIO_SESSION_ID_GENERATE);
            if (track.getState() != AudioTrack.STATE_INITIALIZED) {
                reportError("AudioTrack");
                return;
            }
            while (!disposed) {
                synchronized (lock) {
                    while (!playing && !disposed) {
                        try { lock.wait(250); }
                        catch (InterruptedException ignored) { }
                    }
                }
                if (disposed) break;
                if (resetRequested) {
                    resetRequested = false;
                    dsp.reset(params);
                }
                if (flushRequested) {
                    flushRequested = false;
                    try { track.pause(); track.flush(); }
                    catch (Exception ignored) { }
                }
                try {
                    if (track.getPlayState()
                            != AudioTrack.PLAYSTATE_PLAYING)
                        track.play();
                } catch (Exception ignored) { }
                double readRate = LiveDsp.rateFor(params);
                double totalF = durationSec() * rate;
                loopBounds(loop);
                double endF = loop[1];
                boolean hasLoop = !params.bypass
                        && params.loopStartSec >= 0;
                // Trim/split fades relative to the loop region.
                double fadeInF = params.fadeInSec * rate;
                double fadeOutF = params.fadeOutSec * rate;
                int filled = 0;
                while (filled < BLOCK_FRAMES && playing && !disposed) {
                    if (posFrames >= endF || posFrames >= totalF) {
                        if (hasLoop) {
                            posFrames = loop[0];
                            dsp.reset(params);
                        } else {
                            ended = true;
                            playing = false;
                            break;
                        }
                    }
                    double fadeGain = 1.0;
                    if (!params.bypass && hasLoop) {
                        if (fadeInF > 0 && posFrames - loop[0] < fadeInF)
                            fadeGain *= Math.max(0,
                                    (posFrames - loop[0]) / fadeInF);
                        if (fadeOutF > 0 && endF - posFrames < fadeOutF)
                            fadeGain *= Math.max(0,
                                    (endF - posFrames) / fadeOutF);
                    }
                    renderFrame(posFrames, params, frameScratch);
                    for (int c = 0; c < channels; c++) {
                        mixBuf[filled * channels + c] =
                                frameScratch[c] * fadeGain;
                    }
                    filled++;
                    posFrames += readRate;
                }
                if (filled == 0) continue;
                // Double-precision sum through the DSP (soft limit
                // inside); only the final output becomes 16-bit.
                dsp.processDouble(mixBuf, filled, params);
                for (int i = 0; i < filled * channels; i++) {
                    buf[i] = (short) LiveDsp.clamp(
                            Math.round(mixBuf[i]), -32768, 32767);
                }
                int written = track.write(buf, 0, filled * channels);
                if (written < 0) {
                    reportError("AudioTrack " + written);
                    playing = false;
                }
            }
        } catch (Exception e) {
            if (!disposed) reportError(String.valueOf(e.getMessage()));
        } finally {
            playing = false;
            if (track != null) {
                try { track.pause(); track.flush(); }
                catch (Exception ignored) { }
                try { track.release(); } catch (Exception ignored) { }
                track = null;
            }
            abandonFocus();
        }
    }
}
