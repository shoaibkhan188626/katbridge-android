package com.kat.bridge;
import android.content.Context;
import java.security.MessageDigest;
import java.security.SecureRandom;
// v5.1 local-access token. Loopback (127.0.0.1) is reachable by any
// app or web page on the phone, so it is NOT trusted by itself.
// Callers on loopback must present this token in the X-Kat-Token
// header (or Authorization: Bearer <token>). Tailscale-range callers
// remain allowed: the tailnet is the trust boundary there.
// The token is generated on the phone, stored in private prefs, and
// shown only in Settings (copy / rotate). It is never served by any
// endpoint.
public final class BridgeToken {
    private BridgeToken() {}
    static final String PREFS = "kat_security";
    public static synchronized String getOrCreate(Context c) {
        android.content.SharedPreferences p =
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String t = p.getString("local_token", null);
        if (t == null || t.length() < 32) {
            t = generate();
            p.edit().putString("local_token", t).apply();
        }
        return t;
    }
    public static synchronized String rotate(Context c) {
        String t = generate();
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("local_token", t).apply();
        return t;
    }
    static String generate() {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }
    public static boolean matches(Context c, String presented) {
        if (presented == null) return false;
        String t = getOrCreate(c);
        return MessageDigest.isEqual(
            t.getBytes(java.nio.charset.StandardCharsets.UTF_8),
            presented.trim().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    public static String masked(Context c) {
        String t = getOrCreate(c);
        return t.substring(0, 4) + "\u2026" + t.substring(t.length() - 4);
    }
}
