package com.kat.bridge;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.OpenableColumns;
import android.database.Cursor;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.KeySpec;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import android.security.keystore.*;

// v5.4 Vault: private photos/videos/files, encrypted at rest.
// - AES-256-GCM, key generated in Android Keystore (never leaves it).
// - Unlock requires BOTH system biometric (when enrolled) AND a
//   custom PIN. PIN stored only as PBKDF2-HMAC-SHA256 hash + salt.
// - No cloud, no endpoint exposes vault contents. Auto-lock on
//   background / timeout (enforced by UI calling lock()).
public class Vault {
    static final String PREFS = "kat_vault";
    static final String KEY_ALIAS = "kat_vault_key";
    static volatile boolean unlocked = false;
    static volatile long unlockedAt = 0;
    // v5.4.1: document picker pauses the activity; auto-lock must
    // not fire while an import pick is in flight (root cause of
    // 'import failing': onPause locked vault before importUri ran).
    static volatile boolean pickerPending = false;
    static final long AUTO_LOCK_MS = 2 * 60 * 1000L;

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "vault");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    static File indexFile(Context c) { return new File(dir(c), "index.json"); }

    public static boolean isSetUp(Context c) {
        return prefs(c).contains("pin_hash");
    }
    public static boolean isUnlocked() {
        if (unlocked && System.currentTimeMillis() - unlockedAt > AUTO_LOCK_MS)
            lock();
        return unlocked;
    }
    public static void lock() { unlocked = false; unlockedAt = 0; }
    static void markUnlocked() {
        unlocked = true; unlockedAt = System.currentTimeMillis();
    }
    public static void touch() {
        if (unlocked) unlockedAt = System.currentTimeMillis();
    }

    // ---- PIN (PBKDF2, salted, never plaintext) ----
    static byte[] pbkdf2(String pin, byte[] salt) throws Exception {
        KeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, 120000, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).getEncoded();
    }
    public static synchronized boolean setPin(Context c, String pin)
            throws Exception {
        if (pin == null || pin.length() < 4) return false;
        byte[] salt = new byte[16];
        SecureRandom.getInstanceStrong().nextBytes(salt);
        prefs(c).edit()
            .putString("pin_salt", Base64.getEncoder().encodeToString(salt))
            .putString("pin_hash",
                Base64.getEncoder().encodeToString(pbkdf2(pin, salt)))
            .apply();
        return true;
    }
    public static synchronized boolean verifyPin(Context c, String pin) {
        try {
            SharedPreferences p = prefs(c);
            byte[] salt = Base64.getDecoder().decode(p.getString("pin_salt", ""));
            byte[] expected = Base64.getDecoder()
                .decode(p.getString("pin_hash", ""));
            byte[] actual = pbkdf2(pin == null ? "" : pin, salt);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception e) { return false; }
    }

    // ---- Biometric (framework BiometricPrompt, API 28+) ----
    public static boolean biometricAvailable(Context c) {
        try {
            if (Build.VERSION.SDK_INT < 28) return false;
            if (c.getPackageManager().hasSystemFeature(
                    PackageManager.FEATURE_FINGERPRINT) == false
                    && Build.VERSION.SDK_INT < 29) return false;
            BiometricManager bm = c.getSystemService(BiometricManager.class);
            if (bm == null) return false;
            int r = Build.VERSION.SDK_INT >= 30
                ? bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                : bm.canAuthenticate();
            return r == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Throwable t) { return false; }
    }
    // Callback on main thread. If no biometric enrolled, caller falls
    // back to PIN-only and must say so in UI.
    public static void authenticate(Activity a, Runnable onOk,
            java.util.function.Consumer<String> onErr) {
        try {
            BiometricPrompt.Builder b = new BiometricPrompt.Builder(a)
                .setTitle("Unlock Vault")
                .setSubtitle("Biometric check, then your PIN")
                .setNegativeButton("Cancel", a.getMainExecutor(),
                    (d, w) -> onErr.accept("cancelled"));
            BiometricPrompt prompt = b.build();
            prompt.authenticate(new CancellationSignal(), a.getMainExecutor(),
                new BiometricPrompt.AuthenticationCallback() {
                    public void onAuthenticationSucceeded(
                            BiometricPrompt.AuthenticationResult r) {
                        onOk.run();
                    }
                    public void onAuthenticationError(int code, CharSequence msg) {
                        onErr.accept(String.valueOf(msg));
                    }
                    public void onAuthenticationFailed() {
                        onErr.accept("not recognised, try again");
                    }
                });
        } catch (Throwable t) { onErr.accept(String.valueOf(t.getMessage())); }
    }

    // ---- Keystore AES-GCM ----
    static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(KEY_ALIAS))
            return ((KeyStore.SecretKeyEntry) ks.getEntry(KEY_ALIAS, null))
                .getSecretKey();
        KeyGenerator kg = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        kg.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
        return kg.generateKey();
    }
    // File format: 12-byte IV || ciphertext.
    static void encryptStream(InputStream in, File out) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(iv);
            try (CipherOutputStream cos = new CipherOutputStream(fos, cipher)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) cos.write(buf, 0, n);
            }
        }
    }
    static byte[] decryptBytes(File f, long maxBytes) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] iv = new byte[12];
            if (in.read(iv) != 12) throw new IOException("vault file corrupt");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(),
                new GCMParameterSpec(128, iv));
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            try (CipherInputStream cis = new CipherInputStream(in, cipher)) {
                byte[] buf = new byte[65536]; int n; long total = 0;
                while ((n = cis.read(buf)) > 0) {
                    total += n;
                    if (total > maxBytes) throw new IOException("file too large");
                    bos.write(buf, 0, n);
                }
            }
            return bos.toByteArray();
        }
    }
    static void decryptToFile(File f, File out) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] iv = new byte[12];
            if (in.read(iv) != 12) throw new IOException("vault file corrupt");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(),
                new GCMParameterSpec(128, iv));
            try (CipherInputStream cis = new CipherInputStream(in, cipher);
                 FileOutputStream fos = new FileOutputStream(out)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = cis.read(buf)) > 0) fos.write(buf, 0, n);
            }
        }
    }

    // ---- Index ----
    static synchronized JSONArray loadIndex(Context c) {
        try {
            File f = indexFile(c);
            if (!f.exists()) return new JSONArray();
            byte[] data = decryptBytes(f, 4 * 1024 * 1024);
            return new JSONArray(new String(data, StandardCharsets.UTF_8));
        } catch (Exception e) { return new JSONArray(); }
    }
    static synchronized void saveIndex(Context c, JSONArray a) throws Exception {
        encryptStream(new ByteArrayInputStream(
            a.toString().getBytes(StandardCharsets.UTF_8)), indexFile(c));
    }
    public static synchronized JSONArray list(Context c) {
        return isUnlocked() ? loadIndex(c) : new JSONArray();
    }
    static String displayName(Context c, Uri uri) {
        try (Cursor cur = c.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cur != null && cur.moveToFirst()) return cur.getString(0);
        } catch (Exception ignored) {}
        String s = uri.getLastPathSegment();
        return s == null ? "file" : s;
    }
    public static synchronized JSONObject importUri(Context c, Uri uri)
            throws Exception { return importUri(c, uri, ""); }
    public static synchronized JSONObject importUri(Context c, Uri uri,
            String folder) throws Exception {
        if (!isUnlocked())
            return new JSONObject().put("ok", false)
                .put("error", "vault locked before import started — "
                    + "unlock and try again");
        touch(); // large files: don't auto-lock mid-import
        String name = displayName(c, uri);
        String mime = c.getContentResolver().getType(uri);
        if (mime == null) mime = "application/octet-stream";
        String id = UUID.randomUUID().toString();
        File out = new File(dir(c), id + ".enc");
        long size = 0;
        try (InputStream in = c.getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("cannot open selected file");
            // Count while encrypting via a tee stream.
            final long[] count = {0};
            InputStream counting = new FilterInputStream(in) {
                public int read(byte[] b, int off, int len) throws IOException {
                    int n = super.read(b, off, len);
                    if (n > 0) count[0] += n;
                    return n;
                }
            };
            encryptStream(counting, out);
            size = count[0];
        } catch (Exception e) {
            out.delete(); // no orphan partial .enc
            throw new IOException("could not read/encrypt " + name
                + ": " + e.getMessage());
        }
        JSONArray idx;
        try { idx = indexFile(c).exists()
                ? new JSONArray(new String(
                    decryptBytes(indexFile(c), 4 * 1024 * 1024),
                    StandardCharsets.UTF_8))
                : new JSONArray(); }
        catch (Exception e) {
            out.delete();
            throw new IOException("vault index unreadable, import "
                + "aborted to protect existing items: " + e.getMessage());
        }
        JSONObject item = new JSONObject().put("id", id).put("name", name)
            .put("mime", mime).put("size", size)
            .put("folder", folder == null ? "" : folder)
            .put("durationMs", probeDuration(c, uri, mime))
            .put("ts", System.currentTimeMillis());
        idx.put(item);
        saveIndex(c, idx);
        touch();
        return new JSONObject().put("ok", true).put("item", item)
            .put("count", idx.length());
    }
    static JSONObject find(Context c, String id) {
        JSONArray idx = loadIndex(c);
        for (int i = 0; i < idx.length(); i++) {
            JSONObject o = idx.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) return o;
        }
        return null;
    }
    public static byte[] readItem(Context c, String id) throws Exception {
        if (!isUnlocked()) throw new IOException("vault locked");
        touch();
        return decryptBytes(new File(dir(c), id + ".enc"),
            64L * 1024 * 1024);
    }
    // Decrypt to a private cache file for VideoView; caller deletes.
    public static File decryptToCache(Context c, String id, String ext)
            throws Exception {
        if (!isUnlocked()) throw new IOException("vault locked");
        File out = new File(c.getCacheDir(),
            "vault_preview_" + id + ext);
        decryptToFile(new File(dir(c), id + ".enc"), out);
        touch();
        return out;
    }
    public static synchronized JSONObject delete(Context c, String id)
            throws Exception {
        if (!isUnlocked())
            return new JSONObject().put("ok", false).put("error", "vault locked");
        JSONArray idx = loadIndex(c), keep = new JSONArray();
        int removed = 0;
        for (int i = 0; i < idx.length(); i++) {
            JSONObject o = idx.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) removed++;
            else if (o != null) keep.put(o);
        }
        new File(dir(c), id + ".enc").delete();
        saveIndex(c, keep);
        touch();
        return new JSONObject().put("ok", true).put("removed", removed)
            .put("count", keep.length());
    }
    public static synchronized JSONObject export(Context c, String id)
            throws Exception {
        if (!isUnlocked())
            return new JSONObject().put("ok", false).put("error", "vault locked");
        JSONObject item = find(c, id);
        if (item == null)
            return new JSONObject().put("ok", false).put("error", "not found");
        File dl = new File(android.os.Environment
            .getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_DOWNLOADS),
            "KatBridgeVaultExport");
        if (!dl.exists()) dl.mkdirs();
        File out = new File(dl, item.optString("name", id));
        decryptToFile(new File(dir(c), id + ".enc"), out);
        touch();
        return new JSONObject().put("ok", true).put("path", out.getPath());
    }

    // ---- v5.5 Safe Folder data layer ----
    static long probeDuration(Context c, Uri uri, String mime) {
        if (mime == null || !mime.startsWith("video")) return 0;
        android.media.MediaMetadataRetriever r =
            new android.media.MediaMetadataRetriever();
        try {
            r.setDataSource(c, uri);
            String d = r.extractMetadata(
                android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) { return 0; }
        finally { try { r.release(); } catch (Exception ignored) {} }
    }
    public static synchronized java.util.List<String> folders(Context c) {
        java.util.TreeSet<String> out = new java.util.TreeSet<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("folders", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.optString(i));
        } catch (Exception ignored) {}
        if (isUnlocked()) {
            JSONArray idx = loadIndex(c);
            for (int i = 0; i < idx.length(); i++) {
                String f = idx.optJSONObject(i) == null ? ""
                    : idx.optJSONObject(i).optString("folder");
                if (!f.isEmpty()) out.add(f);
            }
        }
        out.remove("");
        return new ArrayList<>(out);
    }
    public static synchronized boolean addFolder(Context c, String name) {
        name = name == null ? "" : name.trim();
        if (name.isEmpty()) return false;
        java.util.List<String> f = folders(c);
        if (!f.contains(name)) f.add(name);
        JSONArray a = new JSONArray();
        for (String x : f) a.put(x);
        prefs(c).edit().putString("folders", a.toString()).apply();
        return true;
    }
    static synchronized JSONObject mutate(Context c,
            java.util.function.Consumer<JSONObject> fn,
            java.util.Set<String> ids) throws Exception {
        if (!isUnlocked())
            return new JSONObject().put("ok", false).put("error", "vault locked");
        JSONArray idx = loadIndex(c); int n = 0;
        for (int i = 0; i < idx.length(); i++) {
            JSONObject o = idx.optJSONObject(i);
            if (o != null && ids.contains(o.optString("id"))) { fn.accept(o); n++; }
        }
        saveIndex(c, idx); touch();
        return new JSONObject().put("ok", true).put("changed", n);
    }
    public static JSONObject rename(Context c, String id, String name)
            throws Exception {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty())
            return new JSONObject().put("ok", false).put("error", "name empty");
        return mutate(c, o -> { try { o.put("name", clean); }
            catch (Exception ignored) {} },
            new java.util.HashSet<>(java.util.Collections.singletonList(id)));
    }
    public static JSONObject move(Context c, java.util.Set<String> ids,
            String folder) throws Exception {
        if (folder != null && !folder.isEmpty()) addFolder(c, folder);
        return mutate(c, o -> { try { o.put("folder",
            folder == null ? "" : folder); } catch (Exception ignored) {} }, ids);
    }
    public static synchronized JSONObject deleteMany(Context c,
            java.util.Set<String> ids) throws Exception {
        if (!isUnlocked())
            return new JSONObject().put("ok", false).put("error", "vault locked");
        JSONArray idx = loadIndex(c), keep = new JSONArray(); int removed = 0;
        for (int i = 0; i < idx.length(); i++) {
            JSONObject o = idx.optJSONObject(i);
            if (o != null && ids.contains(o.optString("id"))) {
                new File(dir(c), o.optString("id") + ".enc").delete(); removed++;
            } else if (o != null) keep.put(o);
        }
        saveIndex(c, keep); touch();
        return new JSONObject().put("ok", true).put("removed", removed)
            .put("count", keep.length());
    }
    public static synchronized JSONObject exportMany(Context c,
            java.util.Set<String> ids) throws Exception {
        int done = 0; StringBuilder err = new StringBuilder();
        for (String id : ids) {
            JSONObject r = export(c, id);
            if (r.optBoolean("ok")) done++;
            else err.append(r.optString("error")).append("; ");
        }
        return new JSONObject().put("ok", done > 0).put("exported", done)
            .put("error", err.toString());
    }
    public static long storageUsed(Context c) {
        long total = 0;
        File[] fs = dir(c).listFiles();
        if (fs != null) for (File f : fs) total += f.length();
        return total;
    }
    // Decrypt to cache/vault_share for share sheet; caller/provider
    // restrict to that folder. Returns file or null.
    public static File decryptForShare(Context c, String id, String name)
            throws Exception {
        if (!isUnlocked()) throw new IOException("vault locked");
        File d = new File(c.getCacheDir(), "vault_share");
        if (!d.exists()) d.mkdirs();
        String safe = name == null ? id : name.replaceAll("[^A-Za-z0-9._-]", "_");
        File out = new File(d, id.substring(0, Math.min(8, id.length()))
            + "_" + safe);
        decryptToFile(new File(dir(c), id + ".enc"), out);
        touch();
        return out;
    }
    public static JSONObject status(Context c) throws Exception {
        return new JSONObject().put("ok", true)
            .put("setUp", isSetUp(c))
            .put("unlocked", isUnlocked())
            .put("biometricAvailable", biometricAvailable(c))
            .put("count", isUnlocked() ? loadIndex(c).length() : -1)
            .put("note", "Vault contents are never exposed over the bridge.");
    }
}
