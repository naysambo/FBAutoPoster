package com.autopost.fb;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;

/** Home screen: earnings, today's posts, live upload progress, schedule and recent activity. */
public class DashboardActivity extends Activity {

    private static final int BLUE = Color.rgb(24, 119, 242);
    private static final int GREEN = Color.rgb(30, 142, 62);
    private static final int RED = Color.rgb(217, 48, 37);
    private static final int GREY = Color.rgb(101, 103, 107);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout setupBox, recentBox;
    private TextView earnAmount, earnLabel, earnChange, earnUpdated;
    private TextView okToday, failToday, okTotal;
    private TextView liveStatus, uploadText, nextSlot, libraryInfo;
    private ProgressBar uploadBar;
    private ChartView chart;

    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refreshLive();
            handler.postDelayed(this, 1000);
        }
    };
    private int slowCounter = 0;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshAll();
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresher);
    }

    // ---------- small UI helpers ----------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(14));
        c.setBackground(bg);
        c.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        c.setLayoutParams(lp);
        if (title != null) {
            TextView t = text(title, 13, GREY, true);
            t.setPadding(0, 0, 0, dp(6));
            c.addView(t);
        }
        return c;
    }

    private LinearLayout statCell(LinearLayout row, String label, int color, TextView[] out) {
        LinearLayout cell = new LinearLayout(this);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView v = text("0", 26, color, true);
        cell.addView(v);
        cell.addView(text(label, 12, GREY, false));
        row.addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        out[0] = v;
        return cell;
    }

    // ---------- layout ----------

    private void build() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(240, 242, 245));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(14), dp(14), dp(28));
        scroll.addView(root);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(2), 0, 0, dp(12));
        TextView h = text("Dashboard", 24, Color.rgb(5, 5, 5), true);
        header.addView(h, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button settings = new Button(this);
        settings.setText("⚙ Settings");
        settings.setOnClickListener(v -> startActivity(new Intent(this, MainActivity.class)));
        header.addView(settings);
        root.addView(header);

        // Setup checklist (only shows missing items)
        setupBox = new LinearLayout(this);
        setupBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(setupBox);

        // Earnings
        LinearLayout earn = card("💰 CURRENT EARNINGS");
        earnAmount = text("—", 38, GREEN, true);
        earn.addView(earnAmount);
        earnLabel = text("Not read yet", 13, GREY, false);
        earn.addView(earnLabel);
        earnChange = text("", 14, GREEN, true);
        earnChange.setPadding(0, dp(4), 0, 0);
        earn.addView(earnChange);
        chart = new ChartView(this);
        earn.addView(chart, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120)));
        earnUpdated = text("", 12, GREY, false);
        earn.addView(earnUpdated);
        LinearLayout earnBtns = new LinearLayout(this);
        Button refresh = new Button(this);
        refresh.setText("Refresh earnings");
        refresh.setOnClickListener(v -> {
            PostService s = PostService.get();
            if (s == null) {
                Toast.makeText(this, "Turn on the accessibility service first (Settings → step 1)",
                        Toast.LENGTH_LONG).show();
                return;
            }
            Toast.makeText(this, "Opening Facebook to read your earnings…", Toast.LENGTH_SHORT).show();
            s.refreshEarnings();
        });
        Button link = new Button(this);
        link.setText("Earnings link");
        link.setOnClickListener(v -> editLink());
        earnBtns.addView(refresh, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        earnBtns.addView(link, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        earn.addView(earnBtns);
        earn.addView(text("Tip: any time you open your earnings in the Facebook app, the amount is saved here too.",
                12, GREY, false));
        root.addView(earn);

        // Today
        LinearLayout today = card("📅 TODAY");
        LinearLayout row = new LinearLayout(this);
        TextView[] o = new TextView[1];
        statCell(row, "posted", GREEN, o);
        okToday = o[0];
        statCell(row, "failed", RED, o);
        failToday = o[0];
        statCell(row, "all-time posts", BLUE, o);
        okTotal = o[0];
        today.addView(row);
        root.addView(today);

        // Live
        LinearLayout live = card("⚡ NOW");
        liveStatus = text("Idle", 15, Color.BLACK, true);
        live.addView(liveStatus);
        uploadText = text("", 13, GREY, false);
        uploadText.setPadding(0, dp(8), 0, dp(2));
        live.addView(uploadText);
        uploadBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        uploadBar.setMax(100);
        live.addView(uploadBar);
        LinearLayout liveBtns = new LinearLayout(this);
        Button postNow = new Button(this);
        postNow.setText("Post next now");
        postNow.setOnClickListener(v -> {
            if (PostService.get() == null) {
                Toast.makeText(this, "Turn on the accessibility service first", Toast.LENGTH_LONG).show();
                return;
            }
            Scheduler.runSlot(this, "Post next now");
        });
        Button stop = new Button(this);
        stop.setText("■ Stop");
        stop.setOnClickListener(v -> {
            PostService s = PostService.get();
            if (s != null) s.stopJob("stopped by you");
        });
        liveBtns.addView(postNow, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        liveBtns.addView(stop, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        live.addView(liveBtns);
        root.addView(live);

        // Schedule
        LinearLayout sched = card("⏰ SCHEDULE");
        nextSlot = text("", 15, BLUE, true);
        sched.addView(nextSlot);
        libraryInfo = text("", 13, GREY, false);
        sched.addView(libraryInfo);
        root.addView(sched);

        // Recent
        LinearLayout recent = card("🧾 RECENT POSTS");
        recentBox = new LinearLayout(this);
        recentBox.setOrientation(LinearLayout.VERTICAL);
        recent.addView(recentBox);
        root.addView(recent);

        setContentView(scroll);
    }

    // ---------- data ----------

    private void refreshAll() {
        refreshSetup();
        refreshEarnings();
        refreshCounts();
        refreshSchedule();
        refreshRecent();
        refreshLive();
    }

    private void refreshSetup() {
        setupBox.removeAllViews();
        boolean acc = PostService.isConnected();
        boolean notif = UploadWatcher.isConnected() || notificationAccessGranted();
        if (acc && notif) return;
        LinearLayout c = card("⚠️ FINISH SETUP");
        if (!acc) {
            Button b = new Button(this);
            b.setText("Turn on Accessibility (needed to post)");
            b.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
            c.addView(b);
        }
        if (!notif) {
            Button b = new Button(this);
            b.setText("Allow notification access (tracks uploads)");
            b.setOnClickListener(v -> startActivity(new Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")));
            c.addView(b);
        }
        c.addView(text("Greyed out? Settings → Apps → FB Auto Poster → ⋮ → Allow restricted settings.",
                12, GREY, false));
        setupBox.addView(c);
    }

    private boolean notificationAccessGranted() {
        String flat = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return flat != null && flat.contains(getPackageName());
    }

    private void refreshEarnings() {
        List<Stats.Earning> list = Stats.earnings(this);
        chart.setData(list);
        if (list.isEmpty()) {
            earnAmount.setText("—");
            earnLabel.setText("Tap Refresh, or open your earnings in the Facebook app once.");
            earnChange.setText("");
            earnUpdated.setText("");
            return;
        }
        Stats.Earning last = list.get(list.size() - 1);
        earnAmount.setText(last.text);
        earnLabel.setText(last.label);
        if (list.size() >= 2) {
            Stats.Earning prev = list.get(list.size() - 2);
            double d = last.value - prev.value;
            String sign = d > 0 ? "▲ +" : d < 0 ? "▼ " : "■ ";
            earnChange.setText(sign + String.format(Locale.US, "%.2f", d) + " since "
                    + DateUtils.getRelativeTimeSpanString(prev.time, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS));
            earnChange.setTextColor(d > 0 ? GREEN : d < 0 ? RED : GREY);
        } else {
            earnChange.setText("");
        }
        earnUpdated.setText("Updated " + DateUtils.getRelativeTimeSpanString(last.time,
                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS) + " · one point per day");
    }

    private void refreshCounts() {
        okToday.setText(String.valueOf(Stats.okToday(this)));
        failToday.setText(String.valueOf(Stats.failToday(this)));
        okTotal.setText(String.valueOf(Stats.okTotal(this)));
    }

    private void refreshSchedule() {
        Library.Config k = Library.load(this);
        if (!k.enabled) {
            nextSlot.setText("Schedule is OFF");
        } else if (k.folderUri.isEmpty()) {
            nextSlot.setText("Choose a folder in Settings");
        } else {
            Calendar n = Scheduler.nextSlot(k);
            nextSlot.setText(n == null ? "Add post times in Settings"
                    : "Next post " + DateUtils.getRelativeTimeSpanString(n.getTimeInMillis(),
                    System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)
                    + " (" + String.format(Locale.US, "%02d:%02d", n.get(Calendar.HOUR_OF_DAY), n.get(Calendar.MINUTE)) + ")");
        }
        if (k.folderUri.isEmpty()) {
            libraryInfo.setText("");
            return;
        }
        List<Library.Item> all = Library.scan(this, k);
        int left = Library.remaining(this, k, all).size();
        int perDay = Library.parseTimes(k.times).size() * Math.max(1, k.perSlot);
        String after = Library.MOVE.equals(k.afterPost) ? "moved to Posted"
                : Library.DELETE.equals(k.afterPost) ? "deleted" : "kept";
        libraryInfo.setText(left + " of " + all.size() + " files waiting · " + perDay + " per day"
                + (perDay > 0 && left > 0 ? " · enough for ~" + ((left + perDay - 1) / perDay) + " day(s)" : "")
                + "\nPosted files are " + after + ".");
    }

    private void refreshRecent() {
        recentBox.removeAllViews();
        JSONArray a = Stats.recent(this);
        if (a.length() == 0) {
            recentBox.addView(text("Nothing posted yet.", 13, GREY, false));
            return;
        }
        for (int i = 0; i < Math.min(10, a.length()); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            boolean ok = o.optBoolean("ok");
            String when = DateUtils.getRelativeTimeSpanString(o.optLong("t"), System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS).toString();
            TextView t = text((ok ? "✅ " : "❌ ") + o.optString("label"), 14, Color.BLACK, false);
            t.setPadding(0, dp(6), 0, 0);
            recentBox.addView(t);
            String note = o.optString("note");
            recentBox.addView(text("    " + when + (note.isEmpty() ? "" : " · " + note), 12, GREY, false));
        }
    }

    private void refreshLive() {
        PostService s = PostService.get();
        liveStatus.setText(s == null ? "Service is off" : s.status());
        if (UploadWatcher.isUploading()) {
            int pc = UploadWatcher.percent();
            uploadText.setText("📤 Facebook upload: " + (pc >= 0 ? pc + "%" : "in progress")
                    + (UploadWatcher.title().isEmpty() ? "" : " · " + UploadWatcher.title()));
            uploadBar.setVisibility(View.VISIBLE);
            uploadBar.setIndeterminate(pc < 0);
            if (pc >= 0) uploadBar.setProgress(pc);
        } else {
            long at = UploadWatcher.resultAt();
            if (at > 0 && UploadWatcher.result() != UploadWatcher.Result.NONE) {
                uploadText.setText((UploadWatcher.result() == UploadWatcher.Result.SUCCESS
                        ? "📶 Last upload finished " : "⚠️ Last upload failed ")
                        + DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS));
            } else {
                uploadText.setText(UploadWatcher.isConnected() ? "No upload running" : "Upload tracking is off");
            }
            uploadBar.setVisibility(View.GONE);
        }
        // Counters and lists change less often.
        if (++slowCounter % 5 == 0) {
            refreshCounts();
            refreshRecent();
            refreshEarnings();
        }
        if (slowCounter % 30 == 0) {
            refreshSchedule();
            refreshSetup();
        }
    }

    private void editLink() {
        EditText e = new EditText(this);
        e.setText(Stats.earningsLink(this));
        e.setSelectAllOnFocus(true);
        new AlertDialog.Builder(this)
                .setTitle("Earnings page link")
                .setMessage("The app opens this link in Facebook and looks for your earnings. "
                        + "If your earnings are somewhere else, open that page in Facebook → Share → Copy link, "
                        + "and paste it here.")
                .setView(e)
                .setPositiveButton("Save", (d, w) -> Stats.setEarningsLink(this, e.getText().toString()))
                .setNeutralButton("Reset", (d, w) ->
                        Stats.setEarningsLink(this, "https://www.facebook.com/professional_dashboard/"))
                .setNegativeButton("Cancel", null)
                .show();
    }

    // ---------- tiny line chart ----------

    static class ChartView extends View {
        private List<Stats.Earning> data;
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);

        ChartView(Context c) {
            super(c);
            float d = c.getResources().getDisplayMetrics().density;
            line.setColor(GREEN);
            line.setStrokeWidth(2.5f * d);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeJoin(Paint.Join.ROUND);
            fill.setColor(Color.argb(30, 30, 142, 62));
            dot.setColor(GREEN);
            label.setColor(GREY);
            label.setTextSize(11 * d);
        }

        void setData(List<Stats.Earning> d) {
            int from = Math.max(0, d.size() - 30);
            data = d.subList(from, d.size());
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            super.onDraw(c);
            float d = getResources().getDisplayMetrics().density;
            float w = getWidth(), h = getHeight(), pad = 8 * d, bottom = h - 16 * d;
            if (data == null || data.size() < 2) {
                c.drawText("The chart appears after readings on 2 different days", pad, h / 2, label);
                return;
            }
            double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
            for (Stats.Earning e : data) {
                min = Math.min(min, e.value);
                max = Math.max(max, e.value);
            }
            if (max - min < 0.01) {
                max += 1;
                min = Math.max(0, min - 1);
            }
            Path p = new Path(), area = new Path();
            int n = data.size();
            for (int i = 0; i < n; i++) {
                float x = pad + (w - 2 * pad) * i / (n - 1);
                float y = (float) (bottom - (bottom - pad) * (data.get(i).value - min) / (max - min));
                if (i == 0) {
                    p.moveTo(x, y);
                    area.moveTo(x, bottom);
                }
                p.lineTo(x, y);
                area.lineTo(x, y);
                if (i == n - 1) {
                    area.lineTo(x, bottom);
                    c.drawCircle(x, y, 4 * d, dot);
                }
            }
            area.close();
            c.drawPath(area, fill);
            c.drawPath(p, line);
            c.drawText(DateUtils.formatDateTime(getContext(), data.get(0).time, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_NO_YEAR),
                    pad, h - 2 * d, label);
            String end = DateUtils.formatDateTime(getContext(), data.get(n - 1).time, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_NO_YEAR);
            c.drawText(end, w - pad - label.measureText(end), h - 2 * d, label);
        }
    }
}
