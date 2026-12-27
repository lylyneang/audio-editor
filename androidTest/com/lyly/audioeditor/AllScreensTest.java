package com.lyly.audioeditor;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.util.Log;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** v1.28 all-screens emulator walk (API 30, Vivo Y21 class).
 *  Opens Home, every feature tile, Outputs, PRO, Language,
 *  Settings and Watch Ads; screenshots each; reports every
 *  failure by name instead of stopping at the first.
 *  Plus Lyly's 2026-12-27 complaint: on cold open a work tile
 *  must open immediately, before any banner appears. */
@RunWith(AndroidJUnit4.class)
public class AllScreensTest {

    private static final String TAG = "AllScreens";
    private UiDevice device;
    private File shots;
    private final List<String> failures = new ArrayList<>();
    private final List<String> passes = new ArrayList<>();

    @Before
    public void seedAndLaunch() {
        Context ctx = ApplicationProvider.getApplicationContext();
        long until = System.currentTimeMillis() + 24L * 3600 * 1000;
        SharedPreferences p = ctx.getSharedPreferences(
                "audio_editor", Context.MODE_PRIVATE);
        p.edit()
                .putString("acct_email", "test@example.com")
                .putString("acct_hash", "seeded")
                .putBoolean("acct_logged_in", true)
                .putBoolean("sec_warn_shown", true)
                .putBoolean("sec_cert_warn_shown", true)
                .putString("server_linked", "test@example.com")
                .putLong("server_prompt_ms", System.currentTimeMillis())
                .putInt("app_language", 1) // English
                .putLong("pro_until_ms", until)
                .putString("pro_hmac",
                        Security.proTag(until, "test@example.com"))
                .commit();
        shots = new File(ctx.getExternalFilesDir(null), "shots");
        //noinspection ResultOfMethodCallIgnored
        shots.mkdirs();
        device = UiDevice.getInstance(
                InstrumentationRegistry.getInstrumentation());
        Intent i = new Intent(ctx, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        ctx.startActivity(i);
    }

    private void shot(String name) {
        try {
            device.waitForIdle(600);
            File f = new File(shots, name + ".png");
            boolean ok = device.takeScreenshot(f);
            Log.i(TAG, "SHOT " + name + " ok=" + ok
                    + " bytes=" + (f.exists() ? f.length() : -1));
        } catch (Throwable t) {
            Log.i(TAG, "SHOT " + name + " failed " + t);
        }
    }

    private void swipeUp() {
        device.swipe(device.getDisplayWidth() / 2,
                device.getDisplayHeight() * 3 / 4,
                device.getDisplayWidth() / 2,
                device.getDisplayHeight() / 4, 20);
        device.waitForIdle(700);
    }

    private void swipeDown() {
        device.swipe(device.getDisplayWidth() / 2,
                device.getDisplayHeight() / 4,
                device.getDisplayWidth() / 2,
                device.getDisplayHeight() * 3 / 4, 20);
        device.waitForIdle(700);
    }

    /** Find by content-desc, scrolling down then back up. */
    private UiObject2 findDescScrolling(String desc) {
        for (int i = 0; i < 10; i++) {
            UiObject2 o = device.findObject(By.desc(desc));
            if (o != null) {
                Rect b = o.getVisibleBounds();
                if (b.top >= 0
                        && b.bottom <= device.getDisplayHeight()
                        && b.height() > 40) return o;
                if (b.bottom > device.getDisplayHeight()) swipeUp();
                else if (b.top < 0) swipeDown();
                else return o;
            } else {
                swipeUp();
            }
        }
        for (int i = 0; i < 10; i++) {
            UiObject2 o = device.findObject(By.desc(desc));
            if (o != null) return o;
            swipeDown();
        }
        return device.findObject(By.desc(desc));
    }

    private void dismissPermission() {
        for (String t : new String[]{"Allow", "ALLOW",
                "While using the app", "Only this time"}) {
            UiObject2 b = device.findObject(By.text(t));
            if (b != null) { b.click(); device.waitForIdle(800); return; }
        }
    }

    private boolean backHome() {
        for (int i = 0; i < 4; i++) {
            if (device.findObject(By.desc("Trim")) != null
                    && device.findObject(By.desc("Back to home")) == null) {
                return true;
            }
            device.pressBack();
            device.waitForIdle(900);
            dismissPermission();
        }
        // Home may be scrolled down; scroll to top and recheck.
        for (int i = 0; i < 6; i++) {
            if (device.findObject(By.desc("Trim")) != null) return true;
            swipeDown();
        }
        return device.findObject(By.desc("Trim")) != null;
    }

    private void checkTile(String name, String shotName) {
        try {
            UiObject2 tile = findDescScrolling(name);
            if (tile == null) {
                failures.add(name + ": tile not found on home");
                Log.i(TAG, "FAIL " + name + " tile-not-found");
                return;
            }
            tile.click();
            device.waitForIdle(1200);
            dismissPermission();
            UiObject2 back = device.wait(
                    Until.findObject(By.desc("Back to home")), 8000);
            boolean gone = device.findObject(By.desc(name)) == null;
            shot(shotName);
            String pkg = device.getCurrentPackageName();
            if (back == null && !gone) {
                failures.add(name + ": screen did not open");
                Log.i(TAG, "FAIL " + name + " did-not-open pkg=" + pkg);
            } else if (!"com.lyly.audioeditor".equals(pkg)) {
                failures.add(name + ": left app pkg=" + pkg);
                Log.i(TAG, "FAIL " + name + " left-app pkg=" + pkg);
            } else {
                passes.add(name);
                Log.i(TAG, "PASS " + name);
            }
        } catch (Throwable t) {
            failures.add(name + ": " + t);
            Log.i(TAG, "FAIL " + name + " " + t);
        } finally {
            if (!backHome()) {
                failures.add(name + ": could not return home");
                Log.i(TAG, "FAIL " + name + " no-return-home");
            }
        }
    }

    /** Lyly 2026-12-27: "right after opening we cannot enter
     *  the work place; must wait for the banner to pop up".
     *  Free user (banner allowed), relaunch cold, tap Trim the
     *  moment the tile appears -- before the deferred ads start
     *  (8s idle / 3s after first work) and before any banner -- and require the work
     *  screen to open fast. Logs every timing. */
    @Test
    public void immediateTapBeforeBanner() {
        Context ctx = ApplicationProvider.getApplicationContext();
        SharedPreferences p = ctx.getSharedPreferences(
                "audio_editor", Context.MODE_PRIVATE);
        // Free user: no PRO grant, so the banner may load.
        p.edit().remove("pro_until_ms").remove("pro_hmac")
                .commit();
        long t0 = System.currentTimeMillis();
        Intent i = new Intent(ctx, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        ctx.startActivity(i);
        UiObject2 trim = device.wait(
                Until.findObject(By.desc("Trim")), 25000);
        long tileMs = System.currentTimeMillis() - t0;
        if (trim == null) {
            shot("00a_immediate_HOME_EMPTY");
            fail("IMMEDIATE: Trim tile never appeared");
        }
        boolean bannerAtTap =
                device.findObject(By.textContains("Test")) != null
                || device.findObject(
                        By.descContains("Test")) != null;
        Log.i(TAG, "IMMEDIATE tileMs=" + tileMs
                + " bannerPresentAtTap=" + bannerAtTap);
        long tapAt = System.currentTimeMillis();
        trim.click();
        boolean opened = device.wait(
                Until.gone(By.desc("Trim")), 8000);
        long openMs = System.currentTimeMillis() - tapAt;
        dismissPermission();
        shot("00a_immediate_trim");
        Log.i(TAG, "IMMEDIATE opened=" + opened
                + " openMs=" + openMs
                + " totalMs=" + (System.currentTimeMillis() - t0)
                + " pkg=" + device.getCurrentPackageName());
        assertTrue("IMMEDIATE: Trim did not open on immediate"
                + " tap (tileMs=" + tileMs + " openMs=" + openMs
                + " bannerAtTap=" + bannerAtTap + ")", opened);
        assertTrue("IMMEDIATE: work screen opened too slowly,"
                + " openMs=" + openMs, openMs < 3000);
        assertTrue("IMMEDIATE: banner was already present"
                + " at tap, test did not prove pre-banner"
                + " entry", !bannerAtTap);
        assertTrue("IMMEDIATE: back home failed", backHome());
        // Second tap at once, a PRO tile this time, still
        // before any banner: entry must not wait either.
        UiObject2 multi = device.wait(Until.findObject(
                By.desc("Multi-track Edit")), 5000);
        assertTrue("IMMEDIATE: Multi-track tile missing",
                multi != null);
        long tap2 = System.currentTimeMillis();
        multi.click();
        boolean opened2 = device.wait(
                Until.gone(By.desc("Multi-track Edit")),
                8000);
        long open2Ms = System.currentTimeMillis() - tap2;
        shot("00b_immediate_multitrack");
        Log.i(TAG, "IMMEDIATE2 opened=" + opened2
                + " openMs=" + open2Ms);
        assertTrue("IMMEDIATE2: PRO tile did not open",
                opened2);
        assertTrue("IMMEDIATE2: opened too slowly openMs="
                + open2Ms, open2Ms < 3000);
        backHome();
    }

    @Test
    public void allScreensOpen() {
        UiObject2 trim = device.wait(
                Until.findObject(By.desc("Trim")), 25000);
        if (trim == null) {
            shot("00_home_EMPTY");
            fail("HOME EMPTY: Trim tile not found (v1.25 bug)");
        }
        passes.add("Home");
        shot("00_home");

        String[][] tiles = {
            {"Trim", "01_trim"},
            {"Multi-track Edit", "02_multitrack"},
            {"Merge", "03_merge"},
            {"Mix", "04_mix"},
            {"Split", "05_split"},
            {"Insert", "06_insert"},
            {"Volume Booster", "07_volume"},
            {"Video to MP3", "08_video_to_mp3"},
            {"MP3 to Video", "09_mp3_to_video"},
            {"Noise Remover", "10_noise"},
            {"Convert to WAV", "11_convert_wav"},
            {"Sound Mastering", "12_sound_mastering"},
            {"Equalizer", "13_equalizer"},
            {"Text to Audio", "14_text_to_audio"},
            {"Speech to Text", "15_speech_to_text"},
            {"Voice Changer", "16_voice_changer"},
            {"Recorder", "17_recorder"},
        };
        for (String[] t : tiles) checkTile(t[0], t[1]);

        // Outputs tab
        try {
            for (int i = 0; i < 6; i++) swipeDown();
            UiObject2 out = device.findObject(By.textContains("Outputs"));
            if (out == null) out = device.findObject(By.textContains("OUTPUTS"));
            if (out == null) out = device.findObject(By.descContains("Outputs"));
            if (out == null) out = device.findObject(By.descContains("OUTPUTS"));
            if (out == null) throw new AssertionError("Outputs tab missing");
            out.click(); device.waitForIdle(1200);
            shot("18_outputs");
            passes.add("Outputs");
            Log.i(TAG, "PASS Outputs");
            UiObject2 create = device.findObject(By.textContains("Create"));
            if (create != null) { create.click(); device.waitForIdle(1000); }
        } catch (Throwable t) {
            failures.add("Outputs: " + t);
            Log.i(TAG, "FAIL Outputs " + t);
        }
        backHome();

        // PRO screen
        try {
            UiObject2 pro = device.findObject(By.desc("PRO"));
            if (pro == null) throw new AssertionError("PRO badge missing");
            pro.click(); device.waitForIdle(1500);
            shot("19_pro");
            if (device.findObject(By.desc("Back to home")) == null
                    && device.findObject(By.textContains("PRO")) == null) {
                throw new AssertionError("PRO screen did not open");
            }
            passes.add("PRO screen");
            Log.i(TAG, "PASS PRO screen");
        } catch (Throwable t) {
            failures.add("PRO screen: " + t);
            Log.i(TAG, "FAIL PRO screen " + t);
        }
        backHome();

        // Language screen
        try {
            UiObject2 lang = device.findObject(By.desc("Language"));
            if (lang == null) throw new AssertionError("Language btn missing");
            lang.click(); device.waitForIdle(1200);
            shot("20_language");
            if (device.findObject(By.textContains("Choose language")) == null
                    && device.findObject(By.textContains("English")) == null) {
                throw new AssertionError("Language screen did not open");
            }
            passes.add("Language");
            Log.i(TAG, "PASS Language");
        } catch (Throwable t) {
            failures.add("Language: " + t);
            Log.i(TAG, "FAIL Language " + t);
        }
        backHome();

        // Settings (+ Watch Ads entry inside)
        try {
            UiObject2 set = device.findObject(By.desc("Settings"));
            if (set == null) throw new AssertionError("Settings btn missing");
            set.click(); device.waitForIdle(1500);
            shot("21_settings");
            passes.add("Settings");
            Log.i(TAG, "PASS Settings");
            UiObject2 wa = null;
            for (int i = 0; i < 8 && wa == null; i++) {
                wa = device.findObject(By.textContains("Watch Ads"));
                if (wa == null) swipeUp();
            }
            if (wa == null) {
                failures.add("Watch Ads: entry not found in Settings");
                Log.i(TAG, "FAIL Watch Ads entry-not-found");
            } else {
                wa.click(); device.waitForIdle(1500);
                shot("22_watch_ads");
                passes.add("Watch Ads");
                Log.i(TAG, "PASS Watch Ads");
            }
        } catch (Throwable t) {
            failures.add("Settings: " + t);
            Log.i(TAG, "FAIL Settings " + t);
        }
        backHome();
        shot("23_home_again");

        Log.i(TAG, "RESULT passes=" + passes.size() + " " + passes);
        Log.i(TAG, "RESULT failures=" + failures.size() + " " + failures);
        assertTrue("FAILURES: " + failures, failures.isEmpty());
    }
}
