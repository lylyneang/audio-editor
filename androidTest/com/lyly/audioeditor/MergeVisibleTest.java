package com.lyly.audioeditor;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import androidx.test.core.app.ActivityScenario;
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
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** v1.29 (Lyly: "Merge ពេលជ្រើស សម្លេងរួច បង្ហាញអោយឃើញផង"):
 *  after picking audio in Merge, the selected file names and
 *  count must be clearly visible, in order, and update on
 *  reorder/remove. Two real WAV files with distinctive names
 *  are put into the Merge slots (the system picker itself is
 *  not automated), then the real Merge screen is opened and
 *  read back through the UI + screenshots. */
@RunWith(AndroidJUnit4.class)
public class MergeVisibleTest {

    private static final String TAG = "MergeVisible";
    private static final String NAME1 = "MergeSongOne.wav";
    private static final String NAME2 =
            "MergeSongTwo-LongNameVisibility.wav";
    private UiDevice device;
    private File shots;

    @Before
    public void seed() {
        Context ctx = ApplicationProvider.getApplicationContext();
        long until = System.currentTimeMillis() + 24L * 3600 * 1000;
        ctx.getSharedPreferences("audio_editor",
                Context.MODE_PRIVATE).edit()
                .putString("acct_email", "test@example.com")
                .putString("acct_hash", "seeded")
                .putBoolean("acct_logged_in", true)
                .putBoolean("sec_warn_shown", true)
                .putBoolean("sec_cert_warn_shown", true)
                .putString("server_linked", "test@example.com")
                .putLong("server_prompt_ms",
                        System.currentTimeMillis())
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
    }

    private void shot(String name) {
        try {
            device.waitForIdle(600);
            File f = new File(shots, name + ".png");
            boolean ok = device.takeScreenshot(f);
            Log.i(TAG, "SHOT " + name + " ok=" + ok + " bytes="
                    + (f.exists() ? f.length() : -1));
        } catch (Throwable t) {
            Log.i(TAG, "SHOT " + name + " failed " + t);
        }
    }

    /** Minimal valid 1-second silent WAV (44.1kHz mono 16-bit). */
    private File makeWav(String name) throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        File f = new File(ctx.getExternalFilesDir(null), name);
        int rate = 44100, data = rate * 2;
        FileOutputStream o = new FileOutputStream(f);
        o.write(new byte[]{'R','I','F','F'});
        writeIntLE(o, 36 + data);
        o.write(new byte[]{'W','A','V','E','f','m','t',' '});
        writeIntLE(o, 16); writeShortLE(o, 1); writeShortLE(o, 1);
        writeIntLE(o, rate); writeIntLE(o, rate * 2);
        writeShortLE(o, 2); writeShortLE(o, 16);
        o.write(new byte[]{'d','a','t','a'});
        writeIntLE(o, data);
        o.write(new byte[data]);
        o.close();
        return f;
    }

    private void writeIntLE(FileOutputStream o, int v)
            throws Exception {
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF);
        o.write((v >> 16) & 0xFF); o.write((v >> 24) & 0xFF);
    }

    private void writeShortLE(FileOutputStream o, int v)
            throws Exception {
        o.write(v & 0xFF); o.write((v >> 8) & 0xFF);
    }

    @Test
    @SuppressWarnings("unchecked")
    public void mergeShowsSelectedFiles() throws Exception {
        final File f1 = makeWav(NAME1);
        final File f2 = makeWav(NAME2);
        ActivityScenario<MainActivity> sc =
                ActivityScenario.launch(MainActivity.class);
        device.wait(Until.findObject(By.desc("Merge")), 25000);
        sc.onActivity(a -> {
            try {
                Field tf = MainActivity.class
                        .getDeclaredField("toolFiles");
                tf.setAccessible(true);
                ToolFiles<Uri> toolFiles =
                        (ToolFiles<Uri>) tf.get(a);
                List<Uri> slots = toolFiles.slotsFor("merge");
                slots.clear();
                slots.add(Uri.fromFile(f1));
                slots.add(Uri.fromFile(f2));
                Method open = MainActivity.class.getDeclaredMethod(
                        "openTool", String.class, boolean.class);
                open.setAccessible(true);
                open.invoke(a, "merge", true);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        });

        UiObject2 n1 = device.wait(
                Until.findObject(By.textContains(NAME1)), 15000);
        UiObject2 n2 = device.wait(
                Until.findObject(By.textContains(NAME2)), 15000);
        UiObject2 count = device.wait(Until.findObject(
                By.textContains("Selected: 2")), 5000);
        shot("merge_selected");
        Log.i(TAG, "VISIBLE name1=" + (n1 != null)
                + " name2=" + (n2 != null)
                + " count2=" + (count != null));
        assertNotNull("Merge: first selected name not visible", n1);
        assertNotNull("Merge: second selected name not visible", n2);
        assertNotNull("Merge: count 'Selected: 2' not visible",
                count);
        int top1 = n1.getVisibleBounds().top;
        int top2 = n2.getVisibleBounds().top;
        Log.i(TAG, "ORDER top1=" + top1 + " top2=" + top2
                + " width1=" + n1.getVisibleBounds().width()
                + " screenW=" + device.getDisplayWidth());
        assertTrue("Merge: names not in order (1 above 2)",
                top1 < top2);
        assertTrue("Merge: name line not wide/full-width",
                n1.getVisibleBounds().width()
                        > device.getDisplayWidth() / 2);

        // Reorder: first row's down button swaps the order.
        List<UiObject2> downs =
                device.findObjects(By.text("DOWN"));
        assertTrue("Merge: down buttons missing",
                downs.size() >= 2);
        downs.get(0).click();
        device.waitForIdle(1500);
        UiObject2 m1 = device.wait(
                Until.findObject(By.textContains(NAME1)), 10000);
        UiObject2 m2 = device.wait(
                Until.findObject(By.textContains(NAME2)), 10000);
        shot("merge_reordered");
        assertNotNull(m1); assertNotNull(m2);
        Log.i(TAG, "REORDER top1=" + m1.getVisibleBounds().top
                + " top2=" + m2.getVisibleBounds().top);
        assertTrue("Merge: reorder did not swap visible order",
                m2.getVisibleBounds().top
                        < m1.getVisibleBounds().top);

        // Remove: X on the first row (now NAME2) -> count 1,
        // NAME2 gone, NAME1 still visible.
        List<UiObject2> xs =
                device.findObjects(By.text("X"));
        assertTrue("Merge: remove buttons missing", xs.size() >= 2);
        xs.get(0).click();
        device.waitForIdle(1500);
        UiObject2 count1 = device.wait(Until.findObject(
                By.textContains("Selected: 1")), 10000);
        shot("merge_removed");
        Log.i(TAG, "REMOVE count1=" + (count1 != null)
                + " name2Gone=" + (device.findObject(
                        By.textContains(NAME2)) == null)
                + " name1Still=" + (device.findObject(
                        By.textContains(NAME1)) != null));
        assertNotNull("Merge: count did not update to 1", count1);
        assertNull("Merge: removed name still visible",
                device.findObject(By.textContains(NAME2)));
        assertNotNull("Merge: remaining name not visible",
                device.findObject(By.textContains(NAME1)));
        sc.close();
    }
}
