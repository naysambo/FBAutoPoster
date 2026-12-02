package com.autopost.fb;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Path;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * Drives the Facebook app through Android's accessibility API:
 * opens the composer, types the text, and taps Post — the same taps a person would make.
 */
public class PostService extends AccessibilityService {

    public static final String FB = "com.facebook.katana";

    public interface Listener {
        void onLog(String line);
        void onStateChanged(boolean running);
    }

    private static PostService instance;
    private static Listener listener;
    private static final List<String> logLines = new ArrayList<>();

    public static boolean isConnected() {
        return instance != null;
    }

    public static PostService get() {
        return instance;
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static synchronized List<String> logs() {
        return new ArrayList<>(logLines);
    }

    // ---------- job model ----------

    private static class Task {
        Store.Post post;
        String groupLink; // null = your own timeline
        String label;
        boolean earnings; // a "read my earnings" task instead of a post
    }

    private enum Step { IDLE, OPENING, FIND_COMPOSER, TYPING, PRESS_POST, CONFIRM, UPLOADING, EARN_READ, WAITING }

    private static final int CLEAN_NOW = 0, CLEAN_LATER = 1, CLEAN_NONE = 2;
    private static final long NO_UPLOAD_GRACE_MS = 60_000;          // no upload notification → assume posted
    private static final long UPLOAD_MAX_MS = 45 * 60 * 1000L;      // give up waiting after this

    private static final long TICK_MS = 1500;
    private static final long STEP_TIMEOUT_MS = 35_000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final List<Task> queue = new ArrayList<>();
    private Store.Settings settings;
    private int index = 0;
    private int done = 0, failed = 0;
    private boolean running = false;

    private Step step = Step.IDLE;
    private long stepStarted = 0;
    private long nextActionAt = 0;
    private boolean composerClicked = false;
    private boolean usedShareIntent = false;
    private int typeAttempts = 0;
    private int nextClicks = 0;
    private long postTappedAt = 0;
    private boolean retriedUpload = false;
    private int lastLoggedPercent = -1;
    private boolean loggedWaitUpload = false;
    private final java.util.Set<String> earnClicked = new java.util.HashSet<>();
    private long lastPassiveScan = 0;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                tick();
            } catch (Exception e) {
                log("Error: " + e.getMessage());
            }
            handler.postDelayed(this, TICK_MS);
        }
    };

    // ---------- service lifecycle ----------

    @Override
    protected void onServiceConnected() {
        instance = this;
        log("Accessibility service connected");
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Posting is driven by the timer in tick(). Here we only notice earnings
        // whenever a Facebook screen showing them is open (also when you open it yourself).
        long now = System.currentTimeMillis();
        if (now - lastPassiveScan < 3000) return;
        if (running && step != Step.WAITING && step != Step.UPLOADING) return;
        lastPassiveScan = now;
        try {
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root == null || root.getPackageName() == null || !FB.contentEquals(root.getPackageName())) return;
            captureEarnings(root, true);
        } catch (Exception ignored) {
        }
    }

    /** Saves the earnings amount if the screen shows one. Returns true if found. */
    private boolean captureEarnings(AccessibilityNodeInfo root, boolean passive) {
        List<String> texts = new ArrayList<>();
        collectTexts(root, texts);
        if (passive && !Stats.looksLikeDashboard(texts)) return false;
        Stats.Earning e = Stats.findEarning(texts);
        if (e == null) return false;
        if (Stats.saveEarning(this, e)) log("💰 Earnings: " + e.text + " (" + e.label + ")");
        Stats.setLastEarningCheck(this);
        return true;
    }

    private void collectTexts(AccessibilityNodeInfo n, List<String> out) {
        if (n == null) return;
        if (n.getText() != null && n.getText().length() > 0) out.add(n.getText().toString());
        if (n.getContentDescription() != null && n.getContentDescription().length() > 0) {
            out.add(n.getContentDescription().toString());
        }
        for (int i = 0; i < n.getChildCount(); i++) collectTexts(n.getChild(i), out);
    }

    /** Opens Facebook's earnings screen and reads the amount (runs after any posts in progress). */
    public void refreshEarnings() {
        for (int i = index; i < queue.size() && running; i++) if (queue.get(i).earnings) return;
        Task t = new Task();
        t.earnings = true;
        t.label = "Check earnings";
        t.post = new Store.Post();
        List<Task> one = new ArrayList<>();
        one.add(t);
        enqueueTasks(one, Store.loadSettings(this), "earnings check");
    }

    /** One line describing what the service is doing, for the dashboard. */
    public String status() {
        if (!running) return "Idle";
        long now = System.currentTimeMillis();
        String left = " · " + Math.max(0, queue.size() - index) + " left in queue";
        if (step == Step.WAITING) {
            if (index >= queue.size()) return "Finishing…";
            long s = Math.max(0, (nextActionAt - now) / 1000);
            return "Next: " + queue.get(index).label + " in " + s + "s" + left;
        }
        if (index >= queue.size()) return "Working…";
        String what;
        switch (step) {
            case OPENING: what = "opening Facebook"; break;
            case FIND_COMPOSER: what = "opening the composer"; break;
            case TYPING: what = "typing the caption"; break;
            case PRESS_POST: what = "tapping Post"; break;
            case CONFIRM: what = "checking it was posted"; break;
            case UPLOADING: what = "waiting for the upload to finish"; break;
            case EARN_READ: what = "reading earnings"; break;
            default: what = step.name().toLowerCase(Locale.ROOT);
        }
        return current().label + " — " + what + left;
    }

    @Override
    public void onInterrupt() {
    }

    @Override
    public void onDestroy() {
        stopJob("service stopped");
        instance = null;
        super.onDestroy();
    }

    // ---------- public control ----------

    public boolean isRunning() {
        return running;
    }

    public void startJob(List<Store.Post> posts, Store.Settings s) {
        enqueue(posts, s, "manual");
    }

    /** Adds posts to the queue; starts right away if idle, otherwise they run after the current ones. */
    public void enqueue(List<Store.Post> posts, Store.Settings s, String source) {
        enqueueTasks(buildTasks(posts, s), s, source);
    }

    private void enqueueTasks(List<Task> added, Store.Settings s, String source) {
        if (added.isEmpty()) {
            log("Nothing to post (" + source + "): check posts, timeline and groups.");
            return;
        }
        if (running) {
            queue.addAll(added);
            log("Added " + added.size() + " post(s) from " + source + " to the queue");
            return;
        }
        settings = s;
        queue.clear();
        queue.addAll(added);
        index = 0;
        done = 0;
        failed = 0;
        running = true;
        wakeUp();
        notifyState();
        log("Started (" + source + "): " + queue.size() + " post(s) queued");
        setStep(Step.WAITING);
        nextActionAt = System.currentTimeMillis() + 3000; // give the screen time to turn on
        handler.postDelayed(ticker, TICK_MS);
    }

    private List<Task> buildTasks(List<Store.Post> posts, Store.Settings s) {
        List<Task> queue = new ArrayList<>();
        List<String> groups = Store.groupLinks(s.groups);
        int rounds = Math.max(1, s.rounds);
        for (int r = 0; r < rounds; r++) {
            for (int i = 0; i < posts.size(); i++) {
                Store.Post p = posts.get(i);
                if (p.text.trim().isEmpty() && !p.hasMedia()) continue;
                String name = p.mediaName.isEmpty() ? "Post " + (i + 1) : p.mediaName;
                if (s.postToTimeline) {
                    Task t = new Task();
                    t.post = p;
                    t.label = name + " → timeline";
                    queue.add(t);
                }
                for (String g : groups) {
                    Task t = new Task();
                    t.post = p;
                    t.groupLink = g;
                    t.label = name + " → " + shortGroup(g);
                    queue.add(t);
                }
            }
        }
        return queue;
    }

    // ---------- keep the screen on while posting ----------

    private android.os.PowerManager.WakeLock wakeLock;

    @SuppressWarnings("deprecation")
    private void wakeUp() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            if (wakeLock == null) {
                wakeLock = pm.newWakeLock(android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                        | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP, "fbautoposter:post");
                wakeLock.setReferenceCounted(false);
            }
            wakeLock.acquire(6 * 60 * 60 * 1000L);
            if (!pm.isInteractive() || isLocked()) {
                Intent w = new Intent(this, WakeActivity.class);
                w.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                startActivity(w);
            }
        } catch (Exception e) {
            log("Could not wake the screen: " + e.getMessage());
        }
    }

    private boolean isLocked() {
        android.app.KeyguardManager km = (android.app.KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isKeyguardLocked();
    }

    private void releaseWake() {
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        } catch (Exception ignored) {
        }
    }

    public void stopJob(String why) {
        if (!running) return;
        running = false;
        handler.removeCallbacksAndMessages(null);
        step = Step.IDLE;
        releaseWake();
        if (why.equals("all done")) {
            // Keep a separate timer for pending moves/deletes after the job ends.
            MAIN.postDelayed(() -> Library.runCleanup(getApplicationContext(), false), 16 * 60 * 1000L);
        }
        log("Stopped (" + why + "). Done " + done + ", failed " + failed);
        notifyState();
    }

    // ---------- the state machine ----------

    private void setStep(Step s) {
        step = s;
        stepStarted = System.currentTimeMillis();
    }

    private Task current() {
        return queue.get(index);
    }

    private void beginTask() {
        Task t = current();
        log("▶ " + t.label);
        composerClicked = false;
        usedShareIntent = false;
        typeAttempts = 0;
        nextClicks = 0;

        Intent intent;
        if (t.earnings) {
            earnClicked.clear();
            intent = new Intent(Intent.ACTION_VIEW, Uri.parse(Stats.earningsLink(this)));
            intent.setPackage(FB);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            try {
                startActivity(intent);
            } catch (Exception e) {
                Intent l = launchFacebook();
                if (l != null) startActivity(l);
            }
            setStep(Step.EARN_READ);
            nextActionAt = System.currentTimeMillis() + 5000;
            return;
        }
        if (isLocked()) {
            log("Screen is locked with a PIN/pattern, so the post can't be made. "
                    + "Set Screen lock to None or Swipe for scheduled posts.");
        }
        if (t.groupLink == null && t.post.hasMedia()) {
            intent = shareIntent(t.post);
            usedShareIntent = intent != null;
            if (intent == null) {
                log("Could not attach the video/image; posting the text only");
                intent = launchFacebook();
            }
        } else if (t.groupLink != null) {
            if (t.post.hasMedia()) log("Note: video/image is attached only on timeline posts; groups get the text");
            intent = new Intent(Intent.ACTION_VIEW, Uri.parse(t.groupLink));
            intent.setPackage(FB);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        } else {
            intent = launchFacebook();
        }

        if (intent == null) {
            log("Facebook app is not installed");
            stopJob("Facebook not installed");
            return;
        }
        try {
            startActivity(intent);
        } catch (Exception e) {
            log("Could not open Facebook: " + e.getMessage());
            finishTask(false);
            return;
        }
        setStep(Step.OPENING);
        nextActionAt = System.currentTimeMillis() + 4000;
    }

    private Intent launchFacebook() {
        Intent i = getPackageManager().getLaunchIntentForPackage(FB);
        if (i == null) return null;
        // Fresh start lands on the home feed, where "What's on your mind?" is at the top.
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        return i;
    }

    /** Opens Facebook's "share to Feed" screen with the image already attached. */
    private Intent shareIntent(Store.Post p) {
        Uri uri;
        if (p.hasImage()) {
            File f = new File(p.imagePath);
            if (!f.exists()) return null;
            uri = ImageProvider.uriFor(f);
        } else {
            uri = ImageProvider.uriForDocument(Uri.parse(p.mediaUri), p.mediaName);
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        String type = getContentResolver().getType(uri);
        send.setType(type == null ? "*/*" : type);
        send.putExtra(Intent.EXTRA_STREAM, uri);
        send.setPackage(FB);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);

        // Facebook offers several share targets (Feed, Story, Groups…). Pick the Feed one.
        List<ResolveInfo> targets = getPackageManager().queryIntentActivities(send, PackageManager.MATCH_DEFAULT_ONLY);
        if (targets.isEmpty()) return null;
        ResolveInfo best = null;
        for (ResolveInfo r : targets) {
            String name = r.activityInfo.name.toLowerCase(Locale.ROOT);
            CharSequence lbl = r.loadLabel(getPackageManager());
            String label = lbl == null ? "" : lbl.toString().toLowerCase(Locale.ROOT);
            boolean wrong = name.contains("story") || name.contains("group") || name.contains("messenger")
                    || name.contains("reel") || label.contains("reel")
                    || label.contains("story") || label.contains("group");
            if (wrong) continue;
            if (name.contains("default") || label.contains("feed")) {
                best = r;
                break;
            }
            if (best == null) best = r;
        }
        if (best == null) best = targets.get(0);
        send.setComponent(new ComponentName(best.activityInfo.packageName, best.activityInfo.name));
        grantUriPermission(FB, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        return send;
    }

    private void tick() {
        if (!running) return;
        long now = System.currentTimeMillis();
        if (now < nextActionAt) return;

        if (step == Step.WAITING) {
            if (index >= queue.size()) {
                stopJob("all done");
                return;
            }
            // Don't start a new post while Facebook is still uploading the previous one.
            if (!current().earnings && UploadWatcher.isUploading()
                    && now - UploadWatcher.lastUploadSeenAt() < 5 * 60 * 1000L) {
                if (!loggedWaitUpload) log("Facebook is still uploading; waiting before the next post…");
                loggedWaitUpload = true;
                nextActionAt = now + 10_000;
                return;
            }
            loggedWaitUpload = false;
            beginTask();
            return;
        }

        if (step == Step.UPLOADING) {
            checkUpload(now);
            return;
        }

        if (now - stepStarted > STEP_TIMEOUT_MS) {
            log("Timed out at step " + step);
            finishTask(false);
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        boolean fbInFront = root != null && root.getPackageName() != null && FB.contentEquals(root.getPackageName());
        Task t = current();
        if (!fbInFront) {
            // After sharing a photo/video, Facebook closes itself once posted: that counts as "composer closed".
            if (step == Step.CONFIRM) {
                afterComposerClosed(t);
            }
            return; // otherwise Facebook is not in front yet
        }

        switch (step) {
            case OPENING:
                setStep(Step.FIND_COMPOSER);
                break;

            case FIND_COMPOSER: {
                AccessibilityNodeInfo edit = findEditable(root);
                // In the share flow the composer opens directly; otherwise we must have tapped it.
                if (edit != null && (usedShareIntent || composerClicked)) {
                    setStep(t.post.text.trim().isEmpty() ? Step.PRESS_POST : Step.TYPING);
                    return;
                }
                AccessibilityNodeInfo hint = findByWords(root, Store.splitWords(settings.composerWords), false);
                if (hint != null) {
                    if (click(hint)) {
                        composerClicked = true;
                        log("Opened the composer");
                        nextActionAt = now + 2500;
                    }
                } else {
                    // Maybe the feed is scrolled down: scroll up and look again.
                    AccessibilityNodeInfo sc = findScrollable(root);
                    if (sc != null) sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
                }
                break;
            }

            case TYPING: {
                AccessibilityNodeInfo edit = findEditable(root);
                if (edit == null) return;
                String text = t.post.text;
                CharSequence cur = edit.getText();
                if (cur != null && cur.toString().contains(firstChars(text))) {
                    log("Text entered");
                    setStep(Step.PRESS_POST);
                    nextActionAt = now + 1500;
                    return;
                }
                typeAttempts++;
                edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
                edit.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                if (typeAttempts <= 2) {
                    Bundle args = new Bundle();
                    args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
                    edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                } else {
                    // Fallback: paste from the clipboard.
                    ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(ClipData.newPlainText("post", text));
                    edit.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                }
                if (typeAttempts > 5) {
                    // Some composers don't report their text back; carry on and let Post decide.
                    log("Could not confirm the text, trying to post anyway");
                    setStep(Step.PRESS_POST);
                }
                nextActionAt = now + 1500;
                break;
            }

            case PRESS_POST: {
                AccessibilityNodeInfo btn = findByWords(root, Store.splitWords(settings.postWords), true);
                if (btn != null && btn.isEnabled()) {
                    UploadWatcher.resetResult();
                    if (click(btn)) {
                        postTappedAt = System.currentTimeMillis();
                        retriedUpload = false;
                        lastLoggedPercent = -1;
                        log("Tapped Post");
                        setStep(Step.CONFIRM);
                        nextActionAt = now + 4000;
                    }
                    return;
                }
                if (nextClicks < 2) {
                    AccessibilityNodeInfo next = findByWords(root, Store.splitWords(settings.nextWords), true);
                    if (next != null && next.isEnabled() && click(next)) {
                        nextClicks++;
                        nextActionAt = now + 2500;
                    }
                }
                break;
            }

            case CONFIRM: {
                // Done when the composer has closed.
                boolean composerOpen = findEditable(root) != null
                        && findByWords(root, Store.splitWords(settings.postWords), true) != null;
                if (!composerOpen) {
                    afterComposerClosed(t);
                } else if (now - stepStarted > 12_000) {
                    finishTask(false);
                }
                break;
            }

            case EARN_READ: {
                if (captureEarnings(root, false)) {
                    finishTask(true);
                    return;
                }
                // Not on screen yet: tap toward the monetization/earnings section, or scroll.
                String[] words = {"Approximate earnings", "Estimated earnings", "Earnings", "Monetization",
                        "Monetisation", "Content monetization", "ប្រាក់ចំណូល", "ការរកប្រាក់"};
                for (String w : words) {
                    if (earnClicked.contains(w)) continue;
                    List<String> one = new ArrayList<>();
                    one.add(w);
                    AccessibilityNodeInfo n = findByWords(root, one, false);
                    if (n != null && click(n)) {
                        earnClicked.add(w);
                        nextActionAt = now + 4000;
                        return;
                    }
                }
                AccessibilityNodeInfo sc = findScrollable(root);
                if (sc != null) sc.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
                nextActionAt = now + 2500;
                break;
            }

            default:
                break;
        }
    }

    private void afterComposerClosed(Task t) {
        if (t.post.hasMedia() && t.groupLink == null && UploadWatcher.isConnected()) {
            log("Posted, now following the upload in Facebook's notification…");
            setStep(Step.UPLOADING);
        } else {
            finishTask(true);
        }
    }

    /** Follows the upload through Facebook's notification: finished, failed (retry once), or no notification. */
    private void checkUpload(long now) {
        UploadWatcher.Result r = UploadWatcher.result();
        long rAt = UploadWatcher.resultAt();
        if (r != UploadWatcher.Result.NONE && rAt > postTappedAt) {
            if (now - rAt < 5000) return; // a failure message may still replace a "finished" one
            if (r == UploadWatcher.Result.SUCCESS) {
                log("✓ Upload confirmed by Facebook");
                finishTask(true, CLEAN_NOW, "upload confirmed");
            } else if (!retriedUpload && UploadWatcher.retryLastFailure()) {
                retriedUpload = true;
                postTappedAt = now;
                setStep(Step.UPLOADING);
            } else {
                finishTask(false, CLEAN_NONE, "upload failed: " + UploadWatcher.resultText());
            }
            return;
        }
        boolean sawUpload = UploadWatcher.lastUploadSeenAt() > postTappedAt;
        if (sawUpload) {
            int pc = UploadWatcher.percent();
            if (pc >= 0 && pc / 25 != lastLoggedPercent / 25) {
                lastLoggedPercent = pc;
                log("Uploading… " + pc + "%");
            }
        }
        if (!sawUpload && now - stepStarted > NO_UPLOAD_GRACE_MS) {
            log("No upload notification appeared; assuming it posted");
            finishTask(true, CLEAN_LATER, "posted (no upload notification)");
        } else if (now - stepStarted > UPLOAD_MAX_MS) {
            log("Upload still running after 45 min; moving on (the file is kept)");
            finishTask(true, CLEAN_NONE, "upload still running");
        }
    }

    private void finishTask(boolean ok) {
        finishTask(ok, CLEAN_LATER, null);
    }

    private void finishTask(boolean ok, int cleanup, String note) {
        Task t = current();
        if (t.earnings) {
            if (!ok) log("Couldn't find the earnings amount. Open it once in Facebook yourself, "
                    + "or set the earnings link in Settings.");
            Stats.setLastEarningCheck(this);
        } else if (ok) {
            done++;
            log("✓ Posted (" + done + "/" + queue.size() + ")");
            Stats.recordPost(this, t.label, true, note);
            // The file was attached to the timeline post (or, with no timeline, to the text of group posts).
            if (!t.post.mediaUri.isEmpty() && (t.groupLink == null || !settings.postToTimeline)
                    && cleanup != CLEAN_NONE) {
                Library.queueCleanup(this, t.post, cleanup == CLEAN_NOW ? 0 : Library.CLEANUP_DELAY_MS);
                long after = cleanup == CLEAN_NOW ? 2000 : Library.CLEANUP_DELAY_MS + 60_000;
                MAIN.postDelayed(() -> Library.runCleanup(getApplicationContext(), false), after);
            }
        } else {
            failed++;
            log("✗ Failed: " + t.label + (note == null ? "" : " (" + note + ")"));
            Stats.recordPost(this, t.label, false, note == null ? "timed out at " + step : note);
            // Let a failed folder file be picked again at the next time slot.
            if (!t.post.mediaName.isEmpty() && t.groupLink == null) Library.unmarkPosted(this, t.post.mediaName);
            if (step != Step.UPLOADING) {
                performGlobalAction(GLOBAL_ACTION_BACK);
                handler.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_BACK), 600);
            }
        }
        index++;
        handler.postDelayed(() -> performGlobalAction(GLOBAL_ACTION_HOME), 1500);

        if (index >= queue.size()) {
            setStep(Step.WAITING);
            nextActionAt = System.currentTimeMillis() + 3000;
            return;
        }
        if (t.earnings || queue.get(index).earnings) {
            setStep(Step.WAITING);
            nextActionAt = System.currentTimeMillis() + 5000;
            return;
        }
        int min = Math.max(5, settings.minDelaySec);
        int max = Math.max(min, settings.maxDelaySec);
        int wait = min + random.nextInt(max - min + 1);
        log("Waiting " + wait + "s before the next post…");
        setStep(Step.WAITING);
        nextActionAt = System.currentTimeMillis() + wait * 1000L;
    }

    // ---------- node helpers ----------

    private static String firstChars(String s) {
        String t = s.trim();
        return t.length() > 12 ? t.substring(0, 12) : t;
    }

    private AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isEditable() && node.isVisibleToUser()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findEditable(node.getChild(i));
            if (r != null) return r;
        }
        return null;
    }

    private AccessibilityNodeInfo findScrollable(AccessibilityNodeInfo node) {
        if (node == null) return null;
        if (node.isScrollable() && node.isVisibleToUser()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo r = findScrollable(node.getChild(i));
            if (r != null) return r;
        }
        return null;
    }

    /**
     * Finds a visible node whose text or description matches one of the words.
     * exact=true: whole label must match (for buttons like "Post"); otherwise "contains".
     * Words earlier in the list win.
     */
    private AccessibilityNodeInfo findByWords(AccessibilityNodeInfo root, List<String> words, boolean exact) {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        collect(root, all);
        for (String w : words) {
            String wl = w.toLowerCase(Locale.ROOT);
            for (AccessibilityNodeInfo n : all) {
                if (!n.isVisibleToUser() || n.isEditable()) continue;
                if (matches(n.getText(), wl, exact) || matches(n.getContentDescription(), wl, exact)) {
                    return n;
                }
            }
        }
        return null;
    }

    private static boolean matches(CharSequence cs, String wordLower, boolean exact) {
        if (cs == null) return false;
        String s = cs.toString().trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return false;
        return exact ? s.equals(wordLower) : s.contains(wordLower);
    }

    private void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out) {
        if (n == null) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), out);
    }

    /** Clicks the node or its nearest clickable parent; falls back to a screen tap. */
    private boolean click(AccessibilityNodeInfo node) {
        AccessibilityNodeInfo n = node;
        while (n != null) {
            if (n.isClickable() && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            n = n.getParent();
        }
        return tap(node);
    }

    private boolean tap(AccessibilityNodeInfo node) {
        Rect r = new Rect();
        node.getBoundsInScreen(r);
        if (r.isEmpty()) return false;
        Path p = new Path();
        p.moveTo(r.exactCenterX(), r.exactCenterY());
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60))
                .build();
        return dispatchGesture(g, null, null);
    }

    // ---------- logging ----------

    private static String shortGroup(String link) {
        String s = link.replaceAll("/+$", "");
        int i = s.lastIndexOf('/');
        return "group " + (i >= 0 ? s.substring(i + 1) : s);
    }

    private void notifyState() {
        final Listener l = listener;
        if (l != null) handler.post(() -> l.onStateChanged(running));
    }

    private void log(String msg) {
        logLine(msg);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    /** Adds a line to the log shown in the app (callable from anywhere). */
    public static void logLine(String msg) {
        String line = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + msg;
        synchronized (PostService.class) {
            logLines.add(line);
            if (logLines.size() > 300) logLines.remove(0);
        }
        final Listener l = listener;
        if (l != null) MAIN.post(() -> l.onLog(line));
    }
}
