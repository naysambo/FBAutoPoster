package com.autopost.fb;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Saves posts and settings in SharedPreferences. */
public class Store {

    public static class Post {
        public String text = "";
        public String imagePath = ""; // file inside the app's private storage, or ""
        // Set for posts taken from the scheduled folder (not saved in the posts list):
        public String mediaUri = "";  // document Uri of a video/image
        public String mediaName = ""; // its file name, e.g. "clip01.mp4"
        public String mediaTxtUri = ""; // its same-name caption .txt, or ""

        public boolean hasImage() {
            return imagePath != null && !imagePath.isEmpty();
        }

        public boolean hasMedia() {
            return hasImage() || (mediaUri != null && !mediaUri.isEmpty());
        }
    }

    public static class Settings {
        public boolean postToTimeline = true;
        public String groups = "";            // one group ID or link per line
        public int minDelaySec = 60;
        public int maxDelaySec = 120;
        public int rounds = 1;
        // Words the app looks for on screen. Edit these if your Facebook is in another language.
        public String composerWords =
                "What's on your mind,Write something,Create post,Create a public post,"
                + "តើអ្នកកំពុងគិតអ្វី,សរសេរអ្វីមួយ,បង្កើតការបង្ហោះ";
        public String postWords = "POST,Post,Share,Share now,Publish,បង្ហោះ,ចែករំលែក";
        public String nextWords = "Next,បន្ទាប់";
    }

    private static final String PREFS = "fb_auto_poster";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<Post> loadPosts(Context c) {
        List<Post> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs(c).getString("posts", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Post p = new Post();
                p.text = o.optString("text", "");
                p.imagePath = o.optString("image", "");
                list.add(p);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public static void savePosts(Context c, List<Post> posts) {
        JSONArray arr = new JSONArray();
        try {
            for (Post p : posts) {
                JSONObject o = new JSONObject();
                o.put("text", p.text);
                o.put("image", p.imagePath);
                arr.put(o);
            }
        } catch (Exception ignored) {
        }
        prefs(c).edit().putString("posts", arr.toString()).apply();
    }

    public static Settings loadSettings(Context c) {
        SharedPreferences p = prefs(c);
        Settings s = new Settings();
        s.postToTimeline = p.getBoolean("timeline", s.postToTimeline);
        s.groups = p.getString("groups", s.groups);
        s.minDelaySec = p.getInt("minDelay", s.minDelaySec);
        s.maxDelaySec = p.getInt("maxDelay", s.maxDelaySec);
        s.rounds = p.getInt("rounds", s.rounds);
        s.composerWords = p.getString("composerWords", s.composerWords);
        s.postWords = p.getString("postWords", s.postWords);
        s.nextWords = p.getString("nextWords", s.nextWords);
        return s;
    }

    public static void saveSettings(Context c, Settings s) {
        prefs(c).edit()
                .putBoolean("timeline", s.postToTimeline)
                .putString("groups", s.groups)
                .putInt("minDelay", s.minDelaySec)
                .putInt("maxDelay", s.maxDelaySec)
                .putInt("rounds", s.rounds)
                .putString("composerWords", s.composerWords)
                .putString("postWords", s.postWords)
                .putString("nextWords", s.nextWords)
                .apply();
    }

    public static List<String> splitWords(String csv) {
        List<String> out = new ArrayList<>();
        for (String w : csv.split(",")) {
            String t = w.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** Accepts a numeric ID, a group slug, or a full facebook.com/groups/... link. */
    public static List<String> groupLinks(String raw) {
        List<String> out = new ArrayList<>();
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.startsWith("http://") || t.startsWith("https://")) {
                out.add(t);
            } else if (t.contains("facebook.com/")) {
                out.add("https://" + t.replaceFirst("^/+", ""));
            } else {
                out.add("https://www.facebook.com/groups/" + t);
            }
        }
        return out;
    }
}
