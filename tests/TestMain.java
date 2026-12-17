import com.lyly.audioeditor.Account;
import com.lyly.audioeditor.AudioEngine;
import com.lyly.audioeditor.WatchAds;
import com.lyly.audioeditor.Security;
import com.lyly.audioeditor.AdsConfig;
import com.lyly.audioeditor.LiveDsp;
import com.lyly.audioeditor.AudioEngine.Pcm;
import java.util.Arrays;

public class TestMain {
    static int pass = 0, fail = 0;
    static void check(String name, boolean ok) {
        if (ok) { pass++; System.out.println("PASS " + name); }
        else { fail++; System.out.println("FAIL " + name); }
    }
    static Pcm tone(int rate, int ch, double sec, int amp) {
        int frames = (int) Math.round(rate * sec);
        short[] d = new short[frames * ch];
        for (int i = 0; i < frames; i++) {
            short v = (short) Math.round(amp * Math.sin(2 * Math.PI * 440.0 * i / rate));
            for (int c = 0; c < ch; c++) d[i * ch + c] = v;
        }
        return new Pcm(rate, ch, d);
    }
    static int maxAbs(Pcm p) { int m = 0; for (short s : p.data) m = Math.max(m, Math.abs((int) s)); return m; }
    static Pcm constPcm(int rate, int ch, double sec, int value) {
        short[] d = new short[(int) Math.round(rate * sec) * ch];
        Arrays.fill(d, (short) value);
        return new Pcm(rate, ch, d);
    }
    static Pcm toneFreq(int rate, int ch, double sec, int amp, double freq) {
        int frames = (int) Math.round(rate * sec);
        short[] d = new short[frames * ch];
        for (int i = 0; i < frames; i++) {
            short v = (short) Math.round(amp * Math.sin(2 * Math.PI * freq * i / rate));
            for (int c = 0; c < ch; c++) d[i * ch + c] = v;
        }
        return new Pcm(rate, ch, d);
    }
    // RMS over frames [fromFrame, end), all channels.
    static double rmsFrom(Pcm p, int fromFrame) {
        double sum = 0; int n = 0;
        for (int i = fromFrame * p.channels; i < p.data.length; i++) {
            sum += (double) p.data[i] * p.data[i]; n++;
        }
        return n == 0 ? 0 : Math.sqrt(sum / n);
    }
    static int maxAbsFrom(Pcm p, int fromFrame) {
        int m = 0;
        for (int i = fromFrame * p.channels; i < p.data.length; i++)
            m = Math.max(m, Math.abs((int) p.data[i]));
        return m;
    }

    public static void main(String[] a) {
        // --- original-style 15 ---
        Pcm s = tone(44100, 2, 2.0, 10000);
        check("duration 2s", Math.abs(s.durationSec() - 2.0) < 0.001);
        check("trim 0.5-1.5 = 1s", Math.abs(AudioEngine.trim(s, 0.5, 1.5).durationSec() - 1.0) < 0.001);
        check("trim clamp beyond end", Math.abs(AudioEngine.trim(s, 1.0, 99).durationSec() - 1.0) < 0.001);
        check("trim empty when end<=start", AudioEngine.trim(s, 1.5, 1.0).data.length == 0);
        check("concat durations add", Math.abs(AudioEngine.concat(s, tone(44100,2,1.0,5000)).durationSec() - 3.0) < 0.01);
        check("concat resamples rate/ch", AudioEngine.concat(s, tone(22050,1,1.0,5000)).sampleRate == 44100
                && Math.abs(AudioEngine.concat(s, tone(22050,1,1.0,5000)).durationSec() - 3.0) < 0.01);
        check("mix longer wins", Math.abs(AudioEngine.mix(s, tone(44100,2,3.0,5000), 1, 1).durationSec() - 3.0) < 0.01);
        check("mix clamps", maxAbs(AudioEngine.mix(tone(44100,1,0.5,30000), tone(44100,1,0.5,30000), 1, 1)) <= 32768);
        check("insert adds duration", Math.abs(AudioEngine.insert(s, tone(44100,2,1.0,5000), 1.0).durationSec() - 3.0) < 0.01);
        check("insert clamp at end", Math.abs(AudioEngine.insert(s, tone(44100,2,1.0,5000), 99).durationSec() - 3.0) < 0.01);
        check("gain 2x clamps", maxAbs(AudioEngine.gain(tone(44100,1,0.5,30000), 2.0)) >= 32767);
        check("gain 0.5 halves", Math.abs(maxAbs(AudioEngine.gain(tone(44100,1,0.5,10000), 0.5)) - 5000) <= 2);
        check("resample 44.1->22.05 halves frames", Math.abs(AudioEngine.resample(s, 22050, 2).durationSec() - 2.0) < 0.01);
        check("resample stereo->mono", AudioEngine.resample(s, 44100, 1).channels == 1);
        check("noiseClean keeps duration", Math.abs(AudioEngine.noiseClean(s).durationSec() - 2.0) < 0.001);

        // --- edge cases ---
        Pcm empty = new Pcm(44100, 2, new short[0]);
        check("empty duration 0", empty.durationSec() == 0);
        check("trim empty", AudioEngine.trim(empty, 0, 1).data.length == 0);
        check("trim negative start clamps", Math.abs(AudioEngine.trim(s, -5, 1).durationSec() - 1.0) < 0.001);
        check("trim NaN start -> 0", Math.abs(AudioEngine.trim(s, Double.NaN, 1).durationSec() - 1.0) < 0.001);
        check("trim +Inf end -> full", Math.abs(AudioEngine.trim(s, 0, Double.POSITIVE_INFINITY).durationSec() - 2.0) < 0.001);
        check("concat empty+full", Math.abs(AudioEngine.concat(empty, s).durationSec() - 2.0) < 0.01);
        check("concat full+empty", Math.abs(AudioEngine.concat(s, empty).durationSec() - 2.0) < 0.01);
        check("mix empty+full", Math.abs(AudioEngine.mix(empty, s, 1, 1).durationSec() - 2.0) < 0.01);
        check("mix vol 0 = silence-ish", maxAbs(AudioEngine.mix(s, s, 0, 0)) == 0);
        check("insert into empty", Math.abs(AudioEngine.insert(empty, s, 0).durationSec() - 2.0) < 0.01);
        check("gain empty", AudioEngine.gain(empty, 3).data.length == 0);
        check("gain negative inverts sign", AudioEngine.gain(new Pcm(8000,1,new short[]{1000,-1000}), -1).data[0] == -1000);
        check("resample empty", AudioEngine.resample(empty, 22050, 1).data.length == 0);
        check("resample mono->stereo duplicates", AudioEngine.resample(new Pcm(8000,1,new short[]{100,200}), 8000, 2).data.length == 4);
        check("noiseClean empty", AudioEngine.noiseClean(empty).data.length == 0);
        check("noiseClean silence stays silent", maxAbs(AudioEngine.noiseClean(new Pcm(44100,2,new short[44100*2]))) == 0);
        check("odd sample count handled", AudioEngine.trim(new Pcm(44100,2,new short[]{1,2,3}), 0, 1).data.length == 2);
        boolean threw = false;
        try { AudioEngine.gain(s, Double.NaN); } catch (IllegalArgumentException e) { threw = true; }
        check("gain NaN rejected", threw);
        threw = false;
        try { AudioEngine.mix(s, s, Double.POSITIVE_INFINITY, 1); } catch (IllegalArgumentException e) { threw = true; }
        check("mix Inf vol rejected", threw);
        threw = false;
        try { AudioEngine.trim(null, 0, 1); } catch (IllegalArgumentException e) { threw = true; }
        check("trim null rejected", threw);
        // immutability
        Pcm orig = tone(44100, 2, 1.0, 8000);
        short[] copy = Arrays.copyOf(orig.data, orig.data.length);
        AudioEngine.gain(orig, 3); AudioEngine.trim(orig, 0, 0.5); AudioEngine.noiseClean(orig);
        check("inputs not mutated", Arrays.equals(copy, orig.data));

        // --- end-to-end synthetic pipeline: trim -> merge -> mix -> gain -> insert -> split halves ---
        Pcm a1 = tone(44100, 2, 4.0, 6000);
        Pcm trimmed = AudioEngine.trim(a1, 1.0, 3.0);              // 2s
        Pcm merged = AudioEngine.concat(trimmed, tone(48000, 1, 1.0, 4000)); // 3s, resampled
        Pcm mixed = AudioEngine.mix(merged, tone(44100, 2, 3.0, 3000), 0.8, 0.5); // 3s
        Pcm boosted = AudioEngine.gain(mixed, 1.5);
        Pcm inserted = AudioEngine.insert(boosted, tone(44100, 2, 0.5, 2000), 1.5); // 3.5s
        check("pipeline duration 3.5s", Math.abs(inserted.durationSec() - 3.5) < 0.01);
        check("pipeline rate/ch stable", inserted.sampleRate == 44100 && inserted.channels == 2);
        check("pipeline samples within range", maxAbs(inserted) <= 32767 && maxAbs(inserted) > 1000);
        Pcm half1 = AudioEngine.trim(inserted, 0, 1.75);
        Pcm half2 = AudioEngine.trim(inserted, 1.75, inserted.durationSec());
        check("split halves sum to total", Math.abs(half1.durationSec() + half2.durationSec() - inserted.durationSec()) < 0.001);
        Pcm rejoined = AudioEngine.concat(half1, half2);
        check("split+merge roundtrip identical", Arrays.equals(rejoined.data, inserted.data));
        // noise gate: loud burst + quiet hiss -> quiet part attenuated
        int rate = 44100; short[] d = new short[rate * 2];
        for (int i = 0; i < rate; i++) d[i] = (short) (12000 * Math.sin(2*Math.PI*440*i/rate));
        for (int i = rate; i < rate * 2; i++) d[i] = (short) ((i % 2 == 0) ? 300 : -300);
        Pcm cleaned = AudioEngine.noiseClean(new Pcm(rate, 1, d));
        int tailMax = 0; for (int i = rate + rate/2; i < rate*2; i++) tailMax = Math.max(tailMax, Math.abs((int) cleaned.data[i]));
        check("noise gate attenuates quiet tail (" + tailMax + ")", tailMax < 300);

        // --- v1.2: fade / peak / normalize ---
        Pcm flat = constPcm(8000, 1, 1.0, 10000);
        Pcm faded = AudioEngine.fade(flat, 0.25, 0.25);
        check("fade endpoints ~0", Math.abs(faded.data[0]) <= 1
                && Math.abs(faded.data[faded.data.length - 1]) <= 1);
        check("fade middle unchanged", faded.data[4000] == 10000);
        check("fade ramp midpoint ~half", Math.abs(faded.data[1000] - 5000) <= 10
                && Math.abs(faded.data[7000] - 5000) <= 10);
        check("fade keeps duration", Math.abs(faded.durationSec() - 1.0) < 0.001);
        check("fade negative/NaN = unchanged",
                Arrays.equals(AudioEngine.fade(flat, -1, Double.NaN).data, flat.data));
        Pcm fadeAll = AudioEngine.fade(flat, 99, 99);
        check("fade clamped to duration", fadeAll.data.length == flat.data.length
                && fadeAll.data[0] == 0 && fadeAll.data[fadeAll.data.length - 1] == 0);
        check("fade empty", AudioEngine.fade(empty, 1, 1).data.length == 0);
        check("peak finds max abs", AudioEngine.peak(new Pcm(8000, 1,
                new short[]{100, -32768, 500})) == 32768);
        check("peak silence/empty = 0", AudioEngine.peak(constPcm(8000, 1, 0.1, 0)) == 0
                && AudioEngine.peak(empty) == 0);
        check("normalize to 0.5 peak",
                Math.abs(AudioEngine.peak(AudioEngine.normalize(tone(44100, 1, 0.5, 10000), 0.5)) - 16384) <= 2);
        check("normalize boosts quiet to 1.0",
                Math.abs(AudioEngine.peak(AudioEngine.normalize(constPcm(8000, 1, 0.1, 1000), 1.0)) - 32767) <= 1);
        check("normalize target clamped high",
                Math.abs(AudioEngine.peak(AudioEngine.normalize(constPcm(8000, 1, 0.1, 1000), 5.0)) - 32767) <= 1);
        check("normalize target clamped low 0.1",
                Math.abs(AudioEngine.peak(AudioEngine.normalize(constPcm(8000, 1, 0.1, 10000), 0.0)) - 3277) <= 2);
        Pcm silence = constPcm(8000, 2, 0.5, 0);
        Pcm normSilence = AudioEngine.normalize(silence, 0.9);
        check("normalize silence unchanged copy", Arrays.equals(normSilence.data, silence.data)
                && normSilence.data != silence.data);

        // --- v1.2: crossfadeConcat / concatMany ---
        Pcm one = tone(44100, 2, 1.0, 6000);
        check("crossfade duration a+b-xfade",
                Math.abs(AudioEngine.crossfadeConcat(one, one, 0.25).durationSec() - 1.75) < 0.001);
        check("crossfade 0 = concat", Arrays.equals(
                AudioEngine.crossfadeConcat(one, one, 0).data,
                AudioEngine.concat(one, one).data));
        check("crossfade negative/NaN = concat", Arrays.equals(
                AudioEngine.crossfadeConcat(one, one, Double.NaN).data,
                AudioEngine.concat(one, one).data));
        check("crossfade clamped to min duration",
                Math.abs(AudioEngine.crossfadeConcat(one, one, 99).durationSec() - 1.0) < 0.001);
        Pcm xfFlat = AudioEngine.crossfadeConcat(constPcm(8000, 1, 1.0, 10000),
                constPcm(8000, 1, 1.0, 10000), 0.5);
        check("crossfade equal levels stay level", xfFlat.data[6000] == 10000
                && maxAbs(xfFlat) == 10000 && Math.abs(xfFlat.durationSec() - 1.5) < 0.001);
        check("crossfade resamples b",
                Math.abs(AudioEngine.crossfadeConcat(one, tone(22050, 1, 1.0, 5000), 0.5)
                        .durationSec() - 1.5) < 0.01);
        check("concatMany 3 parts duration",
                Math.abs(AudioEngine.concatMany(new Pcm[]{one, one, one}, 0.25)
                        .durationSec() - 2.5) < 0.001);
        check("concatMany 0 xfade = plain join",
                Math.abs(AudioEngine.concatMany(new Pcm[]{one, one, one}, 0)
                        .durationSec() - 3.0) < 0.001);
        Pcm single = AudioEngine.concatMany(new Pcm[]{one}, 0.5);
        check("concatMany single = copy", Arrays.equals(single.data, one.data)
                && single.data != one.data);
        threw = false;
        try { AudioEngine.concatMany(new Pcm[0], 0.1); } catch (IllegalArgumentException e) { threw = true; }
        check("concatMany empty rejected", threw);

        // --- v1.2: mixDelayed / mixMany ---
        Pcm delayed = AudioEngine.mixDelayed(constPcm(8000, 1, 1.0, 10000),
                constPcm(8000, 1, 1.0, 5000), 1, 1, 0.5);
        check("mixDelayed length covers both", Math.abs(delayed.durationSec() - 1.5) < 0.001);
        check("mixDelayed b absent before delay", delayed.data[2000] == 10000);
        check("mixDelayed overlap sums", delayed.data[6000] == 15000);
        check("mixDelayed tail is b only", delayed.data[10000] == 5000);
        Pcm delayedSilence = AudioEngine.mixDelayed(constPcm(8000, 1, 1.0, 0),
                constPcm(8000, 1, 1.0, 7000), 1, 1, 0.5);
        check("mixDelayed offset silence", delayedSilence.data[0] == 0
                && delayedSilence.data[3999] == 0 && delayedSilence.data[4000] == 7000);
        Pcm negDelay = AudioEngine.mixDelayed(constPcm(8000, 1, 1.0, 10000),
                constPcm(8000, 1, 1.0, 5000), 1, 1, -2);
        check("mixDelayed negative delay clamped 0",
                Math.abs(negDelay.durationSec() - 1.0) < 0.001 && negDelay.data[0] == 15000);
        check("mixDelayed vols + clamp", maxAbs(AudioEngine.mixDelayed(
                constPcm(8000, 1, 0.5, 30000), constPcm(8000, 1, 0.5, 30000), 1, 1, 0)) == 32767);
        Pcm many = AudioEngine.mixMany(new Pcm[]{constPcm(8000, 1, 1.0, 1000),
                constPcm(8000, 1, 1.0, 2000), constPcm(8000, 1, 1.0, 3000)},
                new double[]{1.0, 0.5, 0.0});
        check("mixMany vols/mute sum", many.data[0] == 2000 && many.data[many.data.length - 1] == 2000);
        check("mixMany all muted = silence", maxAbs(AudioEngine.mixMany(
                new Pcm[]{one, one}, new double[]{0, 0})) == 0);
        Pcm manyLong = AudioEngine.mixMany(new Pcm[]{constPcm(8000, 1, 1.0, 1000),
                constPcm(8000, 1, 2.0, 2000)}, new double[]{1, 1});
        check("mixMany length = longest", Math.abs(manyLong.durationSec() - 2.0) < 0.001
                && manyLong.data[4000] == 3000 && manyLong.data[12000] == 2000);
        Pcm manyResampled = AudioEngine.mixMany(new Pcm[]{tone(44100, 2, 1.0, 5000),
                tone(22050, 1, 1.0, 5000)}, new double[]{1, 1});
        check("mixMany resamples to first track", manyResampled.sampleRate == 44100
                && manyResampled.channels == 2
                && Math.abs(manyResampled.durationSec() - 1.0) < 0.01);
        threw = false;
        try { AudioEngine.mixMany(new Pcm[]{one, one}, new double[]{1}); }
        catch (IllegalArgumentException e) { threw = true; }
        check("mixMany vols mismatch rejected", threw);
        threw = false;
        try { AudioEngine.mixMany(new Pcm[0], new double[0]); }
        catch (IllegalArgumentException e) { threw = true; }
        check("mixMany empty rejected", threw);

        // --- v1.2: splitEqual ---
        Pcm[] quarters = AudioEngine.splitEqual(s, 4);
        int quarterFrames = 0;
        for (Pcm q : quarters) quarterFrames += q.data.length / q.channels;
        check("splitEqual 4 parts count + sum frames", quarters.length == 4
                && quarterFrames == s.data.length / s.channels);
        check("splitEqual parts near-equal duration",
                Math.abs(quarters[0].durationSec() - 0.5) < 0.001
                && Math.abs(quarters[3].durationSec() - 0.5) < 0.001);
        short[] oddData = new short[10001];
        for (int i = 0; i < oddData.length; i++) oddData[i] = (short) i;
        Pcm oddPcm = new Pcm(8000, 1, oddData);
        Pcm[] thirds = AudioEngine.splitEqual(oddPcm, 3);
        int thirdFrames = 0, minPart = Integer.MAX_VALUE, maxPart = 0;
        for (Pcm t : thirds) {
            thirdFrames += t.data.length;
            minPart = Math.min(minPart, t.data.length);
            maxPart = Math.max(maxPart, t.data.length);
        }
        check("splitEqual no sample loss, sizes differ <=1",
                thirdFrames == 10001 && maxPart - minPart <= 1);
        check("splitEqual rejoin identical", Arrays.equals(
                AudioEngine.concatMany(thirds, 0).data, oddData));
        threw = false;
        try { AudioEngine.splitEqual(s, 1); } catch (IllegalArgumentException e) { threw = true; }
        check("splitEqual parts=1 rejected", threw);
        threw = false;
        try { AudioEngine.splitEqual(s, 9); } catch (IllegalArgumentException e) { threw = true; }
        check("splitEqual parts=9 rejected", threw);

        // --- v1.2: noiseClean strength ---
        check("noiseClean strength keeps duration",
                Math.abs(AudioEngine.noiseClean(s, 0.0).durationSec() - 2.0) < 0.001
                && Math.abs(AudioEngine.noiseClean(s, 1.0).durationSec() - 2.0) < 0.001);
        check("noiseClean strength silence stays silent",
                maxAbs(AudioEngine.noiseClean(new Pcm(44100, 2, new short[44100 * 2]), 1.0)) == 0);
        check("noiseClean 0.5 = default", Arrays.equals(
                AudioEngine.noiseClean(new Pcm(rate, 1, d), 0.5).data, cleaned.data));
        Pcm weakClean = AudioEngine.noiseClean(new Pcm(rate, 1, d), 0.0);
        Pcm strongClean = AudioEngine.noiseClean(new Pcm(rate, 1, d), 1.0);
        int weakTail = 0, strongTail = 0;
        for (int i = rate + rate / 2; i < rate * 2; i++) {
            weakTail = Math.max(weakTail, Math.abs((int) weakClean.data[i]));
            strongTail = Math.max(strongTail, Math.abs((int) strongClean.data[i]));
        }
        check("noiseClean stronger attenuates more (" + weakTail + ">" + strongTail + ")",
                strongTail < weakTail && strongTail < 300);
        check("noiseClean strength clamped", Arrays.equals(
                AudioEngine.noiseClean(new Pcm(rate, 1, d), 5.0).data, strongClean.data)
                && Arrays.equals(AudioEngine.noiseClean(new Pcm(rate, 1, d), -1.0).data,
                        weakClean.data));

        // --- v1.2: waveformPeaks ---
        double[] peaks = AudioEngine.waveformPeaks(s, 10);
        boolean peaksInRange = peaks.length == 10;
        for (double p : peaks) peaksInRange &= (p >= 0.0 && p <= 1.0);
        check("waveformPeaks length/range", peaksInRange);
        double[] flatPeaks = AudioEngine.waveformPeaks(constPcm(8000, 1, 1.0, 16384), 8);
        check("waveformPeaks constant ~0.5", Math.abs(flatPeaks[0] - 0.5) < 0.001
                && Math.abs(flatPeaks[7] - 0.5) < 0.001);
        double[] silentPeaks = AudioEngine.waveformPeaks(constPcm(8000, 1, 1.0, 0), 4);
        check("waveformPeaks silence = 0", silentPeaks[0] == 0 && silentPeaks[3] == 0);
        short[] halfLoud = new short[8000];
        Arrays.fill(halfLoud, 4000, 8000, (short) 32767);
        double[] halfPeaks = AudioEngine.waveformPeaks(new Pcm(8000, 1, halfLoud), 4);
        check("waveformPeaks locates loud half", halfPeaks[0] == 0 && halfPeaks[1] == 0
                && halfPeaks[2] > 0.99 && halfPeaks[3] > 0.99);
        check("waveformPeaks buckets clamped 1..512",
                AudioEngine.waveformPeaks(s, 0).length == 1
                && AudioEngine.waveformPeaks(s, 9999).length == 512);
        check("waveformPeaks empty = zeros",
                AudioEngine.waveformPeaks(empty, 5).length == 5
                && AudioEngine.waveformPeaks(empty, 5)[4] == 0);

        // --- v1.2: immutability of new ops ---
        Pcm orig2 = tone(44100, 2, 1.0, 8000);
        short[] copy2 = Arrays.copyOf(orig2.data, orig2.data.length);
        AudioEngine.fade(orig2, 0.2, 0.2);
        AudioEngine.normalize(orig2, 0.9);
        AudioEngine.crossfadeConcat(orig2, orig2, 0.2);
        AudioEngine.mixDelayed(orig2, orig2, 1, 1, 0.2);
        AudioEngine.mixMany(new Pcm[]{orig2, orig2}, new double[]{1, 1});
        AudioEngine.splitEqual(orig2, 3);
        AudioEngine.waveformPeaks(orig2, 16);
        check("v1.2 inputs not mutated", Arrays.equals(copy2, orig2.data));

        // --- effects: equalizer ---
        Pcm eqIn = tone(44100, 2, 1.0, 8000);
        Pcm eqFlat = AudioEngine.equalizer(eqIn, new double[]{0, 0, 0, 0, 0});
        check("EQ zero gains identity", Arrays.equals(eqFlat.data, eqIn.data)
                && eqFlat.data != eqIn.data);
        check("EQ NaN gain = 0 identity", Arrays.equals(
                AudioEngine.equalizer(eqIn,
                        new double[]{Double.NaN, 0, 0, 0, 0}).data, eqIn.data));
        Pcm bassTone = toneFreq(44100, 1, 1.0, 8000, 60);
        double bassFlat = rmsFrom(bassTone, 22050);
        double bassBoost = rmsFrom(AudioEngine.equalizer(bassTone,
                new double[]{12, 0, 0, 0, 0}), 22050);
        check("EQ bass boost raises 60Hz RMS (" + (int) bassFlat + "->"
                + (int) bassBoost + ")", bassBoost > bassFlat * 1.4);
        Pcm trebleTone = toneFreq(44100, 1, 1.0, 8000, 12000);
        double trebleFlat = rmsFrom(trebleTone, 22050);
        double trebleCut = rmsFrom(AudioEngine.equalizer(trebleTone,
                new double[]{0, 0, 0, 0, -12}), 22050);
        check("EQ treble cut lowers 12kHz RMS (" + (int) trebleFlat + "->"
                + (int) trebleCut + ")", trebleCut < trebleFlat * 0.7);
        check("EQ keeps duration/rate/ch",
                Math.abs(AudioEngine.equalizer(eqIn,
                        new double[]{6, 3, 0, -3, 6}).durationSec() - 1.0) < 0.001);
        threw = false;
        try { AudioEngine.equalizer(eqIn, null); }
        catch (IllegalArgumentException e) { threw = true; }
        check("EQ null gains rejected", threw);
        threw = false;
        try { AudioEngine.equalizer(eqIn, new double[]{1, 2, 3}); }
        catch (IllegalArgumentException e) { threw = true; }
        check("EQ wrong-length gains rejected", threw);
        check("EQ empty", AudioEngine.equalizer(empty,
                new double[]{12, 12, 12, 12, 12}).data.length == 0);

        // --- effects: pitchShift ---
        Pcm pitchIn = tone(44100, 2, 1.0, 8000);
        check("pitch 2x halves duration",
                Math.abs(AudioEngine.pitchShift(pitchIn, 2.0).durationSec() - 0.5) < 0.001);
        check("pitch 0.5x doubles duration",
                Math.abs(AudioEngine.pitchShift(pitchIn, 0.5).durationSec() - 2.0) < 0.001);
        Pcm pitchSame = AudioEngine.pitchShift(pitchIn, 1.0);
        check("pitch 1.0 identity", Arrays.equals(pitchSame.data, pitchIn.data)
                && pitchSame.data != pitchIn.data);
        check("pitch factor clamped high",
                Math.abs(AudioEngine.pitchShift(pitchIn, 100.0).durationSec() - 0.25) < 0.001);
        threw = false;
        try { AudioEngine.pitchShift(pitchIn, Double.NaN); }
        catch (IllegalArgumentException e) { threw = true; }
        check("pitch NaN rejected", threw);
        threw = false;
        try { AudioEngine.pitchShift(pitchIn, Double.POSITIVE_INFINITY); }
        catch (IllegalArgumentException e) { threw = true; }
        check("pitch Inf rejected", threw);
        check("pitch empty", AudioEngine.pitchShift(empty, 2.0).data.length == 0);

        // --- effects: echo ---
        Pcm echoIn = tone(44100, 1, 0.5, 10000);
        Pcm echoed = AudioEngine.echo(echoIn, 0.2, 0.5, 0.5);
        check("echo extends duration (" + echoIn.durationSec() + "->"
                + echoed.durationSec() + ")", echoed.durationSec() > 1.0);
        Pcm echoDry = AudioEngine.echo(echoIn, 0.2, 0.5, 0.0);
        check("echo mix0 identity same length",
                Arrays.equals(echoDry.data, echoIn.data)
                && echoDry.data.length == echoIn.data.length);
        check("echo tail nonzero", maxAbsFrom(echoed, echoIn.data.length) > 100);
        threw = false;
        try { AudioEngine.echo(echoIn, Double.NaN, 0.5, 0.5); }
        catch (IllegalArgumentException e) { threw = true; }
        check("echo NaN delay rejected", threw);
        check("echo empty", AudioEngine.echo(empty, 0.2, 0.5, 0.5).data.length == 0);

        // --- effects: ringModulate ---
        Pcm ringIn = tone(44100, 1, 0.5, 10000);
        check("ringMod mix0 identity", Arrays.equals(
                AudioEngine.ringModulate(ringIn, 50, 0.0).data, ringIn.data));
        Pcm ringed = AudioEngine.ringModulate(ringIn, 50, 1.0);
        check("ringMod mix1 changes signal, same length",
                !Arrays.equals(ringed.data, ringIn.data)
                && ringed.data.length == ringIn.data.length
                && maxAbs(ringed) > 1000);
        threw = false;
        try { AudioEngine.ringModulate(ringIn, Double.NaN, 0.5); }
        catch (IllegalArgumentException e) { threw = true; }
        check("ringMod NaN freq rejected", threw);

        // --- effects: reverb ---
        Pcm revIn = tone(44100, 2, 0.5, 10000);
        Pcm revDry = AudioEngine.reverb(revIn, 0.0);
        check("reverb amount0 identity", Arrays.equals(revDry.data, revIn.data)
                && revDry.data != revIn.data);
        Pcm reverbed = AudioEngine.reverb(revIn, 0.6);
        check("reverb extends duration (" + revIn.durationSec() + "->"
                + reverbed.durationSec() + ")",
                Math.abs(reverbed.durationSec() - 1.7) < 0.01);
        check("reverb tail nonzero",
                maxAbsFrom(reverbed, revIn.data.length / revIn.channels) > 10);
        threw = false;
        try { AudioEngine.reverb(revIn, Double.NaN); }
        catch (IllegalArgumentException e) { threw = true; }
        check("reverb NaN amount rejected", threw);
        check("reverb empty", AudioEngine.reverb(empty, 0.5).data.length == 0);

        // --- effects: immutability ---
        Pcm fxOrig = tone(44100, 2, 0.5, 8000);
        short[] fxCopy = Arrays.copyOf(fxOrig.data, fxOrig.data.length);
        double[] fxGains = {12, 6, 0, -6, 12};
        AudioEngine.equalizer(fxOrig, fxGains);
        AudioEngine.pitchShift(fxOrig, 1.5);
        AudioEngine.echo(fxOrig, 0.15, 0.6, 0.7);
        AudioEngine.ringModulate(fxOrig, 80, 0.8);
        AudioEngine.reverb(fxOrig, 0.7);
        check("effects inputs not mutated", Arrays.equals(fxCopy, fxOrig.data)
                && fxGains[0] == 12 && fxGains[4] == 12);

        // --- WAV export ---
        try {
            byte[] hdr = AudioEngine.wavHeader(44100, 2, 176400);
            check("wavHeader magic RIFF/WAVE/fmt/data",
                    hdr.length == 44
                    && hdr[0] == 'R' && hdr[1] == 'I' && hdr[2] == 'F' && hdr[3] == 'F'
                    && hdr[8] == 'W' && hdr[9] == 'A' && hdr[10] == 'V' && hdr[11] == 'E'
                    && hdr[12] == 'f' && hdr[13] == 'm' && hdr[14] == 't' && hdr[15] == ' '
                    && hdr[36] == 'd' && hdr[37] == 'a' && hdr[38] == 't' && hdr[39] == 'a');
            java.nio.ByteBuffer hb = java.nio.ByteBuffer.wrap(hdr)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            check("wavHeader fields rate/ch/bits/byteRate",
                    hb.getInt(4) == 36 + 176400 && hb.getInt(16) == 16
                    && hb.getShort(20) == 1 && hb.getShort(22) == 2
                    && hb.getInt(24) == 44100 && hb.getInt(28) == 44100 * 2 * 2
                    && hb.getShort(32) == 4 && hb.getShort(34) == 16
                    && hb.getInt(40) == 176400);

            Pcm wavPcm = new Pcm(22050, 1,
                    new short[]{0, 1000, -1000, 32767, -32768, 12345});
            java.io.File wavFile = java.io.File.createTempFile("aetest", ".wav");
            AudioEngine.writeWav(wavPcm, wavFile);
            byte[] wavBytes = java.nio.file.Files.readAllBytes(wavFile.toPath());
            check("writeWav file size = 44+dataBytes",
                    wavBytes.length == 44 + wavPcm.data.length * 2);
            boolean roundTrip = wavBytes.length == 44 + wavPcm.data.length * 2;
            for (int i = 0; roundTrip && i < wavPcm.data.length; i++) {
                int lo = wavBytes[44 + i * 2] & 0xFF;
                int hi = wavBytes[44 + i * 2 + 1];
                roundTrip = (short) ((hi << 8) | lo) == wavPcm.data[i];
            }
            check("writeWav samples round-trip little-endian", roundTrip);
            check("writeWav input not mutated",
                    wavPcm.data[3] == 32767 && wavPcm.data[4] == -32768);
            wavFile.delete();

            java.io.File emptyWav = java.io.File.createTempFile("aetest-empty", ".wav");
            AudioEngine.writeWav(new Pcm(44100, 2, new short[0]), emptyWav);
            byte[] emptyBytes = java.nio.file.Files.readAllBytes(emptyWav.toPath());
            check("writeWav empty = valid 44-byte file",
                    emptyBytes.length == 44 && emptyBytes[0] == 'R'
                    && java.nio.ByteBuffer.wrap(emptyBytes)
                            .order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(40) == 0);
            emptyWav.delete();
        } catch (java.io.IOException e) {
            check("WAV tests threw IOException: " + e.getMessage(), false);
        }


        // --- v1.5 Account (local email/password) ---
        check("email valid simple", Account.isValidEmail("lyly@example.com"));
        check("email valid plus/subdomain", Account.isValidEmail("a.b+tag@mail.example.co.uk"));
        check("email valid trimmed", Account.isValidEmail("  lyly@example.com  "));
        check("email invalid no at", !Account.isValidEmail("lyly.example.com"));
        check("email invalid no tld", !Account.isValidEmail("lyly@example"));
        check("email invalid spaces inside", !Account.isValidEmail("ly ly@example.com"));
        check("email invalid empty/null", !Account.isValidEmail("") && !Account.isValidEmail(null));
        check("email invalid double at", !Account.isValidEmail("a@@example.com"));
        check("password min 6 ok", Account.isValidPassword("123456"));
        check("password 5 too short", !Account.isValidPassword("12345"));
        check("password null invalid", !Account.isValidPassword(null));
        String salt1 = Account.newSalt();
        String salt2 = Account.newSalt();
        check("salt 32 hex chars", salt1.length() == 32 && salt1.matches("[0-9a-f]{32}"));
        check("salts differ", !salt1.equals(salt2));
        String hash1 = Account.hashPassword("secret123", salt1);
        check("hash 64 hex chars", hash1.length() == 64 && hash1.matches("[0-9a-f]{64}"));
        check("hash is not plaintext", !hash1.contains("secret123"));
        check("hash deterministic same salt", hash1.equals(Account.hashPassword("secret123", salt1)));
        check("hash differs other salt", !hash1.equals(Account.hashPassword("secret123", salt2)));
        check("hash differs other password", !hash1.equals(Account.hashPassword("secret124", salt1)));
        check("verify correct password", Account.verify("secret123", salt1, hash1));
        check("verify wrong password rejected", !Account.verify("wrongpass", salt1, hash1));
        check("verify wrong salt rejected", !Account.verify("secret123", salt2, hash1));
        check("verify nulls rejected", !Account.verify(null, salt1, hash1)
                && !Account.verify("secret123", null, hash1)
                && !Account.verify("secret123", salt1, null));
        String tampered = (hash1.charAt(0) == '0' ? "1" : "0") + hash1.substring(1);
        check("verify tampered hash rejected", !Account.verify("secret123", salt1, tampered));

        // v1.7 account gate / migration logic
        check("gate no account -> create", Account.gateState(false, false) == Account.GATE_CREATE);
        check("gate no account logged flag -> create", Account.gateState(false, true) == Account.GATE_CREATE);
        check("gate account logged out -> login", Account.gateState(true, false) == Account.GATE_LOGIN);
        check("gate account logged in -> enter", Account.gateState(true, true) == Account.GATE_ENTER);


        // v1.8 mastering
        AudioEngine.Pcm quiet = tone(44100, 2, 1.0, 1000);
        AudioEngine.Pcm mastered = AudioEngine.mastering(quiet, 3, 2, 1.1, -14, -1);
        check("mastering keeps duration/ch", mastered.durationSec() == quiet.durationSec() && mastered.channels == 2);
        check("mastering raises loudness", AudioEngine.rmsDbfs(mastered) > AudioEngine.rmsDbfs(quiet) + 3);
        check("mastering ceiling respected", AudioEngine.peakDbfs(mastered) <= -0.9);
        AudioEngine.Pcm loudIn = tone(44100, 2, 1.0, 32000);
        AudioEngine.Pcm limited = AudioEngine.mastering(loudIn, 6, 6, 1.5, -8, -3);
        check("limiter ceiling -3 respected", AudioEngine.peakDbfs(limited) <= -2.9);
        check("mastering input unchanged", maxAbs(quiet) == 1000);
        check("mastering empty ok", AudioEngine.mastering(empty, 0, 0, 1, -14, -1).data.length == 0);
        check("rms silence -120", AudioEngine.rmsDbfs(new AudioEngine.Pcm(44100,1,new short[100])) == -120.0);
        check("peak full scale ~0dB", Math.abs(AudioEngine.peakDbfs(tone(44100,1,0.1,32767))) < 0.1);
        AudioEngine.Pcm monoM = AudioEngine.mastering(tone(44100,1,0.5,5000), 0, 0, 2.0, -14, -1);
        check("mastering mono width ignored", monoM.channels == 1 && AudioEngine.peakDbfs(monoM) <= -0.9);
        check("mastering NaN params safe", AudioEngine.mastering(quiet, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN).data.length == quiet.data.length);

        // v1.9 AI mastering analysis decisions
        AudioEngine.AiMaster aiQuiet = AudioEngine.aiAnalyze(tone(44100,2,1.0,800));
        check("ai quiet -> Loud preset", aiQuiet.preset == 0 && aiQuiet.targetDb >= -12);
        AudioEngine.AiMaster aiBass = AudioEngine.aiAnalyze(toneFreq(44100,2,1.0,12000,60));
        check("ai bass-heavy detected", aiBass.bassPct > 50);
        check("ai bass-heavy cuts bass", aiBass.bassDb < 0);
        AudioEngine.AiMaster aiTreble = AudioEngine.aiAnalyze(toneFreq(44100,2,1.0,12000,10000));
        check("ai treble-heavy detected", aiTreble.treblePct > 30);
        check("ai harsh cuts treble", aiTreble.trebleDb < 0);
        AudioEngine.AiMaster aiMono = AudioEngine.aiAnalyze(tone(44100,1,1.0,12000));
        check("ai mono width 1", aiMono.width == 1.0 && aiMono.stereoWidth == 0);
        AudioEngine.AiMaster aiEmpty = AudioEngine.aiAnalyze(empty);
        check("ai empty safe", aiEmpty.targetDb >= -24 && aiEmpty.targetDb <= -6);
        check("ai bands sum 100", Math.abs(aiBass.bassPct+aiBass.midPct+aiBass.treblePct-100) < 0.01);
        AudioEngine.Pcm aiOut = AudioEngine.mastering(quiet, aiQuiet.bassDb, aiQuiet.trebleDb,
                aiQuiet.width, aiQuiet.targetDb, aiQuiet.ceilingDb);
        check("ai settings apply + ceiling", AudioEngine.peakDbfs(aiOut) <= aiQuiet.ceilingDb + 0.1
                && AudioEngine.rmsDbfs(aiOut) > AudioEngine.rmsDbfs(quiet));

        // v1.11 Watch Ads: 3 ads in a row -> PRO 24h
        check("watchads required 3", WatchAds.REQUIRED == 3);
        check("watchads progress 1/3 2/3 3/3", WatchAds.currentAd(0)==1 && WatchAds.currentAd(1)==2 && WatchAds.currentAd(2)==3 && WatchAds.currentAd(3)==3);
        check("watchads afterAd counts", WatchAds.afterAd(0)==1 && WatchAds.afterAd(1)==2 && WatchAds.afterAd(2)==3 && WatchAds.afterAd(3)==3);
        check("watchads remaining", WatchAds.remaining(0)==3 && WatchAds.remaining(1)==2 && WatchAds.remaining(2)==1 && WatchAds.remaining(3)==0);
        check("watchads reward only at 3", !WatchAds.isComplete(0) && !WatchAds.isComplete(1) && !WatchAds.isComplete(2) && WatchAds.isComplete(3));
        check("watchads clamp safe", WatchAds.clampWatched(-2)==0 && WatchAds.clampWatched(99)==3 && WatchAds.afterAd(-1)==1);

        // v1.11 hacker protection: HMAC tamper logic
        String ptag = Security.proTag(1893456000000L, "lyly@example.com");
        check("sec pro tag valid", Security.proValid(1893456000000L, "lyly@example.com", ptag));
        check("sec pro edited expiry rejected", !Security.proValid(1999999999000L, "lyly@example.com", ptag));
        check("sec pro no tag rejected", !Security.proValid(1893456000000L, "lyly@example.com", ""));
        check("sec pro other email rejected", !Security.proValid(1893456000000L, "hacker@example.com", ptag));
        check("sec pro test tag", Security.proTestValid("lyly@example.com", Security.proTestTag("lyly@example.com")) && !Security.proTestValid("lyly@example.com", "deadbeef"));
        String atag = Security.accountTag("Lyly", "lyly@example.com", "salt123", "hashabc");
        check("sec account valid", Security.accountValid("Lyly", "lyly@example.com", "salt123", "hashabc", atag));
        check("sec account tampered hash rejected", !Security.accountValid("Lyly", "lyly@example.com", "salt123", "hacked", atag));
        check("sec account tampered email rejected", !Security.accountValid("Lyly", "hacker@example.com", "salt123", "hashabc", atag));
        check("sec cert match/mismatch", Security.certMatches(Security.expectedCertSha256()) && !Security.certMatches("00".repeat(32)) && !Security.certMatches(null));
        check("sec tag domain separated", !Security.tag("a", "x").equals(Security.tag("b", "x")));

        // v1.12 AdMob/Billing config + subscription HMAC
        check("ads v1.15 test ids for phone test", AdsConfig.usingTestIds());
        check("ads product pro_monthly", "pro_monthly".equals(AdsConfig.PRO_PRODUCT_ID));
        check("ads units distinct", !AdsConfig.BANNER_UNIT_ID.equals(AdsConfig.INTERSTITIAL_UNIT_ID)
                && !AdsConfig.INTERSTITIAL_UNIT_ID.equals(AdsConfig.REWARDED_UNIT_ID));
        String stag = Security.proSubTag("lyly@example.com");
        check("sec pro sub valid", Security.proSubValid("lyly@example.com", stag));
        check("sec pro sub other email rejected", !Security.proSubValid("hacker@example.com", stag));
        check("sec pro sub no tag rejected", !Security.proSubValid("lyly@example.com", ""));
        check("sec pro sub tag not 24h tag", !Security.proValid(1893456000000L, "lyly@example.com", stag));
        check("watchads earned-only counting", WatchAds.afterAd(WatchAds.afterAd(WatchAds.afterAd(0))) == 3
                && !WatchAds.isComplete(WatchAds.afterAd(WatchAds.afterAd(0))));


        // v1.15 live preview DSP
        LiveDsp.Params lp = new LiveDsp.Params();
        lp.voiceFx = 0; lp.voiceStrength = 0.6;
        check("live deep rate <1", LiveDsp.rateFor(lp) < 1.0 && LiveDsp.rateFor(lp) > 0.5);
        lp.voiceFx = 1;
        check("live chipmunk rate >1", LiveDsp.rateFor(lp) > 1.0);
        lp.bypass = true;
        check("live bypass rate 1", LiveDsp.rateFor(lp) == 1.0);
        lp.bypass = false; lp.voiceFx = 2;
        check("live robot rate 1", LiveDsp.rateFor(lp) == 1.0);
        double[] loop = LiveDsp.clampLoop(5, 3, 60);
        check("live loop invalid fixed", loop[0] == 5 && loop[1] == 60);
        loop = LiveDsp.clampLoop(-2, 999, 60);
        check("live loop clamped", loop[0] == 0 && loop[1] == 60);
        loop = LiveDsp.clampLoop(10, 20, 60);
        check("live loop kept", loop[0] == 10 && loop[1] == 20);
        // Gain live: process tone, louder after gain change, no restart state
        LiveDsp.Engine eng = new LiveDsp.Engine(44100, 2);
        LiveDsp.Params gp = new LiveDsp.Params();
        short[] blk = new short[4096 * 2];
        for (int i = 0; i < blk.length; i++) blk[i] = 4000;
        short[] b1 = blk.clone(); eng.process(b1, 4096, gp);
        check("live unity gain approx", Math.abs(b1[b1.length-1] - 4000) < 400);
        gp.gainFactor = 2.0;
        short[] b2 = blk.clone(); eng.process(b2, 4096, gp);
        short[] b3 = blk.clone(); eng.process(b3, 4096, gp);
        check("live gain doubles", b3[b3.length-1] > 7000);
        // Bypass leaves samples untouched
        gp.bypass = true; short[] b4 = blk.clone(); eng.process(b4, 4096, gp);
        check("live bypass exact", b4[100] == 4000 && b4[b4.length-1] == 4000);
        gp.bypass = false;
        // EQ bass boost raises low tone level vs flat
        LiveDsp.Engine eng2 = new LiveDsp.Engine(44100, 1);
        LiveDsp.Params ep = new LiveDsp.Params(); ep.eqOn = true;
        ep.eqDb = new double[]{12,0,0,0,0};
        double eFlat = 0, eBoost = 0;
        for (int blkI = 0; blkI < 20; blkI++) {
            short[] toneB = new short[4096];
            for (int i = 0; i < 4096; i++)
                toneB[i] = (short)(6000*Math.sin(2*Math.PI*60*(blkI*4096+i)/44100.0));
            short[] flatB = toneB.clone();
            LiveDsp.Params fp = new LiveDsp.Params();
            new LiveDsp.Engine(44100,1).process(flatB, 4096, fp);
            eng2.process(toneB, 4096, ep);
            if (blkI > 10) for (int i = 0; i < 4096; i++) {
                eFlat += Math.abs(flatB[i]); eBoost += Math.abs(toneB[i]);
            }
        }
        check("live eq bass boost louder", eBoost > eFlat * 1.3);
        // Robot/echo/reverb/noise/master produce finite changed output
        for (int fx = 2; fx <= 4; fx++) {
            LiveDsp.Params vp = new LiveDsp.Params();
            vp.voiceFx = fx; vp.voiceStrength = 0.8;
            LiveDsp.Engine ve = new LiveDsp.Engine(44100, 2);
            short[] vb = new short[8192];
            for (int i = 0; i < vb.length; i++)
                vb[i] = (short)(8000*Math.sin(2*Math.PI*440*i/44100.0));
            short[] origB = vb.clone();
            for (int k = 0; k < 5; k++) ve.process(vb, 4096, vp);
            boolean changed = false;
            for (int i = 0; i < vb.length; i++) if (vb[i] != origB[i]) changed = true;
            check("live voice fx " + fx + " changes sound", changed);
        }
        LiveDsp.Params np = new LiveDsp.Params();
        np.noiseOn = true; np.noiseStrength = 0.85;
        LiveDsp.Engine ne = new LiveDsp.Engine(44100, 1);
        short[] quietB = new short[44100];
        for (int i = 0; i < quietB.length; i++) quietB[i] = 200;
        for (int k = 0; k < 10; k++) ne.process(quietB, 4096, np);
        check("live noise gate quiets hiss", Math.abs(quietB[4000]) < 200);
        LiveDsp.Params mp = new LiveDsp.Params();
        mp.masterOn = true; mp.masterGainDb = 12; mp.masterCeilingDb = -1;
        LiveDsp.Engine me = new LiveDsp.Engine(44100, 2);
        short[] mb = new short[8192];
        for (int i = 0; i < mb.length; i++) mb[i] = 20000;
        for (int k = 0; k < 5; k++) me.process(mb, 4096, mp);
        int mPeak = 0; for (short v : mb) mPeak = Math.max(mPeak, Math.abs(v));
        check("live master ceiling soft limit", mPeak <= 32767 && mPeak > 20000);
        // Preset switch mid-stream: same engine, fx change takes effect
        LiveDsp.Params sp = new LiveDsp.Params(); sp.voiceFx = -1;
        LiveDsp.Engine se = new LiveDsp.Engine(44100, 1);
        short[] sb = new short[4096];
        for (int i = 0; i < sb.length; i++)
            sb[i] = (short)(8000*Math.sin(2*Math.PI*440*i/44100.0));
        short[] dry = sb.clone(); se.process(dry, 4096, sp);
        sp.voiceFx = 2; sp.voiceStrength = 1.0;
        short[] wet = sb.clone(); se.process(wet, 4096, sp);
        boolean diff = false;
        for (int i = 0; i < sb.length; i++) if (dry[i] != wet[i]) diff = true;
        check("live preset switch mid-playback", diff);

        System.out.println("RESULT pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
