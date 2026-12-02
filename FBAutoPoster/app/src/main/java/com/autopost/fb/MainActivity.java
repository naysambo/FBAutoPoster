package com.autopost.fb;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.UUID;

public class MainActivity extends Activity implements PostService.Listener {

    private static final int PICK_IMAGE = 41;
    private static final int PICK_FOLDER = 42;

    private List<Store.Post> posts;
    private Store.Settings settings;
    private int pickingFor = -1;

    private LinearLayout postsBox;
    private TextView serviceStatus, logView;
    private Button startBtn, stopBtn;
    private CheckBox timelineBox;
    private Library.Config library;
    private TextView folderLabel, scheduleStatus, previewView;
    private EditText timesEdit, perSlotEdit;
    private CheckBox loopBox, enableBox;
    private RadioGroup afterGroup;
    private TextView afterNote;
    private static final int ID_KEEP = 101, ID_MOVE = 102, ID_DELETE = 103;
    private EditText groupsEdit, minEdit, maxEdit, roundsEdit, composerEdit, postEdit, nextEdit;

    private static final int BLUE = Color.rgb(24, 119, 242);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        posts = Store.loadPosts(this);
        settings = Store.loadSettings(this);
        if (posts.isEmpty()) posts.add(new Store.Post());
        library = Library.load(this);
        buildUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        PostService.setListener(this);
        refreshServiceStatus();
        StringBuilder sb = new StringBuilder();
        for (String l : PostService.logs()) sb.append(l).append('\n');
        logView.setText(sb.toString());
        Library.runCleanup(this, false);
        refreshLibrary();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveAll();
    }

    // ---------- UI ----------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView heading(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(17);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(18), 0, dp(6));
        return t;
    }

    private TextView note(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(Color.DKGRAY);
        return t;
    }

    private EditText field(String hint, String value, boolean number) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        if (number) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        return e;
    }

    private View card(View inner) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(12), dp(10), dp(12), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(10));
        bg.setStroke(dp(1), Color.rgb(220, 223, 228));
        c.setBackground(bg);
        c.addView(inner);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        c.setLayoutParams(lp);
        return c;
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(240, 242, 245));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(8), dp(16), dp(32));
        scroll.addView(root);

        // 1. Permission
        root.addView(heading("1. Allow control of Facebook"));
        serviceStatus = new TextView(this);
        serviceStatus.setTextSize(14);
        root.addView(serviceStatus);
        Button enable = new Button(this);
        enable.setText("Open Accessibility settings");
        enable.setOnClickListener(v -> {
            Toast.makeText(this, "Find \"FB Auto Poster\" and turn it on", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        });
        root.addView(enable);
        Button notif = new Button(this);
        notif.setText("Allow notification access (tracks uploads)");
        notif.setOnClickListener(v -> {
            Toast.makeText(this, "Find \"FB Auto Poster\" and allow it", Toast.LENGTH_LONG).show();
            startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"));
        });
        root.addView(notif);
        root.addView(note("Notification access lets the app follow Facebook's \"Uploading…\" notification: "
                + "it waits for each upload to finish, presses Retry if it fails, and moves/deletes files "
                + "only after Facebook confirms the upload."));
        root.addView(note("If the switch is greyed out: Settings → Apps → FB Auto Poster → ⋮ → "
                + "\"Allow restricted settings\", then try again."));

        // 2. Posts
        root.addView(heading("2. Posts"));
        postsBox = new LinearLayout(this);
        postsBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(postsBox);
        Button add = new Button(this);
        add.setText("+ Add post");
        add.setOnClickListener(v -> {
            readPostsFromUi();
            posts.add(new Store.Post());
            renderPosts();
        });
        root.addView(add);
        renderPosts();

        // 3. Where
        root.addView(heading("3. Where to post"));
        timelineBox = new CheckBox(this);
        timelineBox.setText("My timeline / profile");
        timelineBox.setChecked(settings.postToTimeline);
        root.addView(timelineBox);
        root.addView(note("Groups (one group ID or link per line, text only):"));
        groupsEdit = field("e.g. 123456789012345\nhttps://www.facebook.com/groups/mygroup", settings.groups, false);
        groupsEdit.setMinLines(3);
        groupsEdit.setGravity(Gravity.TOP);
        root.addView(groupsEdit);

        // 4. Timing
        root.addView(heading("4. Timing"));
        LinearLayout row = new LinearLayout(this);
        minEdit = field("Min delay (s)", String.valueOf(settings.minDelaySec), true);
        maxEdit = field("Max delay (s)", String.valueOf(settings.maxDelaySec), true);
        roundsEdit = field("Rounds", String.valueOf(settings.rounds), true);
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        row.addView(labeled("Min wait (sec)", minEdit), w);
        row.addView(labeled("Max wait (sec)", maxEdit), new LinearLayout.LayoutParams(w));
        row.addView(labeled("Rounds", roundsEdit), new LinearLayout.LayoutParams(w));
        root.addView(row);
        root.addView(note("A random wait between min and max is used between posts. "
                + "Short waits and many groups get accounts restricted by Facebook."));

        // 5. Daily schedule from a folder
        root.addView(heading("5. Daily auto-post from a folder"));
        root.addView(note("Put videos/images in one folder. The caption is the text in a .txt file with the "
                + "same name (clip01.mp4 + clip01.txt); without one, the file name is used. "
                + "Files post in name order: 01, 02, 03…"));
        folderLabel = new TextView(this);
        folderLabel.setPadding(0, dp(6), 0, 0);
        root.addView(folderLabel);
        Button folderBtn = new Button(this);
        folderBtn.setText("Choose folder");
        folderBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(i, PICK_FOLDER);
        });
        root.addView(folderBtn);

        timesEdit = field("08:00, 12:00, 19:30", library.times, false);
        root.addView(labeled("Post times every day (24-hour, separated by commas)", timesEdit));
        perSlotEdit = field("1", String.valueOf(library.perSlot), true);
        root.addView(labeled("Number of contents to post at each time", perSlotEdit));
        loopBox = new CheckBox(this);
        loopBox.setText("Start over from the first file when all are posted (Keep only)");
        loopBox.setChecked(library.loop);
        root.addView(loopBox);
        root.addView(labeledTitle("After a file is posted:"));
        afterGroup = new RadioGroup(this);
        afterGroup.addView(radio(ID_KEEP, "Keep it in the folder"));
        afterGroup.addView(radio(ID_MOVE, "Move it to the \"Posted\" folder (with its .txt)"));
        afterGroup.addView(radio(ID_DELETE, "Delete it permanently (with its .txt)"));
        afterGroup.check(Library.MOVE.equals(library.afterPost) ? ID_MOVE
                : Library.DELETE.equals(library.afterPost) ? ID_DELETE : ID_KEEP);
        afterGroup.setOnCheckedChangeListener((g, id) -> {
            if (id == ID_DELETE && !Library.DELETE.equals(library.afterPost)) {
                new AlertDialog.Builder(this)
                        .setTitle("Delete permanently?")
                        .setMessage("Each video/image and its .txt will be deleted from your phone "
                                + "15 minutes after it is posted. This can't be undone.")
                        .setPositiveButton("Yes, delete after posting", (d, which) -> saveAll())
                        .setNegativeButton("Cancel", (d, which) -> afterGroup.check(
                                Library.MOVE.equals(library.afterPost) ? ID_MOVE : ID_KEEP))
                        .setCancelable(false)
                        .show();
            } else {
                saveAll();
            }
        });
        root.addView(afterGroup);
        afterNote = note("");
        root.addView(afterNote);

        enableBox = new CheckBox(this);
        enableBox.setText("Schedule ON");
        enableBox.setTypeface(Typeface.DEFAULT_BOLD);
        enableBox.setChecked(library.enabled);
        enableBox.setOnCheckedChangeListener((b, on) -> saveAll());
        root.addView(enableBox);
        root.addView(note("Posts go to the targets in step 3 (videos/images on the timeline; groups get the caption)."));

        scheduleStatus = new TextView(this);
        scheduleStatus.setTypeface(Typeface.DEFAULT_BOLD);
        scheduleStatus.setTextColor(BLUE);
        scheduleStatus.setPadding(0, dp(6), 0, dp(4));
        root.addView(scheduleStatus);
        previewView = new TextView(this);
        previewView.setTextSize(13);
        root.addView(card(previewView));

        LinearLayout schedBtns = new LinearLayout(this);
        Button saveSched = new Button(this);
        saveSched.setText("Save schedule");
        saveSched.setOnClickListener(v -> {
            saveAll();
            Toast.makeText(this, scheduleStatus.getText(), Toast.LENGTH_SHORT).show();
        });
        Button nowBtn = new Button(this);
        nowBtn.setText("Post next now");
        nowBtn.setOnClickListener(v -> {
            saveAll();
            if (PostService.get() == null) {
                Toast.makeText(this, "Turn on the accessibility service first", Toast.LENGTH_LONG).show();
                return;
            }
            Scheduler.runSlot(this, "Post next now");
            refreshLibrary();
        });
        Button resetBtn = new Button(this);
        resetBtn.setText("Restart list");
        resetBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage("Forget which files were posted and start again from the first file?")
                .setPositiveButton("Restart", (d, which) -> {
                    Library.resetPosted(this);
                    refreshLibrary();
                })
                .setNegativeButton("Cancel", null)
                .show());
        LinearLayout.LayoutParams third = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        schedBtns.addView(saveSched, third);
        schedBtns.addView(nowBtn, new LinearLayout.LayoutParams(third));
        schedBtns.addView(resetBtn, new LinearLayout.LayoutParams(third));
        root.addView(schedBtns);

        Button battery = new Button(this);
        battery.setText("Let it run in the background (battery)");
        battery.setOnClickListener(v -> {
            try {
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });
        root.addView(battery);
        root.addView(note("For posts at exact times: keep the phone charged, turn off battery restriction for "
                + "this app, and set Screen lock to None or Swipe (a PIN/pattern lock stops it)."));

        // 6. Language words
        root.addView(heading("6. Button words (advanced)"));
        root.addView(note("Change these if your Facebook app is in another language. Comma-separated."));
        composerEdit = field("Composer words", settings.composerWords, false);
        postEdit = field("Post button words", settings.postWords, false);
        nextEdit = field("Next button words", settings.nextWords, false);
        root.addView(labeled("Composer box text", composerEdit));
        root.addView(labeled("Post button", postEdit));
        root.addView(labeled("Next button", nextEdit));

        // Run
        root.addView(heading("7. Run now (posts from step 2)"));
        LinearLayout runRow = new LinearLayout(this);
        startBtn = new Button(this);
        startBtn.setText("▶ Start");
        startBtn.setTextColor(Color.WHITE);
        startBtn.setBackgroundColor(BLUE);
        startBtn.setOnClickListener(v -> start());
        stopBtn = new Button(this);
        stopBtn.setText("■ Stop");
        stopBtn.setOnClickListener(v -> {
            PostService s = PostService.get();
            if (s != null) s.stopJob("stopped by you");
        });
        runRow.addView(startBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        runRow.addView(stopBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        root.addView(runRow);
        root.addView(note("Keep the screen on and unlocked while it runs. "
                + "Come back here and press Stop at any time."));

        root.addView(heading("Log"));
        logView = new TextView(this);
        logView.setTextSize(12);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextIsSelectable(true);
        root.addView(card(logView));

        setContentView(scroll);
    }

    private TextView labeledTitle(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(10), 0, 0);
        return t;
    }

    private RadioButton radio(int id, String text) {
        RadioButton r = new RadioButton(this);
        r.setId(id);
        r.setText(text);
        return r;
    }

    private View labeled(String label, View v) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(0, 0, dp(6), 0);
        TextView t = new TextView(this);
        t.setText(label);
        t.setTextSize(12);
        l.addView(t);
        l.addView(v);
        return l;
    }

    private void renderPosts() {
        postsBox.removeAllViews();
        for (int i = 0; i < posts.size(); i++) {
            final int idx = i;
            Store.Post p = posts.get(i);
            LinearLayout inner = new LinearLayout(this);
            inner.setOrientation(LinearLayout.VERTICAL);

            TextView title = new TextView(this);
            title.setText("Post " + (i + 1));
            title.setTypeface(Typeface.DEFAULT_BOLD);
            inner.addView(title);

            EditText text = new EditText(this);
            text.setHint("Write your post…");
            text.setText(p.text);
            text.setMinLines(3);
            text.setGravity(Gravity.TOP);
            text.setTag("text");
            inner.addView(text);

            TextView img = new TextView(this);
            img.setText(p.hasImage() ? "🖼 Image attached" : "No image");
            img.setTextSize(13);
            inner.addView(img);

            LinearLayout btns = new LinearLayout(this);
            Button pick = new Button(this);
            pick.setText(p.hasImage() ? "Change image" : "Add image");
            pick.setOnClickListener(v -> pickImage(idx));
            btns.addView(pick);
            if (p.hasImage()) {
                Button rm = new Button(this);
                rm.setText("Remove image");
                rm.setOnClickListener(v -> {
                    readPostsFromUi();
                    deleteImage(posts.get(idx));
                    renderPosts();
                });
                btns.addView(rm);
            }
            Button del = new Button(this);
            del.setText("Delete");
            del.setOnClickListener(v -> {
                readPostsFromUi();
                deleteImage(posts.get(idx));
                posts.remove(idx);
                if (posts.isEmpty()) posts.add(new Store.Post());
                renderPosts();
            });
            btns.addView(del);
            inner.addView(btns);

            postsBox.addView(card(inner));
        }
    }

    // ---------- images ----------

    private void pickImage(int idx) {
        readPostsFromUi();
        pickingFor = idx;
        Intent i = new Intent(Intent.ACTION_GET_CONTENT);
        i.setType("image/*");
        i.addCategory(Intent.CATEGORY_OPENABLE);
        startActivityForResult(Intent.createChooser(i, "Choose image"), PICK_IMAGE);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == PICK_FOLDER) {
            if (res == RESULT_OK && data != null && data.getData() != null) {
                Uri tree = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(tree,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception ignored) {
                }
                if (!tree.toString().equals(library.folderUri)) Library.resetPosted(this);
                library.folderUri = tree.toString();
                saveAll();
            }
            return;
        }
        if (req != PICK_IMAGE || res != RESULT_OK || data == null || data.getData() == null) return;
        if (pickingFor < 0 || pickingFor >= posts.size()) return;
        Uri uri = data.getData();
        try {
            String type = getContentResolver().getType(uri);
            String ext = ".jpg";
            if (type != null && type.contains("png")) ext = ".png";
            else if (type != null && type.contains("webp")) ext = ".webp";
            else if (type != null && type.contains("gif")) ext = ".gif";
            File dir = new File(getFilesDir(), "images");
            if (!dir.exists()) dir.mkdirs();
            File out = new File(dir, UUID.randomUUID().toString() + ext);
            try (InputStream in = getContentResolver().openInputStream(uri);
                 OutputStream os = new FileOutputStream(out)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
            }
            Store.Post p = posts.get(pickingFor);
            deleteImage(p);
            p.imagePath = out.getAbsolutePath();
            Store.savePosts(this, posts);
            renderPosts();
        } catch (Exception e) {
            Toast.makeText(this, "Could not load image: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
        pickingFor = -1;
    }

    private void deleteImage(Store.Post p) {
        if (p.hasImage()) {
            //noinspection ResultOfMethodCallIgnored
            new File(p.imagePath).delete();
            p.imagePath = "";
        }
    }

    // ---------- saving & running ----------

    private void readPostsFromUi() {
        for (int i = 0; i < postsBox.getChildCount() && i < posts.size(); i++) {
            View t = postsBox.getChildAt(i).findViewWithTag("text");
            if (t instanceof EditText) posts.get(i).text = ((EditText) t).getText().toString();
        }
    }

    private static int num(EditText e, int def) {
        try {
            return Integer.parseInt(e.getText().toString().trim());
        } catch (Exception ex) {
            return def;
        }
    }

    private void saveAll() {
        if (postsBox == null) return;
        readPostsFromUi();
        Store.savePosts(this, posts);
        settings.postToTimeline = timelineBox.isChecked();
        settings.groups = groupsEdit.getText().toString();
        settings.minDelaySec = num(minEdit, 60);
        settings.maxDelaySec = num(maxEdit, 120);
        settings.rounds = num(roundsEdit, 1);
        settings.composerWords = composerEdit.getText().toString();
        settings.postWords = postEdit.getText().toString();
        settings.nextWords = nextEdit.getText().toString();
        Store.saveSettings(this, settings);

        library.times = timesEdit.getText().toString();
        library.perSlot = Math.max(1, num(perSlotEdit, 1));
        library.loop = loopBox.isChecked();
        library.enabled = enableBox.isChecked();
        int after = afterGroup.getCheckedRadioButtonId();
        library.afterPost = after == ID_MOVE ? Library.MOVE : after == ID_DELETE ? Library.DELETE : Library.KEEP;
        Library.save(this, library);
        Scheduler.reschedule(this);
        refreshLibrary();
    }

    private void refreshLibrary() {
        if (scheduleStatus == null) return;
        if (library.folderUri.isEmpty()) {
            folderLabel.setText("📁 No folder chosen");
            previewView.setText("Choose a folder to see what will be posted.");
        } else {
            String path = Uri.decode(Uri.parse(library.folderUri).getLastPathSegment());
            folderLabel.setText("📁 " + path);
            List<Library.Item> all = Library.scan(this, library);
            List<Library.Item> left = Library.remaining(this, library, all);
            int withTxt = 0;
            for (Library.Item it : all) if (it.txtUri != null) withTxt++;
            StringBuilder sb = new StringBuilder();
            sb.append(all.size()).append(" files found (").append(withTxt).append(" with .txt), ")
                    .append(left.size()).append(" not posted yet.\n");
            List<Integer> times = Library.parseTimes(library.times);
            int perDay = times.size() * Math.max(1, library.perSlot);
            if (perDay > 0 && !left.isEmpty()) {
                sb.append(perDay).append(" per day → lasts about ")
                        .append((left.size() + perDay - 1) / perDay).append(" day(s).\n");
            }
            sb.append("\nNext up:\n");
            for (int i = 0; i < Math.min(3, left.size()); i++) {
                Library.Item it = left.get(i);
                String cap = Library.caption(this, it).replace('\n', ' ');
                if (cap.length() > 70) cap = cap.substring(0, 70) + "…";
                sb.append("• ").append(it.name).append("\n   \"").append(cap).append("\"\n");
            }
            if (left.isEmpty()) sb.append(library.loop ? "(all posted — will start over)" : "(all posted)");
            previewView.setText(sb.toString().trim());
        }
        scheduleStatus.setText(statusLine());
        if (Library.KEEP.equals(library.afterPost)) {
            afterNote.setText("Files stay where they are; the app remembers which ones were posted.");
            afterNote.setTextColor(Color.DKGRAY);
        } else if (!library.folderUri.isEmpty() && !Library.canWrite(this, library)) {
            afterNote.setText("⚠️ Tap \"Choose folder\" again and pick the same folder, "
                    + "so the app is allowed to " + library.afterPost + " files.");
            afterNote.setTextColor(Color.rgb(200, 80, 0));
        } else {
            afterNote.setText("Done 15 minutes after a successful post, so Facebook can finish uploading. "
                    + "Failed posts are not " + (Library.MOVE.equals(library.afterPost) ? "moved." : "deleted."));
            afterNote.setTextColor(Color.DKGRAY);
        }
    }

    private String statusLine() {
        if (!library.enabled) return "Schedule is OFF";
        if (library.folderUri.isEmpty()) return "Choose a folder first";
        java.util.Calendar next = Scheduler.nextSlot(library);
        if (next == null) return "Add at least one time, like 08:00";
        String when = new java.text.SimpleDateFormat("EEE HH:mm", java.util.Locale.getDefault())
                .format(next.getTime());
        String warn = PostService.isConnected() ? "" : "  (⚠️ turn on the service in step 1)";
        return "⏰ Next post: " + when + warn;
    }

    private void start() {
        saveAll();
        PostService s = PostService.get();
        if (s == null) {
            new AlertDialog.Builder(this)
                    .setTitle("Turn on the service first")
                    .setMessage("Open Accessibility settings and switch on FB Auto Poster, then press Start again.")
                    .setPositiveButton("Open settings",
                            (d, w) -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        if (getPackageManager().getLaunchIntentForPackage(PostService.FB) == null) {
            Toast.makeText(this, "The Facebook app is not installed", Toast.LENGTH_LONG).show();
            return;
        }
        s.startJob(posts, settings);
    }

    private void refreshServiceStatus() {
        boolean on = PostService.isConnected();
        serviceStatus.setText((on ? "✅ Accessibility is ON" : "⚠️ Accessibility is OFF — turn it on below")
                + (UploadWatcher.isConnected() ? "\n✅ Upload tracking is ON" : "\n⚠️ Upload tracking is OFF (optional)"));
        serviceStatus.setTextColor(on ? Color.rgb(30, 130, 60) : Color.rgb(200, 80, 0));
        boolean running = on && PostService.get().isRunning();
        startBtn.setEnabled(!running);
        stopBtn.setEnabled(running);
    }

    // ---------- PostService.Listener ----------

    @Override
    public void onLog(String line) {
        if (logView != null) logView.append(line + "\n");
    }

    @Override
    public void onStateChanged(boolean running) {
        if (serviceStatus != null) refreshServiceStatus();
    }
}
