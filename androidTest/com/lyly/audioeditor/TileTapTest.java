package com.lyly.audioeditor;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Before;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Real coordinate tap on a home tile must open the work
 * screen. Regression test for v1.17-v1.19 "work screens
 * won't open" on Vivo Y21 (Android 11 / API 30): JVM tests
 * never executed MainActivity, so dead tiles shipped.
 * UiAutomator taps through real touch dispatch, so an
 * invisible overlay eating touches also fails this test.
 */
@RunWith(AndroidJUnit4.class)
public class TileTapTest {

    private UiDevice device;

    @Before
    public void seedAccountAndLaunch() {
        Context ctx = ApplicationProvider.getApplicationContext();
        SharedPreferences p = ctx.getSharedPreferences(
                "audio_editor", Context.MODE_PRIVATE);
        p.edit()
                .putString("acct_email", "test@example.com")
                .putString("acct_hash", "seeded")
                .putBoolean("acct_logged_in", true)
                .putBoolean("sec_warn_shown", true)
                .putBoolean("sec_cert_warn_shown", true)
                .putString("server_linked", "test@example.com")
                .putLong("server_prompt_ms",
                        System.currentTimeMillis())
                .putInt("app_language", 1) // English labels
                .commit();
        device = UiDevice.getInstance(
                InstrumentationRegistry.getInstrumentation());
        android.content.Intent i = new android.content.Intent(
                ctx, MainActivity.class);
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        ctx.startActivity(i);
    }

    @Test
    public void tapTrimTileOpensWorkScreen() {
        UiObject2 tile = device.wait(
                Until.findObject(By.desc("Trim")), 20000);
        assertNotNull("Trim tile not found on home", tile);
        tile.click();
        // Work screen: Trim tile gone, back button present.
        boolean opened = device.wait(
                Until.gone(By.desc("Trim")), 10000);
        assertTrue("Work screen did not open after tile tap",
                opened);
        // Work screen proof: Save MP3/WAV buttons or title.
        UiObject2 proof = device.wait(
                Until.findObject(By.text("MP3")), 5000);
        if (proof == null) {
            proof = device.findObject(By.textContains("Trim"));
        }
        assertNotNull("Work screen content not found", proof);
    }

    @Test
    public void settingsShowsEmailVerificationActions() {
        // v1.24: seeded local account (no server user) must
        // show unverified status + RESEND + CHECK AGAIN in
        // Settings, and the app must NOT be locked: home
        // tiles still open (covered by the tile test).
        UiObject2 tile = device.wait(
                Until.findObject(By.desc("Trim")), 20000);
        assertNotNull("Home did not open", tile);
        UiObject2 settings = device.findObject(By.desc("Settings"));
        assertNotNull("Settings button not found", settings);
        settings.click();
        UiObject2 status = null;
        for (int i = 0; i < 8 && status == null; i++) {
            status = device.findObject(
                    By.desc("Email not verified yet"));
            if (status == null) {
                device.swipe(device.getDisplayWidth() / 2,
                        device.getDisplayHeight() * 3 / 4,
                        device.getDisplayWidth() / 2,
                        device.getDisplayHeight() / 4, 20);
                device.waitForIdle(800);
            }
        }
        assertNotNull("Unverified status not shown in Settings",
                status);
        assertNotNull("RESEND button missing",
                device.findObject(
                        By.desc("Resend verification email")));
        assertNotNull("CHECK AGAIN button missing",
                device.findObject(By.desc("Check again")));
        // CHECK AGAIN with no server user explains, no crash,
        // no lock: still on Settings afterwards.
        device.findObject(By.desc("Check again")).click();
        device.waitForIdle(1000);
        assertNotNull("Settings lost after Check again",
                device.findObject(
                        By.desc("Email not verified yet")));
    }

    @Test
    public void bannerTestAdLoads() {
        // v1.22: banner never showed. Google TEST banner must
        // actually load on the emulator (online, Free user).
        UiObject2 tile = device.wait(
                Until.findObject(By.desc("Trim")), 20000);
        assertNotNull("Home did not open", tile);
        UiObject2 ad = device.wait(
                Until.findObject(By.textContains("Test")), 90000);
        if (ad == null) {
            ad = device.findObject(By.descContains("Test"));
        }
        assertNotNull("Test banner did not load/show", ad);
    }

    @Test
    public void mergePickButtonVisibleAndOpensPicker() {
        UiObject2 tile = device.wait(
                Until.findObject(By.desc("Merge")), 20000);
        assertNotNull("Merge tile not found on home", tile);
        // Merge tile can sit below the fold: scroll it fully
        // into view before tapping (off-screen centre tap
        // silently does nothing).
        for (int i = 0; i < 5; i++) {
            android.graphics.Rect b = tile.getVisibleBounds();
            if (b.top >= 0 && b.bottom <= device.getDisplayHeight()) break;
            device.swipe(device.getDisplayWidth() / 2,
                    device.getDisplayHeight() * 3 / 4,
                    device.getDisplayWidth() / 2,
                    device.getDisplayHeight() / 4, 20);
            device.waitForIdle(1000);
            tile = device.findObject(By.desc("Merge"));
            assertNotNull("Merge tile lost while scrolling", tile);
        }
        tile.click();
        // v1.21 regression: Merge pick buttons shipped with
        // empty text (invisible). Two visible Choose buttons
        // must exist, and tapping one must open the picker.
        UiObject2 choose = device.wait(
                Until.findObject(By.desc("Select file 1")), 10000);
        assertNotNull("Merge Choose button not visible", choose);
        // v1.29: pick button is single-line, so its text
        // renders as "Choose" (not ALL CAPS); count by desc.
        assertNotNull("Second Merge pick button missing",
                device.findObject(By.desc("Select file 2")));
        assertNotNull("Merge Choose text not visible",
                device.findObject(By.text("Choose")));
        UiObject2 btn = device.findObject(By.text("Choose"));
        btn.click();
        // Picker/chooser leaves our package (DocumentsUI or
        // the system chooser); either proves the tap worked.
        boolean picker = false;
        for (int i = 0; i < 20 && !picker; i++) {
            String pkg = device.getCurrentPackageName();
            picker = pkg != null
                    && !"com.lyly.audioeditor".equals(pkg);
            if (!picker) device.waitForIdle(500);
        }
        assertTrue("File picker did not open from Merge", picker);
        device.pressBack();
    }

    @Test
    public void saveShowsProgressThenDoneAndBackWorks() {
        // Seed PRO 24h (guard-required v2 HMAC + clock
        // high-water mark) so Save runs immediately
        // with no ads, like a paid/PRO user.
        Context ctx = ApplicationProvider.getApplicationContext();
        long nowMs = System.currentTimeMillis();
        long until = nowMs + 24L * 3600 * 1000;
        long elapsed = android.os.SystemClock.elapsedRealtime();
        long boot = android.provider.Settings.Global.getInt(
                ctx.getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, -1);
        ctx.getSharedPreferences("audio_editor", Context.MODE_PRIVATE)
                .edit()
                .putLong("pro_until_ms", until)
                .putString("pro_hmac",
                        Security.proTagV2(until, "test@example.com"))
                .putLong("pro_clock_hwm_ms", nowMs)
                .putLong("pro_clock_elapsed_ms", elapsed)
                .putLong("pro_clock_boot", boot)
                .putString("pro_clock_hmac",
                        Security.clockTag(nowMs, elapsed, boot))
                .commit();
        UiObject2 tile = device.wait(
                Until.findObject(By.desc("Trim")), 20000);
        assertNotNull("Home did not open", tile);
        tile = null;
        for (int i = 0; i < 8 && tile == null; i++) {
            tile = device.findObject(By.desc("Speech to Text"));
            if (tile == null) {
                device.swipe(device.getDisplayWidth() / 2,
                        device.getDisplayHeight() * 3 / 4,
                        device.getDisplayWidth() / 2,
                        device.getDisplayHeight() / 4, 20);
                device.waitForIdle(800);
            }
        }
        assertNotNull("Speech to Text tile not found", tile);
        for (int i = 0; i < 6; i++) {
            android.graphics.Rect b = tile.getVisibleBounds();
            if (b.top >= 0 && b.bottom <= device.getDisplayHeight()) break;
            device.swipe(device.getDisplayWidth() / 2,
                    device.getDisplayHeight() * 3 / 4,
                    device.getDisplayWidth() / 2,
                    device.getDisplayHeight() / 4, 20);
            device.waitForIdle(1000);
            tile = device.findObject(By.desc("Speech to Text"));
            assertNotNull("STT tile lost while scrolling", tile);
        }
        UiObject2 field = null;
        for (int attempt = 0; attempt < 3 && field == null; attempt++) {
            try { tile.click(); } catch (RuntimeException stale) {
                // Screen may already have opened.
                field = device.wait(Until.findObject(
                        By.clazz("android.widget.EditText")), 8000);
                break;
            }
            field = device.wait(Until.findObject(
                    By.clazz("android.widget.EditText")), 8000);
            if (field == null) {
                // Tap may have landed on nav/banner edge:
                // scroll a little and re-find the tile.
                device.swipe(device.getDisplayWidth() / 2,
                        device.getDisplayHeight() * 3 / 4,
                        device.getDisplayWidth() / 2,
                        device.getDisplayHeight() / 2, 20);
                device.waitForIdle(800);
                UiObject2 again = device.findObject(
                        By.desc("Speech to Text"));
                if (again != null) tile = again;
            }
        }
        assertNotNull("STT text field not found", field);
        // Result field is the tall one; type into every empty
        // field is wrong (name field), so pick by hint text.
        UiObject2 result = device.findObject(
                By.textContains("Text will appear"));
        if (result == null) result = field;
        result.click();
        result.setText("hello save progress");
        device.pressBack(); // close keyboard
        UiObject2 save = null;
        for (int i = 0; i < 6 && save == null; i++) {
            save = device.findObject(By.textContains("SAVE AS TEXT"));
            if (save == null) {
                save = device.findObject(
                        By.textContains("Save as text"));
            }
            if (save == null) {
                device.swipe(device.getDisplayWidth() / 2,
                        device.getDisplayHeight() * 3 / 4,
                        device.getDisplayWidth() / 2,
                        device.getDisplayHeight() / 4, 20);
                device.waitForIdle(800);
            }
        }
        assertNotNull("Save as text button not found", save);
        save.click();
        // Save progress shows, then the finished panel replaces
        // it: title Saved, finished .txt file below, Exit button.
        UiObject2 done = device.wait(
                Until.findObject(By.text("Saved")), 20000);
        assertNotNull("Saved panel did not show", done);
        UiObject2 fileRow = device.findObject(
                By.textContains(".txt"));
        if (fileRow == null) {
            fileRow = device.findObject(By.textContains(".TXT"));
        }
        assertNotNull("Finished file not listed on saved panel",
                fileRow);
        assertTrue("Save progress still showing after done",
                device.findObject(By.desc("Save progress")) == null);
        UiObject2 exit = device.findObject(By.textContains("EXIT"));
        if (exit == null) exit = device.findObject(
                By.textContains("Exit"));
        assertNotNull("Exit button missing on saved panel", exit);
        exit.click();
        device.waitForIdle(1000);
        boolean home = false;
        for (int i = 0; i < 8 && !home; i++) {
            home = device.findObject(By.desc("Trim")) != null;
            if (!home) {
                // Home keeps its scroll position: scroll up.
                device.swipe(device.getDisplayWidth() / 2,
                        device.getDisplayHeight() / 4,
                        device.getDisplayWidth() / 2,
                        device.getDisplayHeight() * 3 / 4, 20);
                device.waitForIdle(800);
            }
        }
        assertTrue("Exit did not leave to home", home);
    }

    @Test
    public void cachedServerSessionProGrantOpensMastering() {
        // v1.25 login-once/offline + hardening: seed ONLY a
        // cached server session (no local password record),
        // cached verified email and a cached Server PRO
        // grant (legacy domain-separated HMAC: relaunch
        // must migrate it to the clock-guarded v2 tag).
        // Relaunch must enter
        // home with no re-login, show PRO ON, and the PRO
        // Sound Mastering work screen must open.
        Context ctx = ApplicationProvider.getApplicationContext();
        long until = System.currentTimeMillis()
                + 24L * 3600 * 1000;
        ctx.getSharedPreferences("audio_editor",
                Context.MODE_PRIVATE).edit()
                .remove("acct_hash")
                .putString("acct_email", "test@example.com")
                .putBoolean("acct_logged_in", true)
                .putString("server_email", "test@example.com")
                .putString("server_linked", "test@example.com")
                .putBoolean("server_logged_in", true)
                .putBoolean("email_verified", true)
                .putString("email_verified_email",
                        "test@example.com")
                .putString("server_pro_email",
                        "test@example.com")
                .putLong("server_pro_until_ms", until)
                .putString("server_pro_hmac",
                        Security.serverProTag(until,
                                "test@example.com"))
                .commit();
        android.content.Intent i = new android.content.Intent(
                ctx, MainActivity.class);
        i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                | android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK);
        ctx.startActivity(i);
        UiObject2 tile = device.wait(
                Until.findObject(By.desc("Trim")), 20000);
        assertNotNull("Cached session did not enter home", tile);
        assertNotNull("Cached Server PRO not active (PRO ON)",
                device.wait(Until.findObject(
                        By.text("PRO ON")), 10000));
        UiObject2 sm = null;
        for (int n = 0; n < 8 && sm == null; n++) {
            sm = device.findObject(By.desc("Sound Mastering"));
            if (sm == null) {
                device.swipe(device.getDisplayWidth() / 2,
                        device.getDisplayHeight() * 3 / 4,
                        device.getDisplayWidth() / 2,
                        device.getDisplayHeight() / 4, 20);
                device.waitForIdle(800);
            }
        }
        assertNotNull("Sound Mastering tile not found", sm);
        sm.click();
        boolean opened = device.wait(
                Until.gone(By.desc("Sound Mastering")), 10000);
        assertTrue("Sound Mastering did not open for cached PRO",
                opened);
    }

    @Test
    public void homeTilesVisibleNotEmpty() {
        // v1.26 regression: v1.25 home showed empty on Vivo
        // (title + CREATE/OUTPUTS only, no tiles).
        String[] tiles = {"Trim", "Merge", "Mix", "Insert",
                "Equalizer", "Recorder"};
        for (String t : tiles) {
            UiObject2 tile = device.wait(
                    Until.findObject(By.desc(t)), 5000);
            for (int i = 0; i < 6 && tile == null; i++) {
                device.swipe(device.getDisplayWidth() / 2,
                        device.getDisplayHeight() * 3 / 4,
                        device.getDisplayWidth() / 2,
                        device.getDisplayHeight() / 4, 20);
                device.waitForIdle(800);
                tile = device.findObject(By.desc(t));
            }
            assertNotNull("Home tile missing: " + t, tile);
            android.graphics.Rect b = tile.getVisibleBounds();
            assertTrue("Home tile not visible: " + t,
                    b.width() > 0 && b.height() > 0);
        }
        // Screenshot proof for the parent report.
        try {
            java.io.File f = new java.io.File(
                    "/sdcard/home-emulator.png");
            device.takeScreenshot(f);
        } catch (Exception ignored) { }
    }
}
