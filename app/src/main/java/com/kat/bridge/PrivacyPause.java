package com.kat.bridge;
import android.content.Context;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

// v4.19 Privacy Pause: suspend remote (Tailscale) access while local
// features (Salah, notes, reminders, UI) keep working. Only a minimal
// /health reply is allowed remotely so Catherine can tell "paused"
// from "offline"; it carries no battery/device data.
public final class PrivacyPause {
    private PrivacyPause() {}
    static final String PREFS = "kat_privacy";
    static final String KEY_UNTIL = "paused_until_ms"; // 0=off, MAX=indefinite
    public static long until(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getLong(KEY_UNTIL, 0);
    }
    public static boolean isPaused(Context c) {
        long u = until(c);
        if (u == 0) return false;
        if (u == Long.MAX_VALUE) return true;
        if (System.currentTimeMillis() < u) return true;
        // expired: clear lazily
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_UNTIL).apply();
        return false;
    }
    public static boolean isIndefinite(Context c) {
        return until(c) == Long.MAX_VALUE;
    }
    public static void pauseMinutes(Context c, long minutes) {
        long u = minutes <= 0 ? Long.MAX_VALUE
                : System.currentTimeMillis() + minutes * 60000L;
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putLong(KEY_UNTIL, u).apply();
    }
    public static void resume(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .remove(KEY_UNTIL).apply();
    }
    public static String label(Context c) {
        if (!isPaused(c)) return "Off — remote access allowed";
        if (isIndefinite(c)) return "Paused until you resume it";
        long u = until(c);
        long mins = Math.max(1, (u - System.currentTimeMillis() + 59999) / 60000);
        String at = new SimpleDateFormat("h:mm a", Locale.US).format(new Date(u));
        return "Paused · " + mins + " min left · resumes " + at;
    }
}
