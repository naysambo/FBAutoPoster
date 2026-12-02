package com.autopost.fb;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Sets an exact alarm for the next daily time slot. When it fires, the next N files
 * from the folder are queued for posting and the following slot is scheduled.
 * Also re-arms itself after a reboot or a clock/time-zone change.
 */
public class Scheduler extends BroadcastReceiver {

    private static final String ACTION_SLOT = "com.autopost.fb.SLOT";
    private static final String PREFS = "fb_scheduler";

    /** Returns the time of the next slot after now, or null if there are none. */
    public static Calendar nextSlot(Library.Config k) {
        List<Integer> times = Library.parseTimes(k.times);
        if (times.isEmpty()) return null;
        Calendar now = Calendar.getInstance();
        for (int day = 0; day < 2; day++) {
            for (int minutes : times) {
                Calendar c = Calendar.getInstance();
                c.add(Calendar.DAY_OF_YEAR, day);
                c.set(Calendar.HOUR_OF_DAY, minutes / 60);
                c.set(Calendar.MINUTE, minutes % 60);
                c.set(Calendar.SECOND, 0);
                c.set(Calendar.MILLISECOND, 0);
                if (c.after(now)) return c;
            }
        }
        return null;
    }

    private static PendingIntent pending(Context c) {
        Intent i = new Intent(c, Scheduler.class).setAction(ACTION_SLOT);
        return PendingIntent.getBroadcast(c, 1, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Cancels any alarm and, if the schedule is on, sets the next one. Returns a status line. */
    public static String reschedule(Context c) {
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        am.cancel(pending(c));
        Library.Config k = Library.load(c);
        if (!k.enabled) return "Schedule is off";
        if (k.folderUri.isEmpty()) return "Choose a folder first";
        Calendar next = nextSlot(k);
        if (next == null) return "Add at least one time, like 08:00";
        long at = next.getTimeInMillis();
        try {
            // Shows as an alarm clock: the most reliable kind of exact alarm, even in battery saver.
            Intent show = new Intent(c, DashboardActivity.class);
            PendingIntent showPi = PendingIntent.getActivity(c, 2, show, PendingIntent.FLAG_IMMUTABLE);
            am.setAlarmClock(new AlarmManager.AlarmClockInfo(at, showPi), pending(c));
        } catch (SecurityException e) {
            // Exact alarms not allowed: fall back to an inexact one.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(c));
        }
        String when = new SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(new Date(at));
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("next", at).apply();
        return "Next post: " + when;
    }

    @Override
    public void onReceive(Context c, Intent intent) {
        String action = intent.getAction();
        Library.runCleanup(c, false);
        if (ACTION_SLOT.equals(action)) {
            runSlot(c, "schedule");
        }
        // Arm the next slot.
        reschedule(c);
    }

    /** Takes the next files from the folder and hands them to the posting service. */
    public static void runSlot(Context c, String source) {
        Library.Config k = Library.load(c);
        PostService svc = PostService.get();
        if (svc == null) {
            PostService.logLine("Missed " + source + " post: the accessibility service was off");
            return;
        }
        List<Store.Post> posts = Library.takeNext(c, k, Math.max(1, k.perSlot));
        if (posts.isEmpty()) {
            PostService.logLine("Scheduled slot: no files left in the folder"
                    + (k.loop ? "" : " (turn on \"Start over\" to repeat)"));
            return;
        }
        svc.enqueue(posts, Store.loadSettings(c), source);
        // Read the earnings after the posts, at most every 6 hours.
        if (System.currentTimeMillis() - Stats.lastEarningCheck(c) > 6 * 60 * 60 * 1000L) svc.refreshEarnings();
    }

    /** Re-arms the schedule after a reboot, clock change or app update. */
    public static class Boot extends BroadcastReceiver {
        @Override
        public void onReceive(Context c, Intent intent) {
            Library.runCleanup(c, false);
            reschedule(c);
        }
    }
}
