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
}
