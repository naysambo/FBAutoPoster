package com.autopost.fb;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Serves the images you attached so the Facebook app can read them.
 * Only files in the app's own "images" folder are served, and only to apps
 * given a one-time read grant.
 */
public class ImageProvider extends ContentProvider {

    public static final String AUTHORITY = "com.autopost.fb.images";

    public static Uri uriFor(File f) {
        return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(f.getName()));
    }

    /** For a video/image inside the chosen folder: content://…/m/<document uri>/<file name> */
    public static Uri uriForDocument(Uri doc, String fileName) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY)
                .appendPath("m").appendPath(doc.toString()).appendPath(fileName).build();
    }

    /** Returns the folder document behind a proxied Uri, or null for a private-file Uri. */
    private static Uri documentFor(Uri uri) {
        java.util.List<String> seg = uri.getPathSegments();
        if (seg.size() == 3 && "m".equals(seg.get(0))) return Uri.parse(seg.get(1));
        return null;
    }

    private File fileFor(Uri uri) throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        if (name == null || name.contains("/") || name.contains("..")) {
            throw new FileNotFoundException("bad name");
        }
        File f = new File(new File(getContext().getFilesDir(), "images"), name);
        if (!f.exists()) throw new FileNotFoundException(name);
        return f;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Uri doc = documentFor(uri);
        if (doc != null) {
            // Open with this app's own folder permission and hand the file to the caller.
            long id = android.os.Binder.clearCallingIdentity();
            try {
                return getContext().getContentResolver().openFileDescriptor(doc, "r");
            } finally {
                android.os.Binder.restoreCallingIdentity(id);
            }
        }
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String n = uri.getLastPathSegment() == null ? "" : uri.getLastPathSegment().toLowerCase();
        if (n.endsWith(".mp4") || n.endsWith(".m4v")) return "video/mp4";
        if (n.endsWith(".mov")) return "video/quicktime";
        if (n.endsWith(".3gp")) return "video/3gpp";
        if (n.endsWith(".webm")) return "video/webm";
        if (n.endsWith(".mkv")) return "video/x-matroska";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        return "image/jpeg";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        try {
            if (documentFor(uri) != null) {
                MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME});
                c.addRow(new Object[]{uri.getLastPathSegment()});
                return c;
            }
            File f = fileFor(uri);
            MatrixCursor c = new MatrixCursor(new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE});
            c.addRow(new Object[]{f.getName(), f.length()});
            return c;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String s, String[] a) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues v, String s, String[] a) {
        return 0;
    }
}
