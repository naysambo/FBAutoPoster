package com.autopost.fb;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A folder of videos/images posted on a daily schedule.
 * Caption = text of "<same name>.txt" if it exists, otherwise the file name without extension.
 */
public class Library {

    public static class Item {
        public String name;      // e.g. "clip01.mp4"
        public String baseName;  // e.g. "clip01"
        public Uri uri;          // document Uri of the media
        public String mime;
        public Uri txtUri;       // same-name .txt, or null
    }

    public static class Config {
        public String folderUri = "";
        public String times = "08:00, 12:00, 19:00";
        public int perSlot = 1;
        public boolean loop = true;
        public boolean enabled = false;
        public String afterPost = KEEP; // what to do with a file after it's posted
    }

    public static final String KEEP = "keep", MOVE = "move", DELETE = "delete";
    public static final String POSTED_FOLDER = "Posted";
    public static final long CLEANUP_DELAY_MS = 15 * 60 * 1000L; // let Facebook finish uploading

    private static final String PREFS = "fb_library";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static Config load(Context c) {
        SharedPreferences p = prefs(c);
        Config k = new Config();
        k.folderUri = p.getString("folder", k.folderUri);
        k.times = p.getString("times", k.times);
        k.perSlot = p.getInt("perSlot", k.perSlot);
        k.loop = p.getBoolean("loop", k.loop);
        k.enabled = p.getBoolean("enabled", k.enabled);
        k.afterPost = p.getString("afterPost", k.afterPost);
        return k;
    }

    public static void save(Context c, Config k) {
        prefs(c).edit()
                .putString("folder", k.folderUri)
                .putString("times", k.times)
                .putInt("perSlot", k.perSlot)
                .putBoolean("loop", k.loop)
                .putBoolean("enabled", k.enabled)
                .putString("afterPost", k.afterPost)
                .apply();
    }

    // ---------- posted history ----------

    public static Set<String> posted(Context c) {
        Set<String> s = new HashSet<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("posted", "[]"));
            for (int i = 0; i < a.length(); i++) s.add(a.getString(i));
        } catch (Exception ignored) {
        }
        return s;
    }

    private static void savePosted(Context c, Set<String> s) {
        JSONArray a = new JSONArray();
        for (String n : s) a.put(n);
        prefs(c).edit().putString("posted", a.toString()).apply();
    }

    public static void resetPosted(Context c) {
        savePosted(c, new HashSet<>());
    }

    // ---------- times ----------

    /** Parses "8:00, 12:30 19:45" into sorted minutes-of-day. Invalid entries are skipped. */
    public static List<Integer> parseTimes(String raw) {
        List<Integer> out = new ArrayList<>();
        for (String part : raw.split("[,;\\s]+")) {
            String t = part.trim();
            if (t.isEmpty()) continue;
            String[] hm = t.split("[:.hH]");
            try {
                int h = Integer.parseInt(hm[0]);
                int m = hm.length > 1 && !hm[1].isEmpty() ? Integer.parseInt(hm[1]) : 0;
                if (h >= 0 && h < 24 && m >= 0 && m < 60 && !out.contains(h * 60 + m)) out.add(h * 60 + m);
            } catch (Exception ignored) {
            }
        }
        Collections.sort(out);
        return out;
    }

    // ---------- scanning ----------

    private static boolean isMedia(String mime, String name) {
        if (mime != null && (mime.startsWith("video/") || mime.startsWith("image/"))) return true;
        String n = name.toLowerCase(Locale.ROOT);
        return n.matches(".*\\.(mp4|mov|m4v|3gp|webm|mkv|jpg|jpeg|png|webp|gif)$");
    }

    private static String base(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    /** All media in the folder, sorted by file name (so 01, 02, 03… post in order). */
    public static List<Item> scan(Context c, Config k) {
        List<Item> media = new ArrayList<>();
        if (k.folderUri.isEmpty()) return media;
        Uri tree = Uri.parse(k.folderUri);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
                tree, DocumentsContract.getTreeDocumentId(tree));
        Map<String, Uri> txts = new HashMap<>();
        ContentResolver cr = c.getContentResolver();
        try (Cursor cur = cr.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (cur == null) return media;
            while (cur.moveToNext()) {
                String id = cur.getString(0);
                String name = cur.getString(1);
                String mime = cur.getString(2);
                if (name == null) continue;
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                if (name.toLowerCase(Locale.ROOT).endsWith(".txt")) {
                    txts.put(base(name).toLowerCase(Locale.ROOT), doc);
                } else if (isMedia(mime, name)) {
                    Item it = new Item();
                    it.name = name;
                    it.baseName = base(name);
                    it.uri = doc;
                    it.mime = mime;
                    media.add(it);
                }
            }
        } catch (Exception e) {
            return media;
        }
        for (Item it : media) it.txtUri = txts.get(it.baseName.toLowerCase(Locale.ROOT));
        Collections.sort(media, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return media;
    }

    public static String caption(Context c, Item it) {
        if (it.txtUri != null) {
            try (InputStream in = c.getContentResolver().openInputStream(it.txtUri);
                 BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
                String s = sb.toString().trim();
                if (s.startsWith("﻿")) s = s.substring(1); // strip BOM
                if (!s.isEmpty()) return s;
            } catch (Exception ignored) {
            }
        }
        return it.baseName;
    }

    /** Items not posted yet, in order. */
    public static List<Item> remaining(Context c, Config k, List<Item> all) {
        Set<String> done = posted(c);
        List<Item> out = new ArrayList<>();
        for (Item it : all) if (!done.contains(it.name)) out.add(it);
        return out;
    }

    /**
     * Takes the next {@code count} items, marks them as posted, and turns them into posts.
     * When everything has been posted and loop is on, history is cleared and it starts over.
     */
    public static List<Store.Post> takeNext(Context c, Config k, int count) {
        List<Item> all = scan(c, k);
        List<Store.Post> out = new ArrayList<>();
        if (all.isEmpty()) return out;
        Set<String> done = posted(c);
        for (int n = 0; n < count; n++) {
            Item next = null;
            for (Item it : all) {
                if (!done.contains(it.name)) {
                    next = it;
                    break;
                }
            }
            if (next == null) {
                if (!k.loop) break;
                done.clear();
                next = all.get(0);
            }
            done.add(next.name);
            Store.Post p = new Store.Post();
            p.text = caption(c, next);
            p.mediaUri = next.uri.toString();
            p.mediaName = next.name;
            p.mediaTxtUri = next.txtUri == null ? "" : next.txtUri.toString();
            out.add(p);
        }
        savePosted(c, done);
        return out;
    }

    // ---------- after posting: keep / move to "Posted" / delete ----------

    /** True if the app may change files in the chosen folder (needed for move/delete). */
    public static boolean canWrite(Context c, Config k) {
        if (k.folderUri.isEmpty()) return false;
        for (android.content.UriPermission up : c.getContentResolver().getPersistedUriPermissions()) {
            if (up.getUri().toString().equals(k.folderUri) && up.isWritePermission()) return true;
        }
        return false;
    }

    /** Called when a file was posted successfully; the move/delete runs 15 minutes later. */
    public static void queueCleanup(Context c, Store.Post p) {
        queueCleanup(c, p, CLEANUP_DELAY_MS);
    }

    /** Lets a file be picked again (used when its post failed). */
    public static void unmarkPosted(Context c, String name) {
        Set<String> s = posted(c);
        if (s.remove(name)) savePosted(c, s);
    }

    public static void queueCleanup(Context c, Store.Post p, long delayMs) {
        Config k = load(c);
        if (KEEP.equals(k.afterPost) || p.mediaUri.isEmpty()) return;
        try {
            JSONArray a = new JSONArray(prefs(c).getString("cleanup", "[]"));
            for (int i = 0; i < a.length(); i++) {
                if (p.mediaUri.equals(a.getJSONObject(i).optString("uri"))) return; // already queued
            }
            org.json.JSONObject o = new org.json.JSONObject();
            o.put("uri", p.mediaUri);
            o.put("txt", p.mediaTxtUri);
            o.put("name", p.mediaName);
            o.put("at", System.currentTimeMillis() + delayMs);
            a.put(o);
            prefs(c).edit().putString("cleanup", a.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** Moves or deletes posted files whose wait is over. Safe to call often. */
    public static synchronized void runCleanup(Context c, boolean ignoreDelay) {
        Config k = load(c);
        JSONArray a;
        try {
            a = new JSONArray(prefs(c).getString("cleanup", "[]"));
        } catch (Exception e) {
            return;
        }
        if (a.length() == 0) return;
        JSONArray keep = new JSONArray();
        Set<String> postedNames = posted(c);
        long now = System.currentTimeMillis();
        for (int i = 0; i < a.length(); i++) {
            org.json.JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            if (!ignoreDelay && o.optLong("at") > now) {
                keep.put(o);
                continue;
            }
            String name = o.optString("name");
            if (KEEP.equals(k.afterPost)) continue; // setting changed back to keep: drop it
            if (!canWrite(c, k)) {
                PostService.logLine("Can't " + k.afterPost + " " + name
                        + ": choose the folder again to allow changes");
                keep.put(o);
                continue;
            }
            boolean ok = handle(c, k, Uri.parse(o.optString("uri")));
            String txt = o.optString("txt");
            if (ok && !txt.isEmpty()) handle(c, k, Uri.parse(txt));
            if (ok) {
                postedNames.remove(name); // it's gone from the folder, so forget it
                PostService.logLine((DELETE.equals(k.afterPost) ? "🗑 Deleted " : "📦 Moved to Posted: ") + name);
            } else {
                PostService.logLine("Could not " + k.afterPost + " " + name + " (maybe already moved)");
            }
        }
        savePosted(c, postedNames);
        prefs(c).edit().putString("cleanup", keep.toString()).apply();
    }

    private static boolean handle(Context c, Config k, Uri doc) {
        ContentResolver cr = c.getContentResolver();
        try {
            if (DELETE.equals(k.afterPost)) {
                return DocumentsContract.deleteDocument(cr, doc);
            }
            Uri tree = Uri.parse(k.folderUri);
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            Uri posted = postedFolder(c, tree, parent);
            if (posted == null) return false;
            try {
                if (DocumentsContract.moveDocument(cr, doc, parent, posted) != null) return true;
            } catch (Exception ignored) {
                // Some storage doesn't support move (or the name exists): copy, then delete.
            }
            return copyThenDelete(cr, doc, posted);
        } catch (Exception e) {
            return false;
        }
    }

    private static Uri postedFolder(Context c, Uri tree, Uri parent) throws Exception {
        ContentResolver cr = c.getContentResolver();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        try (Cursor cur = cr.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                if (POSTED_FOLDER.equals(cur.getString(1))
                        && DocumentsContract.Document.MIME_TYPE_DIR.equals(cur.getString(2))) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, cur.getString(0));
                }
            }
        }
        return DocumentsContract.createDocument(cr, parent, DocumentsContract.Document.MIME_TYPE_DIR, POSTED_FOLDER);
    }

    private static boolean copyThenDelete(ContentResolver cr, Uri doc, Uri targetDir) throws Exception {
        String name = null, mime = null;
        try (Cursor cur = cr.query(doc, new String[]{
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                name = cur.getString(0);
                mime = cur.getString(1);
            }
        }
        if (name == null) return false;
        Uri out = DocumentsContract.createDocument(cr, targetDir, mime == null ? "application/octet-stream" : mime, name);
        if (out == null) return false;
        try (InputStream in = cr.openInputStream(doc);
             java.io.OutputStream os = cr.openOutputStream(out)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) os.write(buf, 0, n);
        }
        return DocumentsContract.deleteDocument(cr, doc);
    }
}
