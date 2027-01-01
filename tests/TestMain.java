import com.lyly.audioeditor.Account;
import com.lyly.audioeditor.AudioEngine;
import com.lyly.audioeditor.WatchAds;
import com.lyly.audioeditor.Security;
import com.lyly.audioeditor.AdsConfig;
import com.lyly.audioeditor.ProLogic;
import com.lyly.audioeditor.Strings;
import com.lyly.audioeditor.LiveDsp;
import com.lyly.audioeditor.LivePreview;
import com.lyly.audioeditor.Mp3Encoder;
import com.lyly.audioeditor.OutputNames;
import com.lyly.audioeditor.ToolFiles;
import com.lyly.audioeditor.FileLogic;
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

    public static void main(String[] a) throws Exception {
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
        // B35: best format wins (48k from merged part), not first track.
        check("pipeline rate/ch best", inserted.sampleRate == 48000 && inserted.channels == 2);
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
        // B34: soft-limited, never flat-topped at 32767.
        check("mixDelayed vols soft-limit", maxAbs(AudioEngine.mixDelayed(
                constPcm(8000, 1, 0.5, 30000), constPcm(8000, 1, 0.5, 30000), 1, 1, 0)) < 32767
                && maxAbs(AudioEngine.mixDelayed(
                constPcm(8000, 1, 0.5, 30000), constPcm(8000, 1, 0.5, 30000), 1, 1, 0)) > 29000);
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
        check("mixMany best format", manyResampled.sampleRate == 44100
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

        // --- v1.2: immutability of new ops ---
        Pcm orig2 = tone(44100, 2, 1.0, 8000);
        short[] copy2 = Arrays.copyOf(orig2.data, orig2.data.length);
        AudioEngine.fade(orig2, 0.2, 0.2);
        AudioEngine.normalize(orig2, 0.9);
        AudioEngine.crossfadeConcat(orig2, orig2, 0.2);
        AudioEngine.mixDelayed(orig2, orig2, 1, 1, 0.2);
        AudioEngine.mixMany(new Pcm[]{orig2, orig2}, new double[]{1, 1});
        AudioEngine.splitEqual(orig2, 3);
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
        check("C50 password min 8", Account.isValidPassword("12345678") && !Account.isValidPassword("1234567"));
        check("C50 password 7 too short for new", !Account.isValidPassword("1234567"));
        check("password null invalid", !Account.isValidPassword(null));
        String salt1 = Account.newSalt();
        String salt2 = Account.newSalt();
        check("salt 32 hex chars", salt1.length() == 32 && salt1.matches("[0-9a-f]{32}"));
        check("salts differ", !salt1.equals(salt2));
        String hash1 = Account.hashPassword("secret123", salt1);
        check("C50 hash pbkdf2 form", hash1.startsWith("pbkdf2$" + Account.PBKDF2_ITERATIONS + "$") && hash1.length() > 64);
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
        String tampered = hash1.substring(0, hash1.length() - 1) + (hash1.endsWith("0") ? "1" : "0");
        check("verify tampered hash rejected", !Account.verify("secret123", salt1, tampered));

        // v1.7 account gate / migration logic
        check("gate no account -> create", Account.gateState(false, false) == Account.GATE_CREATE);
        check("gate cached session no local record -> enter (v1.25 offline)", Account.gateState(false, true) == Account.GATE_ENTER);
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

        // Sound Mastering Auto analysis decisions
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

        // v1.19 Watch Ads: 5 ads in a row -> PRO 24h (Lyly 3->5)
        check("watchads required 5", WatchAds.REQUIRED == 5);
        check("watchads progress 1/5..5/5", WatchAds.currentAd(0)==1 && WatchAds.currentAd(1)==2 && WatchAds.currentAd(2)==3 && WatchAds.currentAd(3)==4 && WatchAds.currentAd(4)==5 && WatchAds.currentAd(5)==5);
        check("watchads afterAd counts", WatchAds.afterAd(0)==1 && WatchAds.afterAd(3)==4 && WatchAds.afterAd(4)==5 && WatchAds.afterAd(5)==5);
        check("watchads remaining", WatchAds.remaining(0)==5 && WatchAds.remaining(4)==1 && WatchAds.remaining(5)==0);
        check("watchads reward only at 5", !WatchAds.isComplete(0) && !WatchAds.isComplete(3) && !WatchAds.isComplete(4) && WatchAds.isComplete(5));
        check("watchads clamp safe", WatchAds.clampWatched(-2)==0 && WatchAds.clampWatched(99)==5 && WatchAds.afterAd(-1)==1);

        // v1.11 hacker protection: HMAC tamper logic
        String ptag = Security.proTag(1893456000000L, "lyly@example.com");
        check("sec pro tag valid", Security.proValid(1893456000000L, "lyly@example.com", ptag));
        check("sec pro edited expiry rejected", !Security.proValid(1999999999000L, "lyly@example.com", ptag));
        check("sec pro no tag rejected", !Security.proValid(1893456000000L, "lyly@example.com", ""));
        check("sec pro other email rejected", !Security.proValid(1893456000000L, "hacker@example.com", ptag));
        // v1.25: no client PRO test toggle; server grant tag
        // is domain-separated from the Watch-Ads tag.
        check("sec server pro tag domain-separated",
                Security.serverProValid(9999999999999L, "lyly@example.com",
                        Security.serverProTag(9999999999999L, "lyly@example.com"))
                && !Security.serverProValid(9999999999999L, "lyly@example.com",
                        Security.proTag(9999999999999L, "lyly@example.com"))
                && !Security.proValid(9999999999999L, "lyly@example.com",
                        Security.serverProTag(9999999999999L, "lyly@example.com"))
                && !Security.serverProValid(9999999999999L, "other@example.com",
                        Security.serverProTag(9999999999999L, "lyly@example.com"))
                && !Security.serverProValid(9999999999999L, "lyly@example.com", "deadbeef"));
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


        // ---- Group C: PRO no-ads-only / expiry / throttle / strings ----
        long nowC = 1700000000000L;
        check("C11 pro sub logged in", ProLogic.isPro(true, true, 0, nowC));
        check("C11 pro rewarded valid", ProLogic.isPro(true, false, nowC + 1000, nowC));
        check("C11 pro rewarded expired", !ProLogic.isPro(true, false, nowC - 1, nowC));
        check("C51 pro requires login session", !ProLogic.isPro(false, true, nowC + 99999, nowC));
        check("C8 ownership owned grants", ProLogic.ownershipAction(true, false) == ProLogic.OWN_GRANT);
        check("C8 ownership nothing clears sub", ProLogic.ownershipAction(false, false) == ProLogic.OWN_CLEAR);
        check("C8 ownership pending keeps", ProLogic.ownershipAction(false, true) == ProLogic.OWN_KEEP);
        check("C8 rewarded kept after sub ends", ProLogic.rewardedStillValid(nowC + 3600000, nowC)
                && !ProLogic.rewardedStillValid(nowC - 1, nowC));
        check("C47 interstitial first allowed", ProLogic.interstitialAllowed(false, false, 0, nowC));
        check("C47 interstitial capped within gap", !ProLogic.interstitialAllowed(false, false, nowC - 60000, nowC));
        check("C47 interstitial allowed after gap", ProLogic.interstitialAllowed(false, false,
                nowC - ProLogic.INTERSTITIAL_MIN_GAP_MS, nowC));
        check("C47 interstitial never for pro/showing", !ProLogic.interstitialAllowed(true, false, 0, nowC)
                && !ProLogic.interstitialAllowed(false, true, 0, nowC));
        // v1.18 regression: lost interstitial callback must never
        // latch the tiles (work screens would not open on Vivo).
        check("v118 gate no guard proceeds",
                ProLogic.tileGateDecision(false, 0, nowC)
                        == ProLogic.GATE_PROCEED);
        check("v118 gate fresh guard drops double tap",
                ProLogic.tileGateDecision(true, nowC, nowC + 500)
                        == ProLogic.GATE_DROP_DOUBLE_TAP);
        check("v118 gate stale guard recovers",
                ProLogic.tileGateDecision(true, nowC,
                        nowC + ProLogic.INTERSTITIAL_SHOW_WATCHDOG_MS)
                        == ProLogic.GATE_RECOVER_STALE);
        check("v118 gate unknown-age guard recovers",
                ProLogic.tileGateDecision(true, 0, nowC)
                        == ProLogic.GATE_RECOVER_STALE);
        check("v118 watchdog due only when never shown",
                ProLogic.interstitialWatchdogDue(true, false, nowC,
                        nowC + ProLogic.INTERSTITIAL_SHOW_WATCHDOG_MS)
                && !ProLogic.interstitialWatchdogDue(true, true, nowC,
                        nowC + 999999)
                && !ProLogic.interstitialWatchdogDue(false, false,
                        nowC, nowC + 999999)
                && !ProLogic.interstitialWatchdogDue(true, false,
                        nowC, nowC + 1000));
        check("v118 resume recovery only after pause",
                ProLogic.resumeRecoveryDue(true, true)
                && !ProLogic.resumeRecoveryDue(true, false)
                && !ProLogic.resumeRecoveryDue(false, true));
        check("v118 open-failed string x10",
                Strings.translationsOf(
                        "បើកផ្ទាំងនេះមិនបានទេ សូមសាកម្តងទៀត") != null
                && Strings.translationsOf(
                        "បើកផ្ទាំងនេះមិនបានទេ សូមសាកម្តងទៀត").length == 8);
        // v1.19 regression: work first, ad before save.
        check("v119 entry opens immediately free no ad",
                ProLogic.entryOpensImmediately(false, false)
                && ProLogic.entryOpensImmediately(false, true)
                && ProLogic.entryOpensImmediately(true, false));
        check("v119 save free ad ready shows ad first",
                ProLogic.saveAdDecision(false, true, true, false)
                        == ProLogic.SAVE_AD_SHOW);
        check("v119 save pro direct no ad",
                ProLogic.saveAdDecision(true, true, true, false)
                        == ProLogic.SAVE_AD_SKIP_PRO
                && ProLogic.saveAdDecision(true, false, false, false)
                        == ProLogic.SAVE_AD_SKIP_PRO);
        check("v119 save waits for ad load slow internet",
                ProLogic.saveAdDecision(false, false, true, false)
                        == ProLogic.SAVE_AD_WAIT_LOAD
                && ProLogic.saveAdDecision(false, true, false, false)
                        == ProLogic.SAVE_AD_WAIT_LOAD
                && ProLogic.saveAdDecision(false, false, false, false)
                        == ProLogic.SAVE_AD_WAIT_LOAD);
        check("v119 save ad wait expires 30s no save",
                !ProLogic.saveAdWaitExpired(nowC, nowC + 29999)
                && ProLogic.saveAdWaitExpired(nowC,
                        nowC + ProLogic.SAVE_AD_MAX_WAIT_MS)
                && !ProLogic.saveAdWaitExpired(0, nowC + 999999));
        check("v119 save ads 3 pro feature 1 normal",
                ProLogic.saveAdsRequired("mastering") == 3
                && ProLogic.saveAdsRequired("multi") == 3
                && ProLogic.saveAdsRequired("split") == 3
                && ProLogic.saveAdsRequired("volume") == 3
                && ProLogic.saveAdsRequired("mp32v") == 3
                && ProLogic.saveAdsRequired("noise") == 3
                && ProLogic.saveAdsRequired("convertwav") == 3
                && ProLogic.saveAdsRequired("text2audio") == 3
                && ProLogic.saveAdsRequired("speech2text") == 3
                && ProLogic.saveAdsRequired("voicechanger") == 3
                && ProLogic.saveAdsRequired("trim") == 1
                && ProLogic.saveAdsRequired("merge") == 1
                && ProLogic.saveAdsRequired("mix") == 1
                && ProLogic.saveAdsRequired("insert") == 1
                && ProLogic.saveAdsRequired("v2mp3") == 1
                && ProLogic.saveAdsRequired("equalizer") == 1
                && ProLogic.saveAdsRequired("recorder") == 1
                && !ProLogic.saveAdsComplete(2, 3)
                && ProLogic.saveAdsComplete(3, 3)
                && ProLogic.saveAdsComplete(1, 1)
                && ProLogic.saveAdCurrent(0, 3) == 1
                && ProLogic.saveAdCurrent(2, 3) == 3
                && ProLogic.saveAdCurrent(0, 1) == 1);
        check("v119 save double tap behind ad dropped",
                ProLogic.saveAdDecision(false, true, true, true)
                        == ProLogic.SAVE_AD_DROP_DOUBLE_TAP);
        check("C50 throttle free failures", ProLogic.lockoutMs(ProLogic.FREE_FAILURES) == 0
                && ProLogic.lockRemainingSec(ProLogic.FREE_FAILURES, nowC, nowC) == 0);
        check("C50 throttle lockout grows capped", ProLogic.lockoutMs(5) == 30000
                && ProLogic.lockoutMs(6) == 60000 && ProLogic.lockoutMs(50) == 300000);
        check("C50 throttle remaining counts down", ProLogic.lockRemainingSec(5, nowC, nowC) == 30
                && ProLogic.lockRemainingSec(5, nowC, nowC + 31000) == 0);
        java.util.List<ProLogic.Offer> offers = java.util.Arrays.asList(
                new ProLogic.Offer("intro", 2), new ProLogic.Offer(null, 1),
                new ProLogic.Offer("trial", 3));
        check("C46 base-plan offer chosen not intro", ProLogic.chooseOffer(offers) == 1);
        check("C46 offer fewest phases fallback", ProLogic.chooseOffer(java.util.Arrays.asList(
                new ProLogic.Offer("a", 3), new ProLogic.Offer("b", 2))) == 1);
        check("C46 no offers", ProLogic.chooseOffer(java.util.Collections.<ProLogic.Offer>emptyList()) == -1
                && ProLogic.chooseOffer(null) == -1);
        check("C53 locale first launch", ProLogic.langForLocale("km", "KH") == 0
                && ProLogic.langForLocale("en", "US") == 1
                && ProLogic.langForLocale("en", "SG") == 6
                && ProLogic.langForLocale("th", "TH") == 5
                && ProLogic.langForLocale("fr", "FR") == 9
                && ProLogic.langForLocale("de", "DE") == 0
                && ProLogic.langForLocale(null, null) == 0);
        // PBKDF2 migration: legacy single-round hash still verifies
        String legacySalt = Account.newSalt();
        String legacyHash;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            md.update(Account.fromHex(legacySalt));
            md.update("oldpass6".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            legacyHash = Account.toHex(md.digest());
        } catch (Exception e) { throw new RuntimeException(e); }
        check("C50 legacy hash verifies + needs upgrade",
                Account.verify("oldpass6", legacySalt, legacyHash)
                && Account.needsUpgrade(legacyHash)
                && !Account.verify("wrongpass", legacySalt, legacyHash));
        String upgraded = Account.hashPassword("oldpass6", legacySalt);
        check("C50 upgraded hash verifies, no more upgrade",
                Account.verify("oldpass6", legacySalt, upgraded)
                && !Account.needsUpgrade(upgraded));
        check("C50 tampered iterations rejected",
                !Account.verify("oldpass6", legacySalt,
                        upgraded.replace("$" + Account.PBKDF2_ITERATIONS + "$", "$99999999$")));
        // Security v2 derived key + legacy tag migration
        String v2tag = Security.tag("pro_sub", "pro_monthly|lyly@example.com");
        check("C50 security v2 tag verifies", Security.verifyTag("pro_sub",
                "pro_monthly|lyly@example.com", v2tag));
        String acct2 = Security.accountTag2("Lyly", "lyly@example.com", "s", "h",
                "Q?", "qs", "qh");
        check("C12 account tag covers recovery", Security.accountValid2("Lyly",
                "lyly@example.com", "s", "h", "Q?", "qs", "qh", acct2)
                && !Security.accountValid2("Lyly", "lyly@example.com", "s", "h",
                        "Q?", "qs", "swapped", acct2));
        check("C12 legacy account tag still valid without recovery",
                Security.accountValid2("Lyly", "lyly@example.com", "salt123",
                        "hashabc", "", "", "", atag));
        // Strings completeness x10 + placeholders + honest PRO wording
        boolean stringsOk = true;
        boolean placeholdersOk = true;
        boolean honestOk = true;
        for (String key : Strings.allKeys()) {
            String[] tr = Strings.translationsOf(key);
            if (tr == null || tr.length != 8) { stringsOk = false; break; }
            for (String v : tr) if (v == null || v.isEmpty()) stringsOk = false;
            int keyFmt = key.replace("%%", "").split("%", -1).length - 1;
            for (int lang = 0; lang < 10; lang++) {
                String v = Strings.tIn(lang, key);
                if (v == null || v.isEmpty()) stringsOk = false;
                int fmt = v.replace("%%", "").split("%", -1).length - 1;
                if (fmt != keyFmt) placeholdersOk = false;
                String low = v.toLowerCase(java.util.Locale.US);
                if (low.contains("unlock") || low.contains("$2 /")
                        || low.contains("real ads from google admob")
                        && !key.contains("Ads ពិត")) honestOk = false;
            }
        }
        check("C53 strings complete x10", stringsOk && Strings.allKeys().size() > 500);
        check("C53 strings placeholders valid x10", placeholdersOk);
        check("C11/C13 no unlock or fake-price wording", honestOk);
        check("C13 test ads wording present", Strings.tIn(1,
                "Ads សាកល្បងក្នុងជំនាន់នេះ — គ្មានចំណូលទេ").contains("Test ads"));
        check("C53 show/hide localized", "Show".equals(Strings.tIn(1, "បង្ហាញ"))
                && "Hide".equals(Strings.tIn(1, "លាក់"))
                && !Strings.tIn(9, "បង្ហាញ").equals("បង្ហាញ"));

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
        // Bypass (unmatched, after crossfade settles) is exact dry
        gp.bypass = true; gp.abMatch = false;
        short[] b4 = blk.clone(); eng.process(b4, 4096, gp);
        b4 = blk.clone(); eng.process(b4, 4096, gp);
        check("live bypass exact", b4[100] == 4000 && b4[b4.length-1] == 4000);
        gp.bypass = false; gp.abMatch = true;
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
        for (int i = 0; i < 4096; i++) {
            short v = (short) (20000 * Math.sin(2 * Math.PI * 440 * i / 44100.0));
            mb[i * 2] = v; mb[i * 2 + 1] = v;
        }
        me.reset(mp);
        me.process(mb, 4096, mp);
        int mPeak = 0; for (short v : mb) mPeak = Math.max(mPeak, Math.abs(v));
        check("live master ceiling enforced peak=" + mPeak,
                mPeak <= 29205 && mPeak > 20000);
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

        // v1.16 Sound Mastering: comp + de-esser + ceiling
        AudioEngine.Pcm sm = AudioEngine.soundMastering(
                toneFreq(44100,2,1.0,20000,8000), 2, 2, 1.1, -14, -1, 0.8, 0.8);
        check("sound mastering ceiling", AudioEngine.peakDbfs(sm) <= -0.9);
        check("sound mastering length", sm.data.length == 88200);
        AudioEngine.AiMaster ai2 = AudioEngine.aiAnalyze(tone(44100,2,1.0,800));
        check("auto comp/deess range", ai2.comp >= 0 && ai2.comp <= 1
                && ai2.deEss >= 0 && ai2.deEss <= 1);
        LiveDsp.Params cp = new LiveDsp.Params();
        cp.masterOn = true; cp.masterComp = 1.0; cp.masterDeEss = 0.8;
        LiveDsp.Engine ce = new LiveDsp.Engine(44100, 1);
        short[] cb = new short[44100];
        for (int i = 0; i < cb.length; i++)
            cb[i] = (short)(28000*Math.sin(2*Math.PI*8000*i/44100.0));
        for (int k = 0; k < 10; k++) ce.process(cb, 4096, cp);
        int cPeak = 0; for (short v : cb) cPeak = Math.max(cPeak, Math.abs(v));
        check("live comp+deess tames HF", cPeak < 28000);

        // --- Group A fixes (v1.16 audit 1-30) ---
        // 2/3/14/15/16: mastering preview = export, measured plan,
        // target + ceiling both honoured, no normalize defeat.
        {
            double[][] cases = {
                // amp, freq, bass, treb, target, ceil, comp, deEss
                {800, 440, 2, 2, -14, -1, 0.5, 0.3},      // quiet
                {30000, 440, 3, 2, -14, -1, 0.5, 0.3},    // loud
                {20000, 8000, 0, 4, -13, -1.5, 0.8, 0.8}, // treble
                {10000, 440, 0, 0, -24, -1, 0.5, 0.3},    // low target
                {12000, 60, 4, 0, -12, -1, 0.65, 0.35},   // bass/punchy
            };
            for (int ci = 0; ci < cases.length; ci++) {
                double[] c = cases[ci];
                Pcm in = toneFreq(44100, 2, 2.0, (int) c[0], c[1]);
                Pcm exp = AudioEngine.soundMastering(in, c[2], c[3], 1.1,
                        c[4], c[5], c[6], c[7]);
                AudioEngine.MasterPlan plan = AudioEngine.masteringPlan(
                        in, c[2], c[3], 1.1, c[4], c[5], c[6], c[7]);
                LiveDsp.Params pp = new LiveDsp.Params();
                pp.masterOn = true;
                pp.masterBassDb = c[2]; pp.masterTrebDb = c[3];
                pp.masterWidth = 1.1; pp.masterCeilingDb = c[5];
                pp.masterTargetDb = c[4];
                pp.masterGainDb = plan.gainDb;
                pp.masterCorrectionDb = plan.correctionDb;
                pp.masterComp = c[6]; pp.masterDeEss = c[7];
                LiveDsp.Engine pe = new LiveDsp.Engine(44100, 2);
                pe.reset(pp);
                short[] prevData = in.data.clone();
                int frames = prevData.length / 2;
                for (int off = 0; off < frames; off += 1024) {
                    int n = Math.min(1024, frames - off);
                    short[] blkA = Arrays.copyOfRange(prevData,
                            off * 2, (off + n) * 2);
                    pe.process(blkA, n, pp);
                    System.arraycopy(blkA, 0, prevData, off * 2, n * 2);
                }
                Pcm prev = new Pcm(44100, 2, prevData);
                double rmsDiff = Math.abs(AudioEngine.rmsDbfs(prev)
                        - AudioEngine.rmsDbfs(exp));
                check("A mastering parity case" + ci + " rmsDiff="
                        + String.format("%.2f", rmsDiff), rmsDiff < 0.5);
                check("A mastering ceiling case" + ci + " peak="
                        + String.format("%.2f", AudioEngine.peakDbfs(exp)),
                        AudioEngine.peakDbfs(exp) <= c[5] + 0.1
                        && AudioEngine.peakDbfs(prev) <= c[5] + 0.1);
                check("A mastering target case" + ci + " rms="
                        + String.format("%.2f", AudioEngine.rmsDbfs(exp))
                        + " target=" + c[4],
                        Math.abs(AudioEngine.rmsDbfs(exp) - c[4]) < 1.5);
            }
            // Silence: no gain, stays silent.
            Pcm sil = new Pcm(44100, 2, new short[88200]);
            AudioEngine.MasterPlan silPlan = AudioEngine.masteringPlan(
                    sil, 2, 2, 1.1, -11, -1, 0.5, 0.3);
            check("A mastering silence plan gain 0", silPlan.gainDb == 0
                    && maxAbs(AudioEngine.soundMastering(
                            sil, 2, 2, 1.1, -11, -1, 0.5, 0.3)) == 0);
            // First frames: gain primed, limiter ceiling from frame 1.
            LiveDsp.Params fp = new LiveDsp.Params();
            fp.masterOn = true; fp.masterGainDb = 18;
            fp.masterCeilingDb = -1; fp.masterComp = 0;
            fp.masterDeEss = 0;
            LiveDsp.Engine fe = new LiveDsp.Engine(44100, 1);
            fe.reset(fp);
            short[] fb = new short[4096];
            for (int i = 0; i < fb.length; i++)
                fb[i] = (short) (20000 * Math.sin(2 * Math.PI * 440 * i / 44100.0));
            fe.process(fb, 4096, fp);
            int fPeak = 0;
            for (short v : fb) fPeak = Math.max(fPeak, Math.abs(v));
            check("A limiter ceiling first block peak=" + fPeak,
                    fPeak <= 29205);
            LiveDsp.Params gp2 = new LiveDsp.Params();
            gp2.gainFactor = 0.1;
            LiveDsp.Engine ge = new LiveDsp.Engine(44100, 1);
            ge.reset(gp2);
            short[] gb = new short[4410];
            for (int i = 0; i < gb.length; i++)
                gb[i] = (short) (10000 * Math.sin(2 * Math.PI * 440 * i / 44100.0));
            ge.process(gb, 4410, gp2);
            int gPeak = 0;
            for (int i = 0; i < 441; i++)
                gPeak = Math.max(gPeak, Math.abs(gb[i]));
            check("A no first-50ms blast peak=" + gPeak, gPeak < 2000);
        }
        // 17: Auto analysis
        {
            AudioEngine.AiMaster aiSil = AudioEngine.aiAnalyze(
                    new Pcm(44100, 2, new short[88200]));
            check("A auto silence not Loud", aiSil.preset != 0
                    && aiSil.targetDb == -14 && aiSil.bassDb == 0
                    && aiSil.trebleDb == 0);
            AudioEngine.AiMaster aiTreb = AudioEngine.aiAnalyze(
                    toneFreq(44100, 2, 1.0, 12000, 10000));
            check("A auto treble-heavy cuts treble preset=" + aiTreb.preset,
                    aiTreb.trebleDb < 0 && aiTreb.preset == 1
                    && aiTreb.deEss >= 0.7);
            AudioEngine.AiMaster aiBass2 = AudioEngine.aiAnalyze(
                    toneFreq(44100, 2, 1.0, 12000, 60));
            check("A auto bass-heavy cuts bass", aiBass2.bassDb < 0);
            check("A auto values on 0.5dB grid",
                    Math.abs(aiTreb.bassDb * 2 - Math.round(aiTreb.bassDb * 2)) < 0.001
                    && Math.abs(aiTreb.trebleDb * 2
                            - Math.round(aiTreb.trebleDb * 2)) < 0.001);
        }
        // 27: noise preview matches export gate
        {
            int r = 44100;
            short[] nd = new short[r * 2];
            for (int i = 0; i < r; i++)
                nd[i] = (short) (12000 * Math.sin(2 * Math.PI * 440 * i / r));
            for (int i = r; i < r * 2; i++)
                nd[i] = (short) ((i % 2 == 0) ? 300 : -300);
            Pcm nin = new Pcm(r, 1, nd);
            double thresh = AudioEngine.noiseGateThreshold(nin, 0.85);
            check("A noise threshold measured " + (int) thresh, thresh > 0);
            check("A noise quiet file gate bypass",
                    AudioEngine.noiseGateThreshold(
                            constPcm(44100, 1, 1.0, 50), 0.85) == -1);
            Pcm nexp = AudioEngine.noiseClean(nin, 0.85);
            LiveDsp.Params np2 = new LiveDsp.Params();
            np2.noiseOn = true; np2.noiseStrength = 0.85;
            np2.noiseThreshold = thresh;
            LiveDsp.Engine ne2 = new LiveDsp.Engine(r, 1);
            ne2.reset(np2);
            short[] nprev = nd.clone();
            for (int off = 0; off < nprev.length; off += 1024) {
                int n = Math.min(1024, nprev.length - off);
                short[] blkA = Arrays.copyOfRange(nprev, off, off + n);
                ne2.process(blkA, n, np2);
                System.arraycopy(blkA, 0, nprev, off, n);
            }
            double expTail = rmsFrom(nexp, r + r / 2);
            double prevTail = rmsFrom(new Pcm(r, 1, nprev), r + r / 2);
            double expHead = rmsFrom(nexp, r / 2);
            double prevHead = rmsFrom(new Pcm(r, 1, nprev), r / 2);
            check("A noise tail parity exp=" + (int) expTail
                    + " prev=" + (int) prevTail,
                    prevTail < 300 && prevTail < expTail * 2 + 20
                    && expTail < prevTail * 2 + 20);
            check("A noise head parity exp=" + (int) expHead
                    + " prev=" + (int) prevHead,
                    Math.abs(prevHead - expHead) < expHead * 0.25);
        }
        // 28: echo/reverb preview = export incl tail; strength 0 dry
        {
            check("A strength0 dry helpers", LiveDsp.robotMix(0) == 0
                    && LiveDsp.echoWet(0) == 0
                    && LiveDsp.echoTailSec(0) == 0
                    && LiveDsp.reverbTailSec(0) == 0);
            Pcm ein = tone(44100, 1, 0.5, 10000);
            Pcm eexp = AudioEngine.echo(ein, 0.25,
                    LiveDsp.echoFeedback(0.6), LiveDsp.echoWet(0.6));
            LiveDsp.Params ep2 = new LiveDsp.Params();
            ep2.voiceFx = 3; ep2.voiceStrength = 0.6;
            LiveDsp.Engine ee = new LiveDsp.Engine(44100, 1);
            ee.reset(ep2);
            short[] eprev = new short[eexp.data.length];
            System.arraycopy(ein.data, 0, eprev, 0, ein.data.length);
            for (int off = 0; off < eprev.length; off += 1024) {
                int n = Math.min(1024, eprev.length - off);
                short[] blkA = Arrays.copyOfRange(eprev, off, off + n);
                ee.process(blkA, n, ep2);
                System.arraycopy(blkA, 0, eprev, off, n);
            }
            double eDiff = Math.abs(AudioEngine.rmsDbfs(new Pcm(44100, 1, eprev))
                    - AudioEngine.rmsDbfs(eexp));
            check("A echo parity rmsDiff=" + String.format("%.2f", eDiff),
                    eDiff < 0.5);
            Pcm rin = tone(44100, 2, 0.5, 10000);
            Pcm rexp = AudioEngine.reverb(rin, 0.6);
            LiveDsp.Params rp = new LiveDsp.Params();
            rp.voiceFx = 4; rp.voiceStrength = 0.6;
            LiveDsp.Engine re = new LiveDsp.Engine(44100, 2);
            re.reset(rp);
            short[] rprev = new short[rexp.data.length];
            System.arraycopy(rin.data, 0, rprev, 0, rin.data.length);
            int rframes = rprev.length / 2;
            for (int off = 0; off < rframes; off += 1024) {
                int n = Math.min(1024, rframes - off);
                short[] blkA = Arrays.copyOfRange(rprev, off * 2, (off + n) * 2);
                re.process(blkA, n, rp);
                System.arraycopy(blkA, 0, rprev, off * 2, n * 2);
            }
            double rDiff = Math.abs(AudioEngine.rmsDbfs(new Pcm(44100, 2, rprev))
                    - AudioEngine.rmsDbfs(rexp));
            check("A reverb parity rmsDiff=" + String.format("%.2f", rDiff),
                    rDiff < 0.5);
            for (int fx = 2; fx <= 4; fx++) {
                LiveDsp.Params zp = new LiveDsp.Params();
                zp.voiceFx = fx; zp.voiceStrength = 0;
                LiveDsp.Engine ze = new LiveDsp.Engine(44100, 1);
                ze.reset(zp);
                short[] zb = ein.data.clone();
                ze.process(zb, zb.length, zp);
                check("A voice fx" + fx + " strength0 dry",
                        Arrays.equals(zb, ein.data));
            }
        }
        // 29: volume range + soft limit
        {
            Pcm vin = tone(44100, 1, 0.5, 20000);
            check("A volume 50% reduces",
                    Math.abs(maxAbs(AudioEngine.gainSoftLimit(vin, 0.5))
                            - 10000) <= 2);
            Pcm v3 = AudioEngine.gainSoftLimit(vin, 3.0);
            int flatTop = 0;
            for (short v : v3.data) if (Math.abs(v) >= 32767) flatTop++;
            check("A volume 300% soft peak=" + maxAbs(v3) + " flat=" + flatTop,
                    maxAbs(v3) <= 32767 && maxAbs(v3) > 29000
                    && flatTop < v3.data.length / 100);
            check("A softLimit identity below knee",
                    LiveDsp.softLimit(10000, 32767) == 10000
                    && LiveDsp.softLimit(-10000, 32767) == -10000);
            check("A softLimit never exceeds",
                    Math.abs(LiveDsp.softLimit(1000000, 32767)) <= 32767);
        }
        // 30: A/B loudness-matched, click-free; exact dry unmatched
        {
            LiveDsp.Params bp = new LiveDsp.Params();
            bp.eqOn = true; bp.eqDb = new double[]{12, 6, 0, 0, 0};
            LiveDsp.Engine be = new LiveDsp.Engine(44100, 1);
            be.reset(bp);
            short[] bb = new short[44100];
            for (int i = 0; i < bb.length; i++)
                bb[i] = (short) (6000 * Math.sin(2 * Math.PI * 60 * i / 44100.0));
            short[] wetB = bb.clone();
            be.process(wetB, wetB.length, bp);
            double wetRms = rmsFrom(new Pcm(44100, 1, wetB), 22050);
            bp.bypass = true;
            short[] dryB = bb.clone();
            be.process(dryB, dryB.length, bp);
            double dryRms = rmsFrom(new Pcm(44100, 1, dryB), 22050);
            int maxJump = 0;
            for (int i = 1; i < 4410; i++)
                maxJump = Math.max(maxJump, Math.abs(dryB[i] - dryB[i - 1]));
            check("A A/B matched wet=" + (int) wetRms + " dry=" + (int) dryRms,
                    dryRms > wetRms * 0.6 && dryRms < wetRms * 1.6);
            check("A A/B click-free jump=" + maxJump, maxJump < 3000);
        }
        // 4: normalize preview applies measured peak
        {
            LiveDsp.Params np3 = new LiveDsp.Params();
            np3.normalizeOn = true; np3.measuredPeak = 4000;
            LiveDsp.Engine ne3 = new LiveDsp.Engine(44100, 1);
            ne3.reset(np3);
            short[] nb = new short[44100];
            for (int i = 0; i < nb.length; i++)
                nb[i] = (short) (4000 * Math.sin(2 * Math.PI * 440 * i / 44100.0));
            ne3.process(nb, nb.length, np3);
            int nPeak = 0;
            for (int i = 22050; i < nb.length; i++)
                nPeak = Math.max(nPeak, Math.abs(nb[i]));
            check("A normalize preview peak=" + nPeak,
                    nPeak > 28000 && nPeak <= 32767);
        }
        // 6: decode cap lowered for 4 GB phones
        check("A decode cap 15min", AudioEngine.MAX_DURATION_SEC == 900);


        // ================= GROUP B (31-42) =================
        // 31: Insert preview = true splice
        {
            double[] m1 = LiveDsp.insertMap(100, 400, 800, 200);
            double[] m2 = LiveDsp.insertMap(500, 400, 800, 200);
            double[] m3 = LiveDsp.insertMap(700, 400, 800, 200);
            check("B31 insertMap splice", m1[0] == 0 && m1[1] == 100
                    && m2[0] == 1 && m2[1] == 100
                    && m3[0] == 0 && m3[1] == 500);
            LiveDsp.Params ip = new LiveDsp.Params();
            ip.insertMode = true; ip.insertAtSec = 0.5; ip.insertFadeSec = 0;
            LivePreview iprev = new LivePreview(null,
                    new Pcm[]{constPcm(8000, 1, 2.0, 1000),
                            constPcm(8000, 1, 1.0, 5000)},
                    new int[]{0, 1}, ip);
            check("B31 insert preview duration adds",
                    Math.abs(iprev.durationSec() - 3.0) < 0.001);
            check("B31 insert preview regions",
                    iprev.previewFrame(0.25)[0] == 1000
                    && iprev.previewFrame(1.0)[0] == 5000
                    && iprev.previewFrame(2.5)[0] == 1000);
            ip.bypass = true;
            check("B31 insert bypass = base only",
                    Math.abs(iprev.durationSec() - 2.0) < 0.001
                    && iprev.previewFrame(1.0)[0] == 1000);
            ip.bypass = false; ip.insertFadeSec = 0.1;
            check("B31 insert fade previewed",
                    iprev.previewFrame(0.5)[0] < 100
                    && iprev.previewFrame(1.0)[0] == 5000);
        }
        // 32: Multi muted excluded from preview duration/format
        {
            LiveDsp.Params bmp = new LiveDsp.Params();
            bmp.trackMuted[1] = true;
            LivePreview mprev = new LivePreview(null,
                    new Pcm[]{constPcm(8000, 1, 1.0, 1000),
                            constPcm(48000, 2, 3.0, 5000)},
                    new int[]{0, 1}, bmp);
            check("B32 muted excluded duration/format",
                    Math.abs(mprev.durationSec() - 1.0) < 0.001
                    && mprev.sampleRate() == 8000
                    && mprev.channelCount() == 1);
            check("B32 muted silent", mprev.previewFrame(0.5)[0] == 1000);
            bmp.trackMuted[1] = false; // unmute live
            check("B32 unmute extends duration",
                    Math.abs(mprev.durationSec() - 3.0) < 0.001
                    && mprev.previewFrame(2.0)[0] == 5000);
        }
        // 33: Merge crossfade clamped as export
        {
            double[][] tl = LiveDsp.sequenceTimeline(
                    new int[]{8000, 16000}, 40000);
            check("B33 crossfade clamped to shorter",
                    tl[1][1] == 8000 && tl[0][1] == 0);
            Pcm[] parts = {constPcm(8000, 1, 1.0, 1000),
                    constPcm(8000, 1, 0.2, 2000),
                    constPcm(8000, 1, 1.0, 3000)};
            Pcm mergedB = AudioEngine.concatMany(parts, 5.0);
            LiveDsp.Params bsp = new LiveDsp.Params();
            bsp.sequence = true; bsp.seqCrossfadeSec = 5.0;
            LivePreview sprev = new LivePreview(null, parts,
                    new int[]{0, 1, 2}, bsp);
            check("B33 preview duration = export",
                    Math.abs(sprev.durationSec()
                            - mergedB.durationSec()) < 0.001);
            double gsum = 0;
            double[] offs = LiveDsp.sequenceTimeline(
                    new int[]{8000, 1600, 8000}, 40000)[0];
            double[] ovs = LiveDsp.sequenceTimeline(
                    new int[]{8000, 1600, 8000}, 40000)[1];
            for (int t = 0; t < 3; t++)
                gsum += LiveDsp.sequenceGain(t, 7000, offs, ovs);
            check("B33 overlap gains sum ~1 (" + gsum + ")",
                    Math.abs(gsum - 1.0) < 0.01);
        }
        // 34: no clipping before normalize in Mix/EQ
        {
            Pcm loudMix = AudioEngine.mix(tone(8000, 1, 0.5, 30000),
                    tone(8000, 1, 0.5, 30000), 1, 1);
            int bflat = 0;
            for (short v : loudMix.data) if (Math.abs(v) >= 32767) bflat++;
            check("B34 mix soft peak=" + maxAbs(loudMix) + " bflat=" + bflat,
                    maxAbs(loudMix) < 32767 && bflat == 0);
            Pcm normMix = AudioEngine.normalize(loudMix, 0.95);
            check("B34 normalize after mix peak",
                    Math.abs(maxAbs(normMix) - 31128) <= 2);
            Pcm eqLoud = AudioEngine.equalizer(toneFreq(44100, 1, 0.5, 28000, 60),
                    new double[]{12, 12, 0, 0, 0});
            int beqFlat = 0;
            for (short v : eqLoud.data) if (Math.abs(v) >= 32767) beqFlat++;
            check("B34 EQ soft peak=" + maxAbs(eqLoud) + " bflat=" + beqFlat,
                    maxAbs(eqLoud) <= 32767 && beqFlat < eqLoud.data.length / 100);
            // Preview normalize peak measured post-EQ, not dry.
            LiveDsp.Params bep = new LiveDsp.Params();
            bep.eqOn = true; bep.eqDb = new double[]{12, 0, 0, 0, 0};
            bep.normalizeOn = true;
            Pcm bassIn = toneFreq(44100, 1, 0.5, 10000, 60);
            LivePreview eprev = new LivePreview(null,
                    new Pcm[]{bassIn}, new int[]{0}, bep);
            check("B34 preview peak post-EQ " + (int) bep.measuredPeak,
                    bep.measuredPeak > 15000);
        }
        // 35: best format, not first-track downgrade
        {
            Pcm lo = constPcm(8000, 1, 1.0, 1000);
            Pcm hi = constPcm(48000, 2, 1.0, 1000);
            check("B35 concat best", AudioEngine.concat(lo, hi).sampleRate == 48000
                    && AudioEngine.concat(lo, hi).channels == 2);
            check("B35 mix best", AudioEngine.mix(lo, hi, 1, 1).sampleRate == 48000
                    && AudioEngine.mix(lo, hi, 1, 1).channels == 2);
            check("B35 insert best", AudioEngine.insert(lo, hi, 0.5).sampleRate == 48000
                    && AudioEngine.insert(lo, hi, 0.5).channels == 2);
            check("B35 mixMany best", AudioEngine.mixMany(
                    new Pcm[]{lo, hi}, new double[]{1, 1}).sampleRate == 48000);
            check("B35 concatMany best", AudioEngine.concatMany(
                    new Pcm[]{lo, hi}, 0).channels == 2);
            check("B35 mono+mono stays mono", AudioEngine.concat(lo, lo).channels == 1);
            int[] memFmt = AudioEngine.bestFormat(new Pcm[]{hi}, 600);
            check("B35 memory stepdown " + memFmt[0], memFmt[0] == 32000);
            LivePreview fprev = new LivePreview(null, new Pcm[]{lo, hi},
                    new int[]{0, 1}, new LiveDsp.Params());
            check("B35 preview best format", fprev.sampleRate() == 48000
                    && fprev.channelCount() == 2);
        }
        // 36: noise + normalize does not re-amplify hiss
        {
            Pcm hiss = tone(44100, 1, 1.0, 100);
            Pcm bcleaned = AudioEngine.noiseCleanNormalize(hiss, 0.5, 0.95);
            check("B36 quiet hiss capped peak=" + maxAbs(bcleaned),
                    maxAbs(bcleaned) <= 220);
            check("B36 normalizeCapped",
                    maxAbs(AudioEngine.normalizeCapped(
                            constPcm(8000, 1, 0.1, 100), 0.95, 2.0)) == 200);
            LiveDsp.Params bnp = new LiveDsp.Params();
            bnp.noiseOn = true; bnp.normalizeOn = true;
            LivePreview nprev = new LivePreview(null, new Pcm[]{hiss},
                    new int[]{0}, bnp);
            check("B36 preview cap +6dB hiss", bnp.normalizeMaxGain == 2.0);
        }
        // 37: slider steps never truncate tail
        {
            check("B37 sliderSteps ceil", LiveDsp.sliderSteps(3.141) == 32
                    && LiveDsp.sliderSteps(3.1) == 31
                    && LiveDsp.sliderSteps(0) == 1);
            Pcm tail = constPcm(8000, 1, 3.141, 1000);
            double end = LiveDsp.sliderSteps(tail.durationSec()) / 10.0;
            check("B37 trim to slider end keeps tail",
                    AudioEngine.trim(tail, 0, end).data.length == tail.data.length);
            check("B37 unknown cap generous", AudioEngine.MAX_DURATION_SEC == 900);
        }
        // 38: split naming / fade clamp / cleanup
        {
            check("B38 strip only final ext",
                    OutputNames.stripExtension("a.mp3.mp3", ".mp3").equals("a.mp3")
                    && OutputNames.stripExtension("a.MP3", ".mp3").equals("a"));
            Pcm piece = constPcm(8000, 1, 0.06, 10000);
            double fs = Math.min(0.05, piece.durationSec() / 2);
            Pcm fadedPiece = AudioEngine.fade(piece, fs, fs);
            check("B38 fade clamped to piece",
                    fadedPiece.data[fadedPiece.data.length / 2] > 9000);
        }
        // 39: convert anti-alias + >2ch downmix + forced preview
        {
            Pcm aliasIn = toneFreq(48000, 1, 0.5, 10000, 20000);
            Pcm down = AudioEngine.resample(aliasIn, 16000, 1);
            double rms = rmsFrom(down, 1000);
            check("B39 anti-aliased downsample rms=" + (int) rms, rms < 2500);
            short[] center = new short[6 * 100];
            short[] lfe = new short[6 * 100];
            short[] surrL = new short[6 * 100];
            for (int i = 0; i < 100; i++) {
                center[i * 6 + 2] = 10000;
                lfe[i * 6 + 3] = 10000;
                surrL[i * 6 + 4] = 10000;
            }
            Pcm cDown = AudioEngine.resample(new Pcm(48000, 6, center), 48000, 2);
            Pcm lDown = AudioEngine.resample(new Pcm(48000, 6, lfe), 48000, 2);
            Pcm sDown = AudioEngine.resample(new Pcm(48000, 6, surrL), 48000, 2);
            check("B39 center to both", Math.abs(cDown.data[0] - 7070) <= 2
                    && Math.abs(cDown.data[1] - 7070) <= 2);
            check("B39 LFE included", lDown.data[0] == 5000 && lDown.data[1] == 5000);
            check("B39 surround left only", Math.abs(sDown.data[0] - 7070) <= 2
                    && sDown.data[1] == 0);
            LiveDsp.Params bcp = new LiveDsp.Params();
            bcp.forceRate = 16000; bcp.forceChannels = 1;
            LivePreview cprev = new LivePreview(null,
                    new Pcm[]{tone(48000, 2, 0.5, 5000)},
                    new int[]{0}, bcp);
            check("B39 preview = converted format",
                    cprev.sampleRate() == 16000 && cprev.channelCount() == 1);
        }
        // 40: naming Khmer/long/unique/atomic
        {
            String kh = OutputNames.sanitize("បទចម្រៀងខ្ញុំ", ".mp3");
            check("B40 Khmer name preserved", kh.equals("បទចម្រៀងខ្ញុំ.mp3"));
            check("B40 illegal chars only",
                    OutputNames.sanitize("a/b:c*d", ".wav").equals("a_b_c_d.wav"));
            StringBuilder longName = new StringBuilder();
            for (int i = 0; i < 200; i++) longName.append("ក");
            String truncated = OutputNames.sanitize(longName.toString(), ".mp3");
            check("B40 long name truncated bytes="
                    + truncated.getBytes("UTF-8").length,
                    truncated.getBytes("UTF-8").length <= 180
                    && truncated.endsWith(".mp3"));
            java.io.File dir = java.nio.file.Files.createTempDirectory(
                    "ae-names").toFile();
            java.io.File target = new java.io.File(dir, "song.mp3");
            java.nio.file.Files.write(target.toPath(), new byte[]{1, 2, 3});
            java.io.File written = OutputNames.writeUnique(target,
                    new OutputNames.Writer() {
                @Override public void write(java.io.File temp) throws Exception {
                    java.nio.file.Files.write(temp.toPath(), new byte[]{9});
                }
            });
            check("B40 no silent overwrite",
                    written.getName().equals("song (2).mp3")
                    && target.length() == 3 && written.length() == 1);
            boolean threwB = false;
            try {
                OutputNames.writeUnique(target, new OutputNames.Writer() {
                    @Override public void write(java.io.File temp) throws Exception {
                        java.nio.file.Files.write(temp.toPath(), new byte[]{7, 7});
                        throw new Exception("boom");
                    }
                });
            } catch (Exception e) { threwB = true; }
            check("B40 failed write keeps previous good",
                    threwB && target.length() == 3
                    && dir.list().length == 2);
        }
        // 41: per-tool slot isolation
        {
            ToolFiles<String> tf = new ToolFiles<String>();
            tf.open("merge", false).add("a.mp3");
            tf.open("merge", true).add("b.mp3");
            java.util.List<String> mixSlots = tf.open("mix", false);
            check("B41 no leak across tools", mixSlots.isEmpty()
                    && tf.slotsFor("merge").size() == 2);
            mixSlots.add("c.mp3");
            check("B41 keepFiles honoured",
                    tf.open("mix", true).size() == 1
                    && tf.open("mix", false).isEmpty()
                    && tf.slotsFor("merge").size() == 2);
        }
        // 42: MP3 bitrate truthful + EQ above Nyquist
        {
            check("B42 bitrate by rate", Mp3Encoder.bitrateForRate(44100) == 192
                    && Mp3Encoder.bitrateForRate(16000) == 160
                    && Mp3Encoder.bitrateForRate(8000) == 64);
            check("B42 22k stereo upsampled for 192k",
                    Mp3Encoder.outputRateFor(22050, 2) == 32000
                    && Mp3Encoder.bitrateForRate(
                            Mp3Encoder.outputRateFor(22050, 2)) == 192);
            check("B42 exotic rates standardised",
                    Mp3Encoder.outputRateFor(40000, 2) == 44100
                    && Mp3Encoder.outputRateFor(96000, 2) == 48000
                    && Mp3Encoder.outputRateFor(4000, 1) == 8000);
            Pcm lowRate = tone(8000, 1, 0.5, 10000);
            Pcm eqSkip = AudioEngine.equalizer(lowRate,
                    new double[]{0, 0, 0, 0, 12});
            check("B42 EQ 14k skipped at 8k rate",
                    Arrays.equals(eqSkip.data, lowRate.data));
            LiveDsp.Params lp42 = new LiveDsp.Params();
            lp42.eqOn = true; lp42.eqDb = new double[]{0, 0, 0, 0, 12};
            LiveDsp.Engine e42 = new LiveDsp.Engine(8000, 1);
            e42.reset(lp42);
            short[] buf42 = lowRate.data.clone();
            e42.process(buf42, buf42.length, lp42);
            check("B42 preview EQ 14k skipped at 8k",
                    Arrays.equals(buf42, lowRate.data));
        }


        // ---- Group D (55-70): files/recorder/TTS/STT/video ----
        // 60 TTS chunking + truthful percent
        {
            StringBuilder sbD = new StringBuilder();
            for (int i = 0; i < 200; i++) sbD.append("Hello world. ");
            java.util.List<String> chunks =
                    FileLogic.chunkText(sbD.toString(), 500);
            boolean ok = chunks.size() > 1;
            StringBuilder joined = new StringBuilder();
            for (String c : chunks) {
                ok = ok && c.length() <= 500 && !c.isEmpty();
                joined.append(c).append(' ');
            }
            check("D60 tts chunks bounded", ok);
            check("D60 tts chunks keep words",
                    joined.toString().trim().split(" ").length == 400);
            check("D60 tts hard split long word",
                    FileLogic.chunkText(
                            new String(new char[1000]).replace('\0', 'a'),
                            300).size() == 4);
            check("D60 tts empty", FileLogic.chunkText("  ", 100).isEmpty()
                    && FileLogic.chunkText(null, 100).isEmpty());
            check("D60 tts percent truthful",
                    FileLogic.ttsPercent(0) == 25
                    && FileLogic.ttsPercent(
                            FileLogic.ttsProgress(100)) == 100
                    && FileLogic.ttsPercent(9999) == 200
                    && FileLogic.ttsProgress(0) == 0);
        }
        // 56/70 sample size + EXIF mirror + GIF
        {
            check("D56 50MP preview downsampled",
                    FileLogic.sampleSizeFor(8000, 6000, 720) == 8
                    && 8000 / 8 < 1440);
            check("D56 small image untouched",
                    FileLogic.sampleSizeFor(600, 400, 720) == 1);
            check("D70 exif mirror orientations",
                    FileLogic.exifTransform(2)[1] == 1
                    && FileLogic.exifTransform(4)[0] == 180
                    && FileLogic.exifTransform(4)[1] == 1
                    && FileLogic.exifTransform(5)[0] == 90
                    && FileLogic.exifTransform(5)[1] == 1
                    && FileLogic.exifTransform(7)[0] == 270
                    && FileLogic.exifTransform(7)[1] == 1
                    && FileLogic.exifTransform(6)[0] == 90
                    && FileLogic.exifTransform(6)[1] == 0
                    && FileLogic.exifTransform(1)[0] == 0);
            check("D70 gif detected",
                    FileLogic.isGif("image/gif", null)
                    && FileLogic.isGif(null, "a.GIF")
                    && !FileLogic.isGif("image/png", "a.png"));
        }
        // 55/59/62 temp + recording rules
        {
            check("D59 temp files marked",
                    FileLogic.isTempFile(".tmp-123.part")
                    && FileLogic.isTempFile("tts-tmp-1-0.wav")
                    && FileLogic.isTempFile("rec-2026.part.m4a")
                    && !FileLogic.isTempFile("rec-2026.m4a")
                    && !FileLogic.isTempFile("song.mp3"));
            check("D55 recording part/final names",
                    FileLogic.recordingPartName("rec-1.m4a")
                            .equals("rec-1.part.m4a")
                    && FileLogic.recordingFinalName("rec-1.part.m4a")
                            .equals("rec-1.m4a"));
            check("D62 recording usable gate",
                    FileLogic.recordingUsable(100000, 5000)
                    && !FileLogic.recordingUsable(100, 5000)
                    && !FileLogic.recordingUsable(100000, 100));
            check("D62 recording stop reasons",
                    FileLogic.recordingStopReason(1000, 1L << 30) == 0
                    && FileLogic.recordingStopReason(
                            FileLogic.MAX_RECORD_MS, 1L << 30) == 1
                    && FileLogic.recordingStopReason(1000, 100) == 2
                    && !FileLogic.canStartRecording(100)
                    && FileLogic.canStartRecording(1L << 30));
        }
        // 61 STT errors + txt collection
        {
            check("D61 stt error kinds",
                    FileLogic.sttErrorKind(9) == FileLogic.STT_PERMISSION
                    && FileLogic.sttErrorKind(2) == FileLogic.STT_NETWORK
                    && FileLogic.sttErrorKind(1) == FileLogic.STT_NETWORK
                    && FileLogic.sttErrorKind(12) == FileLogic.STT_LANGUAGE
                    && FileLogic.sttErrorKind(13) == FileLogic.STT_LANGUAGE
                    && FileLogic.sttErrorKind(7) == FileLogic.STT_NO_MATCH
                    && FileLogic.sttErrorKind(6) == FileLogic.STT_TIMEOUT
                    && FileLogic.sttErrorKind(8) == FileLogic.STT_BUSY
                    && FileLogic.sttErrorKind(3) == FileLogic.STT_MIC
                    && FileLogic.sttErrorKind(4) == FileLogic.STT_OTHER);
            check("D61 txt to downloads",
                    FileLogic.mediaCollectionFor("a.txt")
                            == FileLogic.COLLECTION_DOWNLOADS
                    && FileLogic.mediaCollectionFor("a.mp4")
                            == FileLogic.COLLECTION_VIDEO
                    && FileLogic.mediaCollectionFor("a.mp3")
                            == FileLogic.COLLECTION_AUDIO
                    && FileLogic.mimeForName("a.txt")
                            .equals("text/plain"));
        }
        check("v119 every output public collection",
                FileLogic.mediaCollectionFor("a.wav")
                        == FileLogic.COLLECTION_AUDIO
                && FileLogic.mediaCollectionFor("a.m4a")
                        == FileLogic.COLLECTION_AUDIO
                && FileLogic.mimeForName("a.wav").equals("audio/wav")
                && FileLogic.mimeForName("a.mp4").equals("video/mp4")
                && FileLogic.mimeForName("a.mp3").equals("audio/mpeg"));
        // 59 job completion + autoplay gate
        {
            check("D59 job completion routing",
                    FileLogic.jobCompletion(true, false)
                            == FileLogic.JOB_DIALOG
                    && FileLogic.jobCompletion(false, false)
                            == FileLogic.JOB_TOAST
                    && FileLogic.jobCompletion(true, true)
                            == FileLogic.JOB_SILENT);
            check("D59 txt/mp4 never autoplay",
                    FileLogic.shouldAutoplay("a.mp3")
                    && FileLogic.shouldAutoplay("a.wav")
                    && !FileLogic.shouldAutoplay("a.txt")
                    && !FileLogic.shouldAutoplay("a.mp4"));
        }
        // 65 range clamp + PCM encodings
        {
            double[] r = FileLogic.clampRange(-5, 999, 60);
            check("D65 range clamped", r[0] == 0 && r[1] == 60);
            double[] r2 = FileLogic.clampRange(50, 40, 60);
            check("D65 range empty when end<start", r2[1] == r2[0]);
            check("D65 pcm bytes per sample",
                    FileLogic.pcmBytesPerSample(2) == 2
                    && FileLogic.pcmBytesPerSample(3) == 1
                    && FileLogic.pcmBytesPerSample(4) == 4
                    && FileLogic.pcmBytesPerSample(21) == 3
                    && FileLogic.pcmBytesPerSample(22) == 4
                    && FileLogic.pcmBytesPerSample(99) == -1);
            check("D65 24/32/8-bit conversion",
                    FileLogic.pcmSampleToShort(21, 0x7FFFFF) == 32767
                    && FileLogic.pcmSampleToShort(21, -0x800000) == -32768
                    && FileLogic.pcmSampleToShort(22, Integer.MAX_VALUE)
                            == 32767
                    && FileLogic.pcmSampleToShort(3, 255) == 32512
                    && FileLogic.pcmSampleToShort(3, 128) == 0);
        }
        // 70 new strings complete x10
        {
            String[] newKeys = {
                "GIF: ប្រើរូបដំបូងតែប៉ុណ្ណោះ",
                "ឯកសារទាំងអស់", "រក្សាទុកទៅ...",
                "ឯកសារនៅក្នុង Outputs។ លុបកម្មវិធី = លុបឯកសារ។",
                "បើក Settings", "សាកម្តងទៀត"};
            boolean ok = true;
            for (String k : newKeys) {
                for (int lang = 0; lang < 10; lang++) {
                    String v = Strings.tIn(lang, k);
                    if (v == null || v.isEmpty()) ok = false;
                    if (lang != 0 && v.equals(k)) ok = false;
                }
            }
            check("D70 new strings x10", ok);
        }

        // 10 Play App Signing cert: known pass, unknown warn-only
        {
            String upload = Security.expectedCertSha256();
            String play = "ab".repeat(32);
            check("I10 upload cert known",
                    Security.certStatus(upload, "")
                            == Security.CERT_KNOWN
                    && Security.certMatches(upload));
            check("I10 configured Play cert known (case/colons)",
                    Security.certStatus(
                            play.toUpperCase(java.util.Locale.US), play)
                            == Security.CERT_KNOWN);
            check("I10 unknown cert warns, not known",
                    Security.certStatus("cd".repeat(32), play)
                            == Security.CERT_UNKNOWN
                    && !Security.certMatches("cd".repeat(32)));
            check("I10 empty Play placeholder never matches",
                    Security.PLAY_SIGNING_CERT_SHA256.isEmpty()
                    && Security.certStatus("", "")
                            == Security.CERT_UNKNOWN
                    && Security.certStatus(null, null)
                            == Security.CERT_UNKNOWN
                    && Security.certStatus(play, "")
                            == Security.CERT_UNKNOWN);
            boolean ok = true;
            for (int lang = 0; lang < 10; lang++) {
                String v = Strings.tIn(lang, "កម្មវិធីនេះមានហត្ថលេខាដែលមិនស្គាល់។ បើអ្នកទាញយកពី Play Store ឬពី Lyly វាមិនអីទេ តែបើមកពីកន្លែងផ្សេង សូមប្រយ័ត្ន។");
                if (v == null || v.isEmpty()) ok = false;
                if (lang != 0 && v.equals("កម្មវិធីនេះមានហត្ថលេខាដែលមិនស្គាល់។ បើអ្នកទាញយកពី Play Store ឬពី Lyly វាមិនអីទេ តែបើមកពីកន្លែងផ្សេង សូមប្រយ័ត្ន។")) ok = false;
            }
            check("I10 unknown-cert string x10", ok);
        }

        // v1.22 save progress: real percent, monotonic, blocks leaving
        {
            check("V122 save percent real",
                    FileLogic.savePercent(0, 200) == 0
                    && FileLogic.savePercent(50, 200) == 25
                    && FileLogic.savePercent(200, 200) == 99
                    && FileLogic.savePercent(999, 200) == 99
                    && FileLogic.savePercent(5, 0) == -1
                    && FileLogic.savePercent(-3, 200) == 0);
            check("V122 save phase percent",
                    FileLogic.savePhasePercent(5, 90, 0, 100) == 5
                    && FileLogic.savePhasePercent(5, 90, 50, 100) == 47
                    && FileLogic.savePhasePercent(90, 99, 100, 100) == 99
                    && FileLogic.savePhasePercent(5, 90, 1, 0) == -1);
            check("V122 save progress monotonic",
                    FileLogic.saveProgressMonotonic(-1, 10) == 10
                    && FileLogic.saveProgressMonotonic(40, 10) == 40
                    && FileLogic.saveProgressMonotonic(40, -1) == 40
                    && FileLogic.saveProgressMonotonic(40, 100) == 99);
            check("V122 saving blocks navigation",
                    FileLogic.saveBlocksNavigation(true)
                    && !FileLogic.saveBlocksNavigation(false));
            boolean ok = true;
            for (int lang = 0; lang < 10; lang++) {
                String v = Strings.tIn(lang, "កំពុងរក្សាទុក");
                if (v == null || v.isEmpty()) ok = false;
                if (lang != 0 && v.equals("កំពុងរក្សាទុក")) ok = false;
            }
            check("V122 saving string x10", ok);
            boolean ok2 = true;
            for (String k : new String[]{"រក្សាទុករួច", "ចាកចេញ"}) {
                for (int lang = 0; lang < 10; lang++) {
                    String v = Strings.tIn(lang, k);
                    if (v == null || v.isEmpty()) ok2 = false;
                    if (lang != 0 && v.equals(k)) ok2 = false;
                }
            }
            check("V122 saved panel strings x10", ok2);
            // WAV write reports real progress ending at total.
            final long[] last = {-1, -1};
            final boolean[] mono = {true};
            java.io.File tmpWav = java.io.File.createTempFile(
                    "v122", ".wav");
            AudioEngine.writeWav(tone(44100, 2, 1.0, 5000), tmpWav,
                    new AudioEngine.ProgressListener() {
                @Override public void onProgress(long done, long total) {
                    if (done < last[0]) mono[0] = false;
                    last[0] = done; last[1] = total;
                }
            });
            check("V122 wav progress real + complete",
                    mono[0] && last[0] == last[1] && last[1] > 0
                    && tmpWav.length() > 44);
            tmpWav.delete();
        }

        // ---- v1.23 free PRO via Server (Firestore grant) ----
        {
            long nowG = 1798000000000L; // 2027-01-01-ish
            String perm = "{\"name\":\"projects/x/databases/(default)"
                    + "/documents/proGrants/a@b.com\",\"fields\":{"
                    + "\"pro\":{\"booleanValue\":true}}}";
            check("V123 grant permanent",
                    ProLogic.parseServerGrant(perm, nowG)
                            == ProLogic.SERVER_PRO_PERMANENT
                    && ProLogic.serverGrantActive(
                            ProLogic.SERVER_PRO_PERMANENT, nowG));
            String timed = "{\"fields\":{\"pro\":"
                    + "{\"booleanValue\":true},\"proUntil\":"
                    + "{\"timestampValue\":"
                    + "\"2028-06-01T00:00:00Z\"}}}";
            long untilG = ProLogic.parseServerGrant(timed, nowG);
            check("V123 grant proUntil timestamp",
                    untilG > nowG
                    && ProLogic.serverGrantActive(untilG, nowG)
                    && !ProLogic.serverGrantActive(untilG, untilG));
            String expired = "{\"fields\":{\"pro\":"
                    + "{\"booleanValue\":true},\"proUntil\":"
                    + "{\"timestampValue\":"
                    + "\"2020-01-01T00:00:00Z\"}}}";
            check("V123 grant expired = none",
                    ProLogic.parseServerGrant(expired, nowG) == 0);
            String intUntil = "{\"fields\":{\"pro\":"
                    + "{\"booleanValue\":true},\"proUntil\":"
                    + "{\"integerValue\":\""
                    + (nowG + 86400000L) + "\"}}}";
            check("V123 grant proUntil integer ms",
                    ProLogic.parseServerGrant(intUntil, nowG)
                            == nowG + 86400000L);
            check("V123 grant pro=false = none",
                    ProLogic.parseServerGrant(
                            "{\"fields\":{\"pro\":"
                            + "{\"booleanValue\":false}}}",
                            nowG) == 0);
            check("V123 grant missing doc = none",
                    ProLogic.parseServerGrant("{}", nowG) == 0
                    && ProLogic.parseServerGrant(null, nowG) == 0);
            check("V123 best grant wins",
                    ProLogic.bestGrant(5, 9) == 9
                    && ProLogic.bestGrant(
                            ProLogic.SERVER_PRO_PERMANENT, 9)
                            == ProLogic.SERVER_PRO_PERMANENT);
        }

        // ---- v1.24 Firebase email verification ----
        {
            long nowV = 1798000000000L;
            long grant = nowV + 86400000L;
            check("V124 server PRO needs verified email",
                    ProLogic.serverGrantApplies(true, grant, nowV)
                    && !ProLogic.serverGrantApplies(false, grant, nowV)
                    && !ProLogic.serverGrantApplies(true, nowV, nowV)
                    && !ProLogic.serverGrantApplies(true, 0, nowV));
            check("V124 permanent grant still needs verified",
                    ProLogic.serverGrantApplies(true,
                            ProLogic.SERVER_PRO_PERMANENT, nowV)
                    && !ProLogic.serverGrantApplies(false,
                            ProLogic.SERVER_PRO_PERMANENT, nowV));
            check("V124 unverified sentinel distinct",
                    ProLogic.SERVER_PRO_UNVERIFIED == -2L
                    && ProLogic.VERIFY_NO_SERVER_USER == -1
                    && ProLogic.VERIFY_UNVERIFIED == 0
                    && ProLogic.VERIFY_VERIFIED == 1);
            check("V124 prompt at next login for existing user",
                    ProLogic.verifyPromptDue(true, false, true,
                            nowV, nowV));
            check("V124 no prompt when verified or no server user",
                    !ProLogic.verifyPromptDue(true, true, true, 0, nowV)
                    && !ProLogic.verifyPromptDue(false, false, true,
                            0, nowV));
            check("V124 cached start prompt once a day",
                    ProLogic.verifyPromptDue(true, false, false, 0, nowV)
                    && !ProLogic.verifyPromptDue(true, false, false,
                            nowV - 3600000L, nowV)
                    && ProLogic.verifyPromptDue(true, false, false,
                            nowV - ProLogic.VERIFY_PROMPT_GAP_MS, nowV));
            check("V124 resend cooldown 60s",
                    ProLogic.resendWaitSec(0, nowV) == 0
                    && ProLogic.resendWaitSec(nowV, nowV) == 60
                    && ProLogic.resendWaitSec(nowV - 30000L, nowV) == 30
                    && ProLogic.resendWaitSec(nowV - 60000L, nowV) == 0);
            boolean okV = true;
            for (String k : new String[]{
                    "អ៊ីមែលបានផ្ទៀងផ្ទាត់ហើយ",
                    "អ៊ីមែលមិនទាន់ផ្ទៀងផ្ទាត់ទេ",
                    "ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ម្តងទៀត",
                    "ពិនិត្យម្តងទៀត",
                    "សូមផ្ទៀងផ្ទាត់អ៊ីមែលរបស់អ្នក",
                    "បានផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់ហើយ សូមបើកអ៊ីមែល ហើយចុចតំណផ្ទៀងផ្ទាត់",
                    "ផ្ញើអ៊ីមែលផ្ទៀងផ្ទាត់មិនបានទេ សាកម្តងទៀត",
                    "អ៊ីមែលរបស់អ្នកមិនទាន់ផ្ទៀងផ្ទាត់ទេ។ PRO ពី Server នឹងបើកតែបន្ទាប់ពីផ្ទៀងផ្ទាត់អ៊ីមែល។ អ្នកនៅតែប្រើកម្មវិធីបានធម្មតា។",
                    "នៅមិនទាន់ផ្ទៀងផ្ទាត់ទេ សូមបើកអ៊ីមែល ហើយចុចតំណ រួចចុច ពិនិត្យម្តងទៀត",
                    "អ៊ីមែលបានផ្ទៀងផ្ទាត់ហើយ PRO ពី Server អាចបើកបាន",
                    "សូមចូលគណនី Server សិន ទើបផ្ទៀងផ្ទាត់អ៊ីមែលបាន"}) {
                String[] tr = Strings.translationsOf(k);
                if (tr == null || tr.length != 8) { okV = false; break; }
                for (int lang = 0; lang < 10; lang++) {
                    String v = Strings.tIn(lang, k);
                    if (v == null || v.isEmpty()) okV = false;
                    if (lang != 0 && v.equals(k)) okV = false;
                }
            }
            check("V124 verification strings x10 languages", okV);
            // Existing rules unchanged: work first, save ads.
            check("V124 work screen still opens first",
                    ProLogic.entryOpensImmediately(false, false)
                    && ProLogic.saveAdsRequired("mastering") == 3
                    && ProLogic.saveAdsRequired("trim") == 1);
        }

        // ---- v1.25 login once, use offline (cached session) ----
        {
            long nowO = 1798000000000L;
            long grant = nowO + 86400000L;
            // Cached verified login opens the app offline:
            // gate enters from the cached session alone, with
            // or without a local password record, and never
            // forces re-login while the session flag stands.
            check("V125 cached session enters offline",
                    Account.gateState(true, true) == Account.GATE_ENTER
                    && Account.gateState(false, true) == Account.GATE_ENTER
                    && Account.gateState(true, false) == Account.GATE_LOGIN
                    && Account.gateState(false, false) == Account.GATE_CREATE);
            // Normal work screens open offline for everyone
            // logged in; PRO screens open offline only with
            // a cached PRO grant; online everything opens.
            check("V125 normal tile opens offline",
                    ProLogic.tileOpensOffline(false, false, false)
                    && ProLogic.tileOpensOffline(false, false, true));
            check("V125 PRO tile opens offline with cached PRO",
                    ProLogic.tileOpensOffline(true, false, true)
                    && !ProLogic.tileOpensOffline(true, false, false));
            check("V125 all tiles open online",
                    ProLogic.tileOpensOffline(true, true, false)
                    && ProLogic.tileOpensOffline(false, true, false));
            // Cached Server PRO grant: verified + unexpired
            // applies with no network check involved; the
            // refresh failure path keeps the cache (untilMs<0
            // is never applied as a grant or a clear).
            check("V125 cached server grant applies offline",
                    ProLogic.serverGrantApplies(true, grant, nowO)
                    && ProLogic.serverGrantApplies(true,
                            ProLogic.SERVER_PRO_PERMANENT, nowO)
                    && !ProLogic.serverGrantApplies(false, grant, nowO)
                    && !ProLogic.serverGrantApplies(true, nowO - 1, nowO));
            // Save: PRO direct offline; Free needs internet
            // for ads and is told immediately offline.
            check("V125 PRO saves offline, Free needs internet",
                    ProLogic.saveMayProceed(true, false)
                    && ProLogic.saveMayProceed(true, true)
                    && ProLogic.saveMayProceed(false, true)
                    && !ProLogic.saveMayProceed(false, false));
            // Hardening: Play purchase verification.
            check("V125 purchase grants only purchased+signed",
                    ProLogic.purchaseGrantsPro(true, 1, true, true)
                    && !ProLogic.purchaseGrantsPro(true, 1, false, true)
                    && !ProLogic.purchaseGrantsPro(true, 1, true, false)
                    && !ProLogic.purchaseGrantsPro(false, 1, true, true)
                    && !ProLogic.purchaseGrantsPro(true, 2, true, true)
                    && !ProLogic.purchaseGrantsPro(true, 0, true, true)
                    && ProLogic.purchasePending(true, 2)
                    && !ProLogic.purchasePending(true, 1)
                    && !ProLogic.purchasePending(false, 2));
            check("V125 PRO state from cached grant inputs",
                    ProLogic.isPro(true, false, grant, nowO)
                    && !ProLogic.isPro(false, false, grant, nowO));
        }

        // ---- Clock-tamper guard: high-water mark + HMAC ----
        {
            long t0 = 1700000000000L;
            long hr = 3600000L;
            long until24 = t0 + 24 * hr;
            long el0 = 100000L; // elapsed-realtime at mark
            long boot = 7L;
            String gtag = Security.clockTag(t0, el0, boot);
            int gOk = ProLogic.CLOCK_GUARD_OK;
            int gMissing = ProLogic.CLOCK_GUARD_MISSING;
            int gTampered = ProLogic.CLOCK_GUARD_TAMPERED;
            // Normal expiry: active inside 24h, dead at/after.
            check("clock normal active before expiry",
                    ProLogic.timeGrantActive(until24, t0 + 23 * hr,
                            t0, el0, boot, el0 + 23 * hr, boot, gOk));
            check("clock normal expired at expiry",
                    !ProLogic.timeGrantActive(until24, t0 + 24 * hr,
                            t0, el0, boot, el0 + 24 * hr, boot, gOk)
                    && ProLogic.effectiveNowMs(t0 + 24 * hr, t0,
                            el0, boot, el0 + 24 * hr, boot, gOk)
                            == until24);
            // Clock moved back: effective time follows real
            // elapsed time, not the wall clock.
            check("clock back does not extend PRO",
                    !ProLogic.timeGrantActive(until24,
                            t0 - 7 * 24 * hr, t0, el0, boot,
                            el0 + 25 * hr, boot, gOk)
                    && ProLogic.effectiveNowMs(t0 - 7 * 24 * hr,
                            t0, el0, boot, el0 + 25 * hr, boot, gOk)
                            == t0 + 25 * hr);
            check("clock back inside real 24h still active",
                    ProLogic.timeGrantActive(until24,
                            t0 - 7 * 24 * hr, t0, el0, boot,
                            el0 + hr, boot, gOk)
                    && ProLogic.effectiveNowMs(t0 - 7 * 24 * hr,
                            t0, el0, boot, el0 + hr, boot, gOk)
                            == t0 + hr);
            // App closed, same boot, clock set back before
            // reopening: monotonic anchor still extrapolates.
            check("clock back after app closed same boot",
                    ProLogic.effectiveNowMs(t0 - 24 * hr, t0,
                            el0, boot, el0 + 30 * hr, boot, gOk)
                            == t0 + 30 * hr);
            // Clock forward, then back: mark stays forward.
            check("clock forward expires, back cannot regain",
                    !ProLogic.timeGrantActive(until24, t0 + 48 * hr,
                            t0, el0, boot, el0 + hr, boot, gOk)
                    && !ProLogic.timeGrantActive(until24, t0,
                            t0 + 48 * hr, el0 + hr, boot,
                            el0 + 2 * hr, boot, gOk)
                    && ProLogic.effectiveNowMs(t0, t0 + 48 * hr,
                            el0 + hr, boot, el0 + 2 * hr, boot, gOk)
                            >= t0 + 48 * hr);
            // Reboot / unknown boot: no extrapolation, but
            // the mark is still the floor (never wall-back).
            check("clock reboot floor is mark",
                    ProLogic.effectiveNowMs(t0 - 7 * 24 * hr, t0,
                            el0, boot, 5000L, boot + 1, gOk) == t0);
            check("clock unknown boot no extrapolation",
                    ProLogic.effectiveNowMs(t0 - hr, t0, el0, -1L,
                            el0 + 30 * hr, -1L, gOk) == t0);
            // Guard record classification.
            check("clock guard ok record",
                    ProLogic.clockGuardState(true, Long.valueOf(t0),
                            Long.valueOf(el0), Long.valueOf(boot),
                            gtag) == gOk);
            check("clock guard missing first run",
                    ProLogic.clockGuardState(false, null, null,
                            null, null) == gMissing
                    && ProLogic.effectiveNowMs(t0, 0, 0, -1, 0,
                            -1, gMissing) == t0
                    && ProLogic.timeGrantActive(until24, t0, 0, 0,
                            -1, 0, -1, gMissing));
            check("clock guard lowered mark tampered",
                    ProLogic.clockGuardState(true,
                            Long.valueOf(t0 - 7 * 24 * hr),
                            Long.valueOf(el0), Long.valueOf(boot),
                            gtag) == gTampered);
            check("clock guard edited elapsed/boot tampered",
                    ProLogic.clockGuardState(true, Long.valueOf(t0),
                            Long.valueOf(0), Long.valueOf(boot),
                            gtag) == gTampered
                    && ProLogic.clockGuardState(true,
                            Long.valueOf(t0), Long.valueOf(el0),
                            Long.valueOf(boot + 1), gtag) == gTampered);
            check("clock guard bad hmac tampered",
                    ProLogic.clockGuardState(true, Long.valueOf(t0),
                            Long.valueOf(el0), Long.valueOf(boot),
                            "deadbeef") == gTampered
                    && ProLogic.clockGuardState(true,
                            Long.valueOf(t0), Long.valueOf(el0),
                            Long.valueOf(boot), "") == gTampered);
            check("clock guard partial record tampered",
                    ProLogic.clockGuardState(true, Long.valueOf(t0),
                            null, null, null) == gTampered
                    && ProLogic.clockGuardState(true, null, null,
                            null, gtag) == gTampered);
            check("clock guard malformed types tampered",
                    ProLogic.clockGuardState(true, String.valueOf(t0),
                            Long.valueOf(el0), Long.valueOf(boot),
                            gtag) == gTampered
                    && ProLogic.clockGuardState(true,
                            Float.valueOf(1.7e12f),
                            Long.valueOf(el0), Long.valueOf(boot),
                            gtag) == gTampered
                    && ProLogic.clockGuardState(true,
                            Boolean.TRUE, Long.valueOf(el0),
                            Long.valueOf(boot), gtag) == gTampered
                    && ProLogic.clockGuardState(true,
                            Long.valueOf(t0), Long.valueOf(el0),
                            Long.valueOf(boot),
                            Integer.valueOf(42)) == gTampered);
            check("clock guard nonpositive mark tampered",
                    ProLogic.clockGuardState(true, Long.valueOf(0),
                            Long.valueOf(el0), Long.valueOf(boot),
                            Security.clockTag(0, el0, boot))
                            == gTampered
                    && ProLogic.clockGuardState(true,
                            Long.valueOf(-5), Long.valueOf(el0),
                            Long.valueOf(boot),
                            Security.clockTag(-5, el0, boot))
                            == gTampered);
            // Tampered guard fails closed for time PRO, even
            // permanent server grant; paid sub unaffected.
            check("clock tampered fails closed",
                    ProLogic.effectiveNowMs(t0, t0, el0, boot,
                            el0, boot, gTampered) == -1L
                    && !ProLogic.timeGrantActive(until24, t0, t0,
                            el0, boot, el0, boot, gTampered)
                    && !ProLogic.timeGrantActive(
                            ProLogic.SERVER_PRO_PERMANENT, t0, t0,
                            el0, boot, el0, boot, gTampered));
            check("clock permanent server grant ok guard",
                    ProLogic.timeGrantActive(
                            ProLogic.SERVER_PRO_PERMANENT,
                            t0 - 24 * hr, t0, el0, boot,
                            el0 + 100 * hr, boot, gOk));
            check("clock paid sub not clock gated",
                    ProLogic.isPro(true, true, 0, Long.MAX_VALUE));
            // v2 guard-required tags, domain separated.
            check("clock v2 pro tag domain separated",
                    Security.proValidV2(until24, "lyly@example.com",
                            Security.proTagV2(until24,
                                    "lyly@example.com"))
                    && !Security.proValidV2(until24,
                            "lyly@example.com",
                            Security.proTag(until24,
                                    "lyly@example.com"))
                    && !Security.proValid(until24,
                            "lyly@example.com",
                            Security.proTagV2(until24,
                                    "lyly@example.com"))
                    && !Security.serverProValidV2(until24,
                            "lyly@example.com",
                            Security.proTagV2(until24,
                                    "lyly@example.com")));
            check("clock v2 server tag domain separated",
                    Security.serverProValidV2(until24,
                            "lyly@example.com",
                            Security.serverProTagV2(until24,
                                    "lyly@example.com"))
                    && !Security.serverProValidV2(until24,
                            "lyly@example.com",
                            Security.serverProTag(until24,
                                    "lyly@example.com"))
                    && !Security.serverProValidV2(until24,
                            "other@example.com",
                            Security.serverProTagV2(until24,
                                    "lyly@example.com")));
            // Watch grant stacking / tamper re-earn base.
            check("clock watch grant stacks from effective",
                    ProLogic.watchGrantBaseMs(t0 + hr, until24,
                            t0 - 24 * hr, gOk) == until24
                    && ProLogic.watchGrantBaseMs(t0 + 30 * hr,
                            until24, t0 - 24 * hr, gOk)
                            == t0 + 30 * hr);
            check("clock watch grant tampered no stacking",
                    ProLogic.watchGrantBaseMs(-1L, until24,
                            t0 - 24 * hr, gTampered)
                            == t0 - 24 * hr);
            // Server-time repair decisions.
            check("clock repair tampered reseeds + clears watch",
                    ProLogic.clockRepairMs(t0 + 30 * hr, gTampered,
                            0, -1L) == t0 + 30 * hr
                    && ProLogic.clockRepairClearsWatch(
                            t0 + 30 * hr, gTampered, 0, -1L));
            check("clock repair forward mark down + clears",
                    ProLogic.clockRepairMs(t0 + hr, gOk,
                            t0 + 48 * hr, t0 + 48 * hr) == t0 + hr
                    && ProLogic.clockRepairClearsWatch(t0 + hr,
                            gOk, t0 + 48 * hr, t0 + 48 * hr));
            check("clock repair extrapolated ahead clears",
                    ProLogic.clockRepairMs(t0 + 5 * hr, gOk, t0,
                            t0 + 10 * hr) == t0 + 5 * hr
                    && ProLogic.clockRepairClearsWatch(
                            t0 + 5 * hr, gOk, t0, t0 + 10 * hr));
            check("clock repair normal only advances",
                    ProLogic.clockRepairMs(t0 + hr, gOk, t0, t0)
                            == t0 + hr
                    && ProLogic.clockRepairMs(t0, gOk,
                            t0 + 60000L, t0 + 60000L)
                            == t0 + 60000L
                    && !ProLogic.clockRepairClearsWatch(t0 + hr,
                            gOk, t0, t0));
            check("clock repair missing migration no clear",
                    ProLogic.clockRepairMs(t0, gMissing, 0, t0)
                            == t0
                    && !ProLogic.clockRepairClearsWatch(t0,
                            gMissing, 0, t0));
            check("clock repair no server time no change",
                    ProLogic.clockRepairMs(0, gTampered, 0, -1L)
                            == -1L
                    && !ProLogic.clockRepairClearsWatch(0,
                            gTampered, 0, -1L));
            // Stored-value parsing helper.
            check("clock stored ms parsing",
                    ProLogic.clockStoredMs(Long.valueOf(t0))
                            .longValue() == t0
                    && ProLogic.clockStoredMs(Integer.valueOf(7))
                            .longValue() == 7L
                    && ProLogic.clockStoredMs("7") == null
                    && ProLogic.clockStoredMs(null) == null
                    && ProLogic.clockStoredMs(Double.valueOf(7.5))
                            == null);
        }

        System.out.println("RESULT pass=" + pass + " fail=" + fail);
        if (fail > 0) System.exit(1);
    }
}
