package com.lyly.audioeditor;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

/**
 * Streaming live-preview player (v1.15): decoded PCM tracks
 * (capped, resampled to one rate) are mixed / sequenced in real
 * time, read at a variable rate (pitch presets), processed by
 * LiveDsp and written to an AudioTrack. Params changes (preset,
 * sliders, track volumes/mute/delay, trim loop, crossfade) apply
 * to the next block (~90 ms) without restarting or moving the
 * play position.
 */
final class LivePreview {
    /** Preview decodes at most this many minutes per track. */
    static final double MAX_MINUTES = 8.0;

    private final AudioEngine.Pcm[] tracks;
    private final int[] slotOfTrack;
    private final int[] trackFrames;
    private final int rate, channels;
    private final LiveDsp.Params params;
    private final LiveDsp.Engine dsp;
    private volatile boolean running, paused;
    private volatile double posFrames;
    private Thread thread;
    private AudioTrack track;
    volatile boolean ended;

    LivePreview(AudioEngine.Pcm[] in, int[] slotOfTrack,
                LiveDsp.Params params) {
        this.slotOfTrack = slotOfTrack;
        this.params = params;
        rate = in[0].sampleRate;
        channels = Math.max(1, Math.min(2, in[0].channels));
        tracks = new AudioEngine.Pcm[in.length];
        trackFrames = new int[in.length];
        int maxFrames = (int) (MAX_MINUTES * 60 * rate);
        for (int t = 0; t < in.length; t++) {
            AudioEngine.Pcm p = in[t];
            if (p.sampleRate != rate || p.channels != channels)
                p = AudioEngine.resample(p, rate, channels);
            int total = p.data.length / channels;
            int use = Math.min(total, maxFrames);
            if (use < total) {
                short[] d = new short[use * channels];
                System.arraycopy(p.data, 0, d, 0, d.length);
                p = new AudioEngine.Pcm(rate, channels, d);
            }
            tracks[t] = p;
            trackFrames[t] = use;
        }
        dsp = new LiveDsp.Engine(rate, channels);
    }

    /** Track start offsets (frames) for current params. */
    private double[] offsets() {
        double[] off = new double[tracks.length];
        if (params.sequence) {
            double acc = 0;
            for (int t = 0; t < tracks.length; t++) {
                off[t] = acc;
                acc += trackFrames[t]
                        - params.seqCrossfadeSec * rate;
                if (acc < off[t] + rate * 0.1) acc = off[t] + rate * 0.1;
            }
        } else {
            for (int t = 0; t < tracks.length; t++) {
                int sl = slotOfTrack[t];
                double d = sl < params.trackDelaySec.length
                        ? params.trackDelaySec[sl] : 0;
                off[t] = Math.max(0, d) * rate;
            }
        }
        return off;
    }

    double durationSec() {
        double[] off = offsets();
        double end = 0;
        for (int t = 0; t < tracks.length; t++)
            end = Math.max(end, off[t] + trackFrames[t]);
        return end / rate;
    }

    double positionSec() { return posFrames / rate; }
    boolean isPlaying() { return running && !paused; }
    boolean isActive() { return running; }

    void seekSec(double sec) {
        posFrames = LiveDsp.clamp(sec, 0, durationSec()) * rate;
        ended = false;
    }

    synchronized void play() {
        if (running) { paused = false; ended = false; return; }
        if (ended || posFrames >= durationSec() * rate - 1)
            posFrames = loopStart();
        running = true; paused = false; ended = false;
        thread = new Thread(new Runnable() {
            @Override public void run() { loop(); }
        }, "live-preview");
        thread.start();
    }

    void pause() { paused = true; }

    synchronized void stop() {
        running = false; paused = false;
        if (track != null) {
            try { track.pause(); track.flush(); } catch (Exception ignored) { }
        }
        if (thread != null) {
            try { thread.join(400); } catch (Exception ignored) { }
            thread = null;
        }
        if (track != null) {
            try { track.release(); } catch (Exception ignored) { }
            track = null;
        }
    }

    private double loopStart() {
        if (params.loopStartSec >= 0)
            return LiveDsp.clampLoop(params.loopStartSec,
                    params.loopEndSec, durationSec())[0] * rate;
        return 0;
    }

    private void loop() {
        int blockFrames = 4096;
        int minBuf = AudioTrack.getMinBufferSize(rate,
                channels == 2 ? AudioFormat.CHANNEL_OUT_STEREO
                        : AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT);
        try {
            track = new AudioTrack(
                    new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build(),
                    new AudioFormat.Builder()
                            .setSampleRate(rate)
                            .setChannelMask(channels == 2
                                    ? AudioFormat.CHANNEL_OUT_STEREO
                                    : AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .build(),
                    Math.max(minBuf, blockFrames * channels * 2 * 2),
                    AudioTrack.MODE_STREAM,
                    AudioManager.AUDIO_SESSION_ID_GENERATE);
            track.play();
            short[] buf = new short[blockFrames * channels];
            while (running) {
                if (paused) {
                    try { track.pause(); } catch (Exception ignored) { }
                    Thread.sleep(60);
                    continue;
                }
                try {
                    if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING)
                        track.play();
                } catch (Exception ignored) { }
                double readRate = LiveDsp.rateFor(params);
                double[] off = offsets();
                double totalF = durationSec() * rate;
                double[] loop = params.loopStartSec >= 0
                        ? LiveDsp.clampLoop(params.loopStartSec,
                                params.loopEndSec, durationSec())
                        : null;
                double endF = loop != null ? loop[1] * rate : totalF;
                // Sequence crossfade gains at track joins.
                double xfF = params.sequence
                        ? Math.max(0, params.seqCrossfadeSec * rate) : 0;
                int filled = 0;
                while (filled < blockFrames) {
                    if (posFrames >= endF || posFrames >= totalF) {
                        if (loop != null) {
                            posFrames = loop[0] * rate;
                        } else {
                            ended = true; paused = true;
                            break;
                        }
                    }
                    for (int c = 0; c < channels; c++) {
                        double sum = 0;
                        for (int t = 0; t < tracks.length; t++) {
                            double src = posFrames - off[t];
                            if (src < 0 || src >= trackFrames[t]) continue;
                            int sl = slotOfTrack[t];
                            double g = sl < params.trackGain.length
                                    ? params.trackGain[sl] : 1.0;
                            if (params.bypass && tracks.length > 1 && t > 0)
                                g = 0; // A/B: original = first track only
                            if (g == 0) continue;
                            if (xfF > 0) {
                                if (src < xfF && t > 0) g *= src / xfF;
                                double remain = trackFrames[t] - src;
                                if (remain < xfF && t < tracks.length - 1)
                                    g *= remain / xfF;
                            }
                            int i0 = (int) src;
                            double frac = src - i0;
                            int i1 = Math.min(trackFrames[t] - 1, i0 + 1);
                            double a = tracks[t].data[i0 * channels + c];
                            double b = tracks[t].data[i1 * channels + c];
                            sum += (a + (b - a) * frac) * g;
                        }
                        buf[filled * channels + c] = (short) LiveDsp.clamp(
                                Math.round(sum), -32768, 32767);
                    }
                    filled++;
                    posFrames += readRate;
                }
                if (filled == 0) continue;
                dsp.process(buf, filled, params);
                track.write(buf, 0, filled * channels);
            }
        } catch (Exception ignored) {
            // Device audio failure: stop quietly.
        } finally {
            running = false;
            if (track != null) {
                try { track.release(); } catch (Exception ignored) { }
                track = null;
            }
        }
    }
}
