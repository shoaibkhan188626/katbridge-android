package com.kat.bridge;
import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileNotFoundException;

// Minimal FileProvider stand-in (manual build has no AndroidX): serves
// exactly one thing — the pending OTA update APK — to the system
// package installer via a content:// URI with a read grant. Any other
// path is refused.
public class KatFileProvider extends ContentProvider {
    public static final String AUTHORITY = "com.kat.bridge.fileprovider";

    public static Uri uriFor(Context c, File f) {
        return new Uri.Builder()
            .scheme("content")
            .authority(AUTHORITY)
            .appendPath("update")
            .appendPath(f.getName())
            .build();
    }
    public boolean onCreate() { return true; }
    // v5.4: search results open shared-storage files through here.
    public static Uri uriForShare(Context c, File f) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY)
            .appendPath("share")
            .appendPath(Uri.encode(f.getAbsolutePath())).build();
    }
    public static Uri uriForFile(Context c, File f) {
        return new Uri.Builder().scheme("content").authority(AUTHORITY)
            .appendPath("file")
            .appendPath(Uri.encode(f.getAbsolutePath()))
            .build();
    }
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        Context c = getContext();
        if (c == null) throw new FileNotFoundException("no context");
        java.util.List<String> seg = uri.getPathSegments();
        if (seg.size() >= 2 && seg.get(0).equals("file")) {
            try {
                File f = new File(Uri.decode(seg.get(1)));
                String canon = f.getCanonicalPath();
                String root = android.os.Environment
                    .getExternalStorageDirectory().getCanonicalPath();
                boolean shared = canon.equals(root)
                    || canon.startsWith(root + File.separator)
                    || canon.startsWith("/storage/");
                if (!shared || !f.exists() || f.isDirectory())
                    throw new FileNotFoundException(
                        "file not found in shared storage: " + f.getName());
                return ParcelFileDescriptor.open(f,
                    ParcelFileDescriptor.MODE_READ_ONLY);
            } catch (java.io.IOException e) {
                throw new FileNotFoundException(e.getMessage());
            }
        }
        if (seg.size() >= 2 && seg.get(0).equals("share")) {
            try {
                File f = new File(Uri.decode(seg.get(1)));
                String canon = f.getCanonicalPath();
                String root = new File(c.getCacheDir(), "vault_share")
                    .getCanonicalPath();
                if (!canon.startsWith(root + File.separator) || !f.exists())
                    throw new FileNotFoundException("not a vault share file");
                return ParcelFileDescriptor.open(f,
                    ParcelFileDescriptor.MODE_READ_ONLY);
            } catch (java.io.IOException e) {
                throw new FileNotFoundException(e.getMessage());
            }
        }
        String pending = UpdateManager.prefs(c)
            .getString(UpdateManager.K_PATH, null);
        if (pending == null)
            throw new FileNotFoundException("no pending update");
        File f = new File(pending);
        // Only the exact pending APK, read-only.
        if (!f.exists() || !f.getName().equals(uri.getLastPathSegment()))
            throw new FileNotFoundException("not the pending update");
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }
    // v5.4.1: proper MIME by extension (docs were */* before, so
    // viewers refused/mishandled pdf/docx/xlsx/txt).
    public static String mimeForName(String name) {
        if (name == null) return "*/*";
        String n = name.toLowerCase();
        int dot = n.lastIndexOf('.');
        String ext = dot >= 0 ? n.substring(dot + 1) : "";
        String m = android.webkit.MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(ext);
        if (m != null) return m;
        switch (ext) {
            case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xlsx": return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "pptx": return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "doc": return "application/msword";
            case "xls": return "application/vnd.ms-excel";
            case "ppt": return "application/vnd.ms-powerpoint";
            case "md": case "log": return "text/plain";
            case "mkv": return "video/x-matroska";
            case "webp": return "image/webp";
            case "heic": return "image/heic";
            case "flac": return "audio/flac";
            case "zip": return "application/zip";
            case "apk": return "application/vnd.android.package-archive";
            default: return "*/*";
        }
    }
    public String getType(Uri uri) {
        java.util.List<String> seg = uri.getPathSegments();
        if (seg.size() >= 2 && (seg.get(0).equals("file")
                || seg.get(0).equals("share")))
            return mimeForName(new File(Uri.decode(seg.get(1))).getName());
        return "application/vnd.android.package-archive";
    }
    // v5.4.1: viewers need DISPLAY_NAME/SIZE; null cursor broke docs.
    public Cursor query(Uri u, String[] p, String s, String[] a, String o) {
        java.util.List<String> seg = u.getPathSegments();
        if (seg.size() < 2 || !(seg.get(0).equals("file")
                || seg.get(0).equals("share"))) return null;
        File f = new File(Uri.decode(seg.get(1)));
        android.database.MatrixCursor cur = new android.database.MatrixCursor(
            new String[]{android.provider.OpenableColumns.DISPLAY_NAME,
                android.provider.OpenableColumns.SIZE});
        cur.addRow(new Object[]{f.getName(),
            f.exists() ? f.length() : 0L});
        return cur;
    }
    public Uri insert(Uri u, ContentValues v) { return null; }
    public int delete(Uri u, String s, String[] a) { return 0; }
    public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
