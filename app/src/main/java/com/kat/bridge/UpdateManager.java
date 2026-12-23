package com.kat.bridge;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import org.json.JSONObject;
import java.io.File;

// OTA self-update (v4.3): Catherine pushes a new APK over the Tailscale
// bridge (POST /file/upload, then POST /update/push {path}). The app
// verifies the APK, and if it is a newer KatBridge, shows a system
// notification banner (v5.7.9, user preference — toasts get missed).
// Android still requires the user's tap in the system package
// installer — there is no silent install, and the UI says so plainly.
// After the update lands, the next service start deletes the pushed
// APK from Download and shows "Updated to vX".
public class UpdateManager {
    static final String PREFS = "kat_update";
    static final String K_PATH = "pending_path";
    static final String K_CODE = "pending_version_code";
    static final String K_NAME = "pending_version_name";
    static final String K_AT = "pending_pushed_at";
    static final String K_DISMISSED = "dismissed_version_code";
    static final int NOTIF_ID = 5501;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    static long codeOf(PackageInfo pi) {
        return Build.VERSION.SDK_INT >= 28
            ? pi.getLongVersionCode() : pi.versionCode;
    }
    static PackageInfo installed(Context c) {
        try { return c.getPackageManager().getPackageInfo(c.getPackageName(), 0); }
        catch (Exception e) { return null; }
    }
    public static String currentVersionName(Context c) {
        PackageInfo pi = installed(c);
        return pi != null && pi.versionName != null ? pi.versionName : "unknown";
    }
    public static long currentVersionCode(Context c) {
        PackageInfo pi = installed(c);
        return pi != null ? codeOf(pi) : -1;
    }
    public static boolean canInstall(Context c) {
        return Build.VERSION.SDK_INT < 26
            || c.getPackageManager().canRequestPackageInstalls();
    }
    static JSONObject base(Context c) throws Exception {
        return new JSONObject()
            .put("currentVersion", currentVersionName(c))
            .put("currentVersionCode", currentVersionCode(c))
            .put("canRequestInstall", canInstall(c));
    }

    // POST /update/push {path}
    public static JSONObject push(final Context c, JSONObject json) throws Exception {
        String path = json.optString("path", "").trim();
        JSONObject out = base(c);
        if (path.isEmpty())
            return out.put("ok", false).put("error", "path required");
        File f = new File(path);
        if (!f.exists() || !f.isFile())
            return out.put("ok", false).put("error", "file not found: " + path);
        if (!path.toLowerCase().endsWith(".apk"))
            return out.put("ok", false).put("error", "not an .apk file: " + path);
        PackageInfo archive = c.getPackageManager()
            .getPackageArchiveInfo(path, 0);
        if (archive == null)
            return out.put("ok", false)
                .put("error", "not a valid APK (archive info unreadable): " + path);
        if (!c.getPackageName().equals(archive.packageName))
            return out.put("ok", false)
                .put("error", "APK package " + archive.packageName
                    + " is not KatBridge (" + c.getPackageName() + "); refusing");
        long updateCode = codeOf(archive);
        String updateName = archive.versionName != null
            ? archive.versionName : String.valueOf(updateCode);
        boolean newer = updateCode > currentVersionCode(c);
        out.put("ok", true)
            .put("updateVersion", updateName)
            .put("updateVersionCode", updateCode)
            .put("newer", newer)
            .put("path", path)
            .put("sizeBytes", f.length());
        if (!newer) {
            out.put("note", "pushed APK is not newer than installed; "
                + "nothing pending, no installer shown");
            return out;
        }
        prefs(c).edit()
            .putString(K_PATH, path)
            .putLong(K_CODE, updateCode)
            .putString(K_NAME, updateName)
            .putLong(K_AT, System.currentTimeMillis())
            .apply();
        // v5.7.9: system notification banner (heads-up), not a
        // dedicated toast. Tapping it launches the installer.
        // Toast is only a fallback when notifications are disabled.
        prefs(c).edit().remove(K_DISMISSED).apply();
        boolean notif = showUpdateNotification(c);
        boolean toast = false;
        if (!notif) { showUpdateToast(c); toast = true; }
        out.put("pending", true)
            .put("bannerShown", notif || toast)
            .put("toastShown", toast)
            .put("notificationShown", notif)
            .put("notificationsEnabled", notificationsEnabled(c))
            .put("installerLaunched", false)
            .put("note", (notif
                    ? "tap the system notification banner (or POST /update/install, or "
                    : "notifications are off, so a toast was shown instead; tap it (or POST /update/install, or ")
                + "Settings > Software update) — Android requires your "
                + "tap in the system installer; no silent install"
                + (canInstall(c) ? ""
                    : "; also grant 'Install unknown apps' for KatBridge first"));
        return out;
    }

    // POST /update/install
    public static JSONObject install(Context c) throws Exception {
        JSONObject out = base(c);
        String path = prefs(c).getString(K_PATH, null);
        if (path == null)
            return out.put("ok", false)
                .put("error", "no pending update — push one first via POST /update/push");
        out.put("updateVersion", prefs(c).getString(K_NAME, ""))
            .put("updateVersionCode", prefs(c).getLong(K_CODE, -1))
            .put("path", path);
        if (!new File(path).exists()) {
            clear(c);
            return out.put("ok", false)
                .put("error", "pending update file is gone: " + path + " (cleared)");
        }
        boolean launched = launchInstaller(c);
        out.put("ok", launched)
            .put("installerLaunched", launched);
        if (!canInstall(c))
            out.put("needsInstallPermission", true)
                .put("note", "grant 'Install unknown apps' for KatBridge "
                    + "(Settings screen opened), then tap Install again");
        else
            out.put("note", "system installer opened — your tap on "
                + "Install there completes the update");
        if (!launched) out.put("error", "could not launch package installer");
        return out;
    }

    // GET /update/status
    public static JSONObject status(Context c) throws Exception {
        JSONObject out = base(c).put("ok", true);
        String path = prefs(c).getString(K_PATH, null);
        if (path == null) return out.put("pending", false);
        boolean exists = new File(path).exists();
        return out.put("pending", true)
            .put("updateVersion", prefs(c).getString(K_NAME, ""))
            .put("updateVersionCode", prefs(c).getLong(K_CODE, -1))
            .put("path", path)
            .put("fileExists", exists)
            .put("notificationsEnabled", notificationsEnabled(c))
            .put("notificationDismissed",
                prefs(c).getLong(K_DISMISSED, -1)
                    == prefs(c).getLong(K_CODE, -2))
            .put("pushedAt", prefs(c).getLong(K_AT, 0));
    }

    // Launch the system package installer for the pending APK via our
    // content provider. If install-unknown-apps is not granted, open
    // that settings screen instead (installer would just refuse).
    public static boolean launchInstaller(final Context c) {
        final String path = prefs(c).getString(K_PATH, null);
        if (path == null || !new File(path).exists()) return false;
        try {
            Intent i;
            if (!canInstall(c)) {
                i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + c.getPackageName()));
            } else {
                Uri uri = KatFileProvider.uriFor(c, new File(path));
                i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            KatToast.MAIN.post(() -> {
                try { c.startActivity(i); } catch (Exception ignored) {}
            });
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static void clear(Context c) {
        prefs(c).edit().remove(K_PATH).remove(K_CODE)
            .remove(K_NAME).remove(K_AT).apply();
    }

    // Called on service start (and safe to call any time): if the
    // installed version has caught up with the pending update, the
    // update landed — delete the pushed APK and celebrate once.
    public static void checkAfterUpdate(final Context c) {
        try {
            String path = prefs(c).getString(K_PATH, null);
            if (path == null) return;
            long pendingCode = prefs(c).getLong(K_CODE, -1);
            String pendingName = prefs(c).getString(K_NAME, "");
            if (pendingCode > 0 && currentVersionCode(c) >= pendingCode) {
                boolean deleted = false;
                try { deleted = new File(path).delete(); }
                catch (Exception ignored) {}
                clear(c);
                cancelNotification(c);
                KatToast.showOverlay(c,
                    "Updated to v" + currentVersionName(c) + " 💚");
                android.util.Log.i("KatBridge",
                    "ota cleanup deleted=" + deleted + " path=" + path
                        + " was v" + pendingName);
            } else if (!new File(path).exists()) {
                clear(c); // pushed file vanished before install
            }
        } catch (Exception ignored) {}
    }

    public static boolean hasPending(Context c) {
        String path = prefs(c).getString(K_PATH, null);
        return path != null && new File(path).exists();
    }
    public static String pendingVersionName(Context c) {
        return prefs(c).getString(K_NAME, "");
    }
    // v5.7.9: OTA visibility is a system notification banner
    // (heads-up, high-importance channel), per user request —
    // dedicated toasts/banners get missed. The premium toast is
    // kept only as a fallback when notifications are disabled.
    static final String CHANNEL_ID = "kat_update_banner";

    public static boolean notificationsEnabled(Context c) {
        try {
            android.app.NotificationManager nm = c.getSystemService(
                android.app.NotificationManager.class);
            if (nm == null || !nm.areNotificationsEnabled()) return false;
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch =
                    nm.getNotificationChannel(CHANNEL_ID);
                if (ch != null && ch.getImportance()
                        == android.app.NotificationManager.IMPORTANCE_NONE)
                    return false;
            }
            return true;
        } catch (Exception ignored) { return false; }
    }

    public static boolean showUpdateNotification(Context c) {
        if (!hasPending(c) || !notificationsEnabled(c)) return false;
        try {
            android.app.NotificationManager nm = c.getSystemService(
                android.app.NotificationManager.class);
            if (nm == null) return false;
            if (Build.VERSION.SDK_INT >= 26) {
                android.app.NotificationChannel ch =
                    new android.app.NotificationChannel(CHANNEL_ID,
                        "KatBridge updates",
                        android.app.NotificationManager.IMPORTANCE_HIGH);
                ch.setDescription("New KatBridge version ready to install");
                nm.createNotificationChannel(ch);
            }
            android.app.PendingIntent installPi = pending(c,
                UpdateReceiver.ACTION_INSTALL, 55011);
            android.app.PendingIntent dismissPi = pending(c,
                UpdateReceiver.ACTION_DISMISS, 55012);
            android.app.Notification.Builder b =
                Build.VERSION.SDK_INT >= 26
                    ? new android.app.Notification.Builder(c, CHANNEL_ID)
                    : new android.app.Notification.Builder(c);
            b.setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("KatBridge update ready")
                .setContentText("v" + pendingVersionName(c)
                    + " — tap to install")
                .setStyle(new android.app.Notification.BigTextStyle()
                    .bigText("KatBridge v" + pendingVersionName(c)
                        + " is ready. Tap to open the installer; "
                        + "Android will ask you to confirm."))
                .setContentIntent(installPi)
                .setDeleteIntent(dismissPi)
                .setAutoCancel(true)
                .setCategory(android.app.Notification.CATEGORY_STATUS)
                .setVisibility(android.app.Notification.VISIBILITY_PUBLIC)
                .addAction(new android.app.Notification.Action.Builder(
                    android.R.drawable.stat_sys_download_done,
                    "Install", installPi).build())
                .addAction(new android.app.Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "Later", dismissPi).build());
            if (Build.VERSION.SDK_INT < 26)
                b.setPriority(android.app.Notification.PRIORITY_HIGH);
            nm.notify(NOTIF_ID, b.build());
            return true;
        } catch (Exception ignored) { return false; }
    }

    private static android.app.PendingIntent pending(Context c,
            String action, int req) {
        Intent i = new Intent(c, UpdateReceiver.class).setAction(action);
        int flags = android.app.PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23)
            flags |= android.app.PendingIntent.FLAG_IMMUTABLE;
        return android.app.PendingIntent.getBroadcast(c, req, i, flags);
    }

    static void dismissNotification(Context c) {
        long code = prefs(c).getLong(K_CODE, -1);
        if (code > 0) prefs(c).edit().putLong(K_DISMISSED, code).apply();
        cancelNotification(c);
    }

    public static void showUpdateToast(Context c) {
        if (!hasPending(c)) return;
        KatToast.showOverlay(c, "Update ready",
            "KatBridge v" + pendingVersionName(c) + " — tap to install",
            "Install", () -> launchInstaller(c), 15000);
    }
    public static void showUpdateToast(android.app.Activity a) {
        if (!hasPending(a)) return;
        KatToast.dismissOverlay();
        KatToast.show(a, "Update ready",
            "KatBridge v" + pendingVersionName(a) + " — tap to install",
            "Install", () -> launchInstaller(a), 15000);
    }
    static void cancelNotification(Context c) {
        try {
            android.app.NotificationManager nm = c.getSystemService(
                android.app.NotificationManager.class);
            if (nm != null) {
                nm.cancel(NOTIF_ID);
                // Remove only the legacy pre-v5.7.9 channel; never
                // delete the banner channel (that resets user prefs).
                if (Build.VERSION.SDK_INT >= 26)
                    nm.deleteNotificationChannel("kat_update");
            }
        } catch (Exception ignored) {}
    }
    // Check on app open/resume: clear if installed; if still pending
    // and not dismissed, re-post the system banner (toast fallback
    // only when notifications are off).
    public static void checkOnResume(android.app.Activity a) {
        checkAfterUpdate(a);
        if (!hasPending(a)) { cancelNotification(a); return; }
        boolean dismissed = prefs(a).getLong(K_DISMISSED, -1)
            == prefs(a).getLong(K_CODE, -2);
        if (dismissed) return;
        if (!showUpdateNotification(a)) showUpdateToast(a);
    }

}
