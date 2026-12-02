package com.autopost.fb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.FixMethodOrder;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.MethodSorters;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Runs the real poster on an emulator against the fake Facebook app (module :fakefb),
 * which has the same package name, buttons, upload notification and earnings screen.
 */
@RunWith(AndroidJUnit4.class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
public class EmulatorTest {

    private static final Uri FAKE = Uri.parse("content://com.facebook.katana.fakerecords");

    private static Instrumentation instr() {
        return InstrumentationRegistry.getInstrumentation();
    }

    private static Context ctx() {
        return instr().getTargetContext();
    }

    private static String shell(String cmd) throws Exception {
        UiAutomation ua = instr().getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        ParcelFileDescriptor pfd = ua.executeShellCommand(cmd);
        StringBuilder sb = new StringBuilder();
        try (FileInputStream in = new ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) > 0) sb.append(new String(buf, 0, n));
        }
        return sb.toString();
    }

    private static String logs() {
        StringBuilder sb = new StringBuilder("\n--- app log ---\n");
        List<String> l = PostService.logs();
        for (int i = Math.max(0, l.size() - 40); i < l.size(); i++) sb.append(l.get(i)).append('\n');
        return sb.toString();
    }

    @BeforeClass
    public static void turnOnServices() throws Exception {
        String pkg = ctx().getPackageName();
        shell("settings put secure enabled_accessibility_services " + pkg + "/" + PostService.class.getName());
        shell("settings put secure accessibility_enabled 1");
        shell("cmd notification allow_listener " + pkg + "/" + UploadWatcher.class.getName());
        shell("svc power stayon true");
        shell("input keyevent KEYCODE_WAKEUP");
        shell("wm dismiss-keyguard");
        long end = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < end && !(PostService.isConnected() && UploadWatcher.isConnected())) {
            Thread.sleep(500);
        }
        assertTrue("Accessibility service did not start" + logs(), PostService.isConnected());
        assertTrue("Notification watcher did not start" + logs(), UploadWatcher.isConnected());
    }

    @Before
    public void reset() throws Exception {
        waitIdle(120_000);
        ctx().getContentResolver().delete(FAKE, null, null);
        ctx().getSharedPreferences("fb_stats", Context.MODE_PRIVATE).edit().clear().commit();
        Store.Settings s = new Store.Settings();
        s.postToTimeline = true;
        s.groups = "";
        s.minDelaySec = 5;
        s.maxDelaySec = 5;
        s.rounds = 1;
        Store.saveSettings(ctx(), s);
        shell("input keyevent KEYCODE_HOME");
        Thread.sleep(1000);
    }

    // ---------- helpers ----------

    private static void waitIdle(long ms) throws Exception {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            PostService s = PostService.get();
            if (s == null || !s.isRunning()) return;
            Thread.sleep(500);
        }
        fail("Job did not finish in " + ms / 1000 + "s" + logs());
    }

    private static void run(List<Store.Post> posts, Store.Settings s, long timeoutMs) throws Exception {
        instr().runOnMainSync(() -> PostService.get().startJob(posts, s));
        Thread.sleep(1000);
        waitIdle(timeoutMs);
    }

    private static Store.Post post(String text) {
        Store.Post p = new Store.Post();
        p.text = text;
        return p;
    }

    private static List<Store.Post> list(Store.Post p) {
        List<Store.Post> l = new ArrayList<>();
        l.add(p);
        return l;
    }

    private static JSONObject fakeState() throws Exception {
        try (Cursor c = ctx().getContentResolver().query(FAKE, null, null, null, null)) {
            assertNotNull("Fake Facebook app is not installed", c);
            c.moveToFirst();
            JSONObject o = new JSONObject();
            o.put("posts", new JSONArray(c.getString(0)));
            o.put("upload", c.getString(1));
            o.put("retries", c.getInt(2));
            return o;
        }
    }

    private static JSONArray fakePosts() throws Exception {
        return fakeState().getJSONArray("posts");
    }

    private static File makeImage() throws Exception {
        File dir = new File(ctx().getFilesDir(), "images");
        dir.mkdirs();
        File f = new File(dir, "test-photo.png");
        Bitmap b = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        b.eraseColor(Color.BLUE);
        try (FileOutputStream os = new FileOutputStream(f)) {
            b.compress(Bitmap.CompressFormat.PNG, 100, os);
        }
        return f;
    }

    // ---------- tests ----------

    @Test
    public void t1_screensOpenWithoutCrashing() {
        for (Class<?> cls : new Class<?>[]{DashboardActivity.class, MainActivity.class}) {
            Intent i = new Intent(ctx(), cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            Activity a = instr().startActivitySync(i);
            instr().waitForIdleSync();
            assertNotNull(a);
            a.finish();
        }
    }

    @Test
    public void t2_textPostToTimeline() throws Exception {
        String text = "Hello from the emulator test " + System.currentTimeMillis();
        run(list(post(text)), Store.loadSettings(ctx()), 90_000);

        JSONArray posts = fakePosts();
        assertEquals("Expected exactly one post" + logs(), 1, posts.length());
        assertEquals(text, posts.getJSONObject(0).getString("text"));
        assertEquals("timeline", posts.getJSONObject(0).getString("target"));
        assertEquals(1, Stats.okToday(ctx()));
    }

    @Test
    public void t3_photoPostFollowsUploadNotification() throws Exception {
        Store.Post p = post("Photo caption test");
        p.imagePath = makeImage().getAbsolutePath();
        run(list(p), Store.loadSettings(ctx()), 150_000);

        JSONObject state = fakeState();
        JSONObject rec = state.getJSONArray("posts").getJSONObject(0);
        assertEquals("Photo caption test", rec.getString("text"));
        assertTrue("Facebook could not read the attached photo" + logs(), rec.getLong("bytes") > 0);
        assertEquals("image/png", rec.getString("mime"));
        assertEquals("done", state.getString("upload"));
        JSONObject last = Stats.recent(ctx()).getJSONObject(0);
        assertTrue(last.optBoolean("ok"));
        assertEquals("Post was not confirmed by the upload notification" + logs(),
                "upload confirmed", last.optString("note"));
    }

    @Test
    public void t4_failedUploadIsRetried() throws Exception {
        Store.Post p = post("Caption FAIL_ONCE");
        p.imagePath = makeImage().getAbsolutePath();
        run(list(p), Store.loadSettings(ctx()), 180_000);

        JSONObject state = fakeState();
        assertEquals("Retry button was not pressed" + logs(), 1, state.getInt("retries"));
        assertEquals("done", state.getString("upload"));
        assertEquals("upload confirmed", Stats.recent(ctx()).getJSONObject(0).optString("note"));
    }

    @Test
    public void t5_textPostToGroup() throws Exception {
        Store.Settings s = Store.loadSettings(ctx());
        s.postToTimeline = false;
        s.groups = "98765";
        Store.saveSettings(ctx(), s);
        run(list(post("Hello group")), s, 90_000);

        JSONArray posts = fakePosts();
        assertEquals("Expected one group post" + logs(), 1, posts.length());
        assertEquals("group:98765", posts.getJSONObject(0).getString("target"));
        assertEquals("Hello group", posts.getJSONObject(0).getString("text"));
    }

    @Test
    public void t6_twoPostsInOneRun() throws Exception {
        List<Store.Post> two = new ArrayList<>();
        two.add(post("First of two"));
        two.add(post("Second of two"));
        run(two, Store.loadSettings(ctx()), 150_000);
        JSONArray posts = fakePosts();
        assertEquals(logs(), 2, posts.length());
        assertEquals("First of two", posts.getJSONObject(0).getString("text"));
        assertEquals("Second of two", posts.getJSONObject(1).getString("text"));
    }

    @Test
    public void t7_readsEarnings() throws Exception {
        ctx().getSharedPreferences("fb_stats", Context.MODE_PRIVATE).edit().clear().commit();
        instr().runOnMainSync(() -> PostService.get().refreshEarnings());
        Thread.sleep(1000);
        waitIdle(90_000);
        Stats.Earning e = Stats.lastEarning(ctx());
        assertNotNull("No earnings were read" + logs(), e);
        assertEquals("$12.34", e.text);
        assertEquals(12.34, e.value, 1e-9);
        assertTrue(e.label, e.label.startsWith("Approximate earnings"));
    }

    @Test
    public void t8_scheduleTimes() {
        Library.Config k = new Library.Config();
        k.times = "00:00, 23:59";
        assertNotNull(Scheduler.nextSlot(k));
        k.times = "nonsense";
        assertEquals(null, Scheduler.nextSlot(k));
    }
}
