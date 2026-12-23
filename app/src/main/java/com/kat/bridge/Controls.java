package com.kat.bridge;
import android.Manifest;
import android.app.KeyguardManager;
import android.bluetooth.BluetoothAdapter;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.AudioManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.CallLog;
import android.provider.ContactsContract;
import android.provider.Settings;
import android.provider.Telephony;
import android.telephony.SmsManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// Device control endpoints (v2.0). Every method returns JSON; permission
// problems come back as {ok:false,error:"..."} naming the exact permission.
public class Controls {
    static JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }
    static JSONObject err(String m) throws Exception {
        return new JSONObject().put("ok", false).put("error", m);
    }
    static boolean has(Context c, String perm) {
        return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }
    static JSONObject needPerm(String perm) throws Exception {
        return err("missing permission: " + perm + " — grant it in the KatBridge app Permissions section");
    }
    // Run on main thread and wait (clipboard etc. prefer it).
    interface MainTask { void run() throws Exception; }
    static void onMain(MainTask t) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) { t.run(); return; }
        CountDownLatch latch = new CountDownLatch(1);
        Exception[] ex = new Exception[1];
        new Handler(Looper.getMainLooper()).post(() -> {
            try { t.run(); } catch (Exception e) { ex[0] = e; }
            latch.countDown();
        });
        latch.await(5, TimeUnit.SECONDS);
        if (ex[0] != null) throw ex[0];
    }

    // ---------- volume ----------
    static int streamId(String s) {
        switch (s == null ? "music" : s.toLowerCase()) {
            case "ring": return AudioManager.STREAM_RING;
            case "alarm": return AudioManager.STREAM_ALARM;
            case "notification": return AudioManager.STREAM_NOTIFICATION;
            case "call": case "voice": return AudioManager.STREAM_VOICE_CALL;
            case "system": return AudioManager.STREAM_SYSTEM;
            default: return AudioManager.STREAM_MUSIC;
        }
    }
    static JSONObject streamJson(AudioManager am, String name) throws Exception {
        int id = streamId(name);
        int cur = am.getStreamVolume(id), max = am.getStreamMaxVolume(id);
        return new JSONObject().put("stream", name).put("level", cur).put("max", max)
            .put("percent", max > 0 ? Math.round(cur * 100f / max) : 0)
            .put("muted", Build.VERSION.SDK_INT >= 23 && am.isStreamMute(id));
    }
    public static JSONObject volumeGet(Context c) throws Exception {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        JSONObject o = ok();
        for (String s : new String[]{"music", "ring", "alarm", "notification", "call"})
            o.put(s, streamJson(am, s));
        o.put("ringerMode", am.getRingerMode());
        return o;
    }
    public static JSONObject volumeSet(Context c, JSONObject json) throws Exception {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        String stream = json.optString("stream", "music");
        int id = streamId(stream);
        Object level = json.opt("level");
        if (level instanceof Number) {
            int pct = Math.max(0, Math.min(100, ((Number) level).intValue()));
            int target = Math.round(pct / 100f * am.getStreamMaxVolume(id));
            am.setStreamVolume(id, target, 0);
            // vivo/Android background setStreamVolume can silently no-op;
            // fall back to accessibility volume keys, verified by readback.
            if (am.getStreamVolume(id) != target
                    && KatAccessibilityService.instance != null) {
                for (int i = 0; i < 20 && am.getStreamVolume(id) != target; i++) {
                    KatAccessibilityService.instance.volumeKey(
                        am.getStreamVolume(id) < target);
                    try { Thread.sleep(120); } catch (Exception ignored) {}
                }
            }
        } else {
            String cmd = level != null ? level.toString().toLowerCase()
                : json.optString("action", "").toLowerCase();
            switch (cmd) {
                case "up": am.adjustStreamVolume(id, AudioManager.ADJUST_RAISE, 0); if (KatAccessibilityService.instance != null) KatAccessibilityService.instance.volumeKey(true); break;
                case "down": am.adjustStreamVolume(id, AudioManager.ADJUST_LOWER, 0); if (KatAccessibilityService.instance != null) KatAccessibilityService.instance.volumeKey(false); break;
                case "mute": am.adjustStreamVolume(id, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI); break;
                case "unmute": am.adjustStreamVolume(id, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI); break;
                default: return err("give level 0-100 or up/down/mute/unmute");
            }
        }
        return ok().put(stream, streamJson(am, stream));
    }

    // ---------- brightness / flashlight ----------
    public static JSONObject brightness(Context c, JSONObject json) throws Exception {
        if (!Settings.System.canWrite(c))
            return err("WRITE_SETTINGS not granted — allow it from the Write settings row in the app");
        int level = Math.max(1, Math.min(255, json.optInt("level", 128)));
        Settings.System.putInt(c.getContentResolver(),
            Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        Settings.System.putInt(c.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, level);
        return ok().put("level", level);
    }
    static volatile boolean torchOn = false;
    public static JSONObject flashlight(Context c, JSONObject json) throws Exception {
        boolean on = json.optBoolean("on", !torchOn);
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        String camId = null;
        for (String id : cm.getCameraIdList()) {
            Boolean flash = cm.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
            if (flash != null && flash) { camId = id; break; }
        }
        if (camId == null) return err("no camera with flash found");
        cm.setTorchMode(camId, on);
        torchOn = on;
        return ok().put("on", on);
    }

    // ---------- clipboard ----------
    public static JSONObject clipboardGet(Context c) throws Exception {
        String[] out = {""};
        onMain(() -> {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence t = cm.getPrimaryClip().getItemAt(0).coerceToText(c);
                out[0] = t != null ? t.toString() : "";
            }
        });
        return ok().put("text", out[0]);
    }
    public static JSONObject clipboardSet(Context c, String text) throws Exception {
        onMain(() -> {
            ClipboardManager cm = (ClipboardManager) c.getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("katbridge", text));
        });
        return ok().put("length", text.length());
    }

    // ---------- sms / contacts / calls ----------
    public static JSONObject smsList(Context c, int limit) throws Exception {
        if (!has(c, Manifest.permission.READ_SMS)) return needPerm("READ_SMS");
        JSONArray arr = new JSONArray();
        try (Cursor cur = c.getContentResolver().query(Telephony.Sms.CONTENT_URI,
                new String[]{"address", "body", "date", "type", "read"},
                null, null, "date DESC")) {
            while (cur != null && cur.moveToNext() && arr.length() < limit) {
                arr.put(new JSONObject()
                    .put("address", cur.getString(0))
                    .put("body", cur.getString(1))
                    .put("date", cur.getLong(2))
                    .put("type", cur.getInt(3)) // 1=inbox 2=sent
                    .put("read", cur.getInt(4) == 1));
            }
        }
        return ok().put("count", arr.length()).put("messages", arr);
    }
    public static JSONObject contacts(Context c, int limit) throws Exception {
        if (!has(c, Manifest.permission.READ_CONTACTS)) return needPerm("READ_CONTACTS");
        JSONArray arr = new JSONArray();
        try (Cursor cur = c.getContentResolver().query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                             ContactsContract.CommonDataKinds.Phone.NUMBER},
                null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
            while (cur != null && cur.moveToNext() && arr.length() < limit) {
                arr.put(new JSONObject().put("name", cur.getString(0)).put("number", cur.getString(1)));
            }
        }
        return ok().put("count", arr.length()).put("contacts", arr);
    }
    public static JSONObject calls(Context c, int limit) throws Exception {
        if (!has(c, Manifest.permission.READ_CALL_LOG)) return needPerm("READ_CALL_LOG");
        JSONArray arr = new JSONArray();
        try (Cursor cur = c.getContentResolver().query(CallLog.Calls.CONTENT_URI,
                new String[]{CallLog.Calls.NUMBER, CallLog.Calls.CACHED_NAME,
                             CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.TYPE},
                null, null, CallLog.Calls.DATE + " DESC")) {
            while (cur != null && cur.moveToNext() && arr.length() < limit) {
                arr.put(new JSONObject()
                    .put("number", cur.getString(0))
                    .put("name", cur.getString(1) != null ? cur.getString(1) : JSONObject.NULL)
                    .put("date", cur.getLong(2))
                    .put("durationSec", cur.getLong(3))
                    .put("type", cur.getInt(4))); // 1=in 2=out 3=missed
            }
        }
        return ok().put("count", arr.length()).put("calls", arr);
    }
    public static JSONObject call(Context c, String number) throws Exception {
        if (number == null || number.isEmpty()) return err("number required");
        if (!has(c, Manifest.permission.CALL_PHONE)) return needPerm("CALL_PHONE");
        Intent i = new Intent(Intent.ACTION_CALL, Uri.parse("tel:" + number));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        new Handler(Looper.getMainLooper()).post(() -> {
            try { c.startActivity(i); } catch (Exception ignored) {}
        });
        return ok().put("number", number);
    }
    public static JSONObject smsSend(Context c, String number, String text) throws Exception {
        if (number == null || number.isEmpty() || text == null || text.isEmpty())
            return err("number and text are both required");
        if (!has(c, Manifest.permission.SEND_SMS)) return needPerm("SEND_SMS");
        SmsManager sm = Build.VERSION.SDK_INT >= 31
            ? c.getSystemService(SmsManager.class) : SmsManager.getDefault();
        ArrayList<String> parts = sm.divideMessage(text);
        if (parts.size() > 1) sm.sendMultipartTextMessage(number, null, parts, null, null);
        else sm.sendTextMessage(number, null, text, null, null);
        return ok().put("number", number).put("parts", parts.size());
    }

    // ---------- location ----------
    public static JSONObject location(Context c) throws Exception {
        if (!has(c, Manifest.permission.ACCESS_FINE_LOCATION)
                && !has(c, Manifest.permission.ACCESS_COARSE_LOCATION))
            return needPerm("ACCESS_FINE_LOCATION");
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        Location best = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
            try {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (Exception ignored) {}
        }
        boolean fresh = best != null && System.currentTimeMillis() - best.getTime() < 120000;
        if (!fresh) {
            // Ask for one fresh fix, wait up to 8s.
            final Location[] got = {null};
            CountDownLatch latch = new CountDownLatch(1);
            LocationListener listener = new LocationListener() {
                public void onLocationChanged(Location l) { got[0] = l; latch.countDown(); }
                public void onProviderDisabled(String p) {}
                public void onProviderEnabled(String p) {}
                public void onStatusChanged(String p, int s, Bundle b) {}
            };
            try {
                String provider = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
                new Handler(Looper.getMainLooper()).post(() -> {
                    try { lm.requestLocationUpdates(provider, 0, 0, listener); }
                    catch (Exception e) { latch.countDown(); }
                });
                latch.await(8, TimeUnit.SECONDS);
                new Handler(Looper.getMainLooper()).post(() -> {
                    try { lm.removeUpdates(listener); } catch (Exception ignored) {}
                });
                if (got[0] != null) best = got[0];
            } catch (Exception ignored) {}
        }
        if (best == null) return err("no location fix — is GPS on? try outdoors");
        return ok().put("lat", best.getLatitude()).put("lng", best.getLongitude())
            .put("accuracyM", best.hasAccuracy() ? best.getAccuracy() : JSONObject.NULL)
            .put("provider", best.getProvider())
            .put("time", best.getTime())
            .put("ageSec", (System.currentTimeMillis() - best.getTime()) / 1000);
    }

    // ---------- wifi / bluetooth / wake ----------
    public static JSONObject wifi(Context c, JSONObject json) throws Exception {
        boolean on = json.optBoolean("on", true);
        WifiManager wm = (WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        boolean done = false;
        try { done = wm.setWifiEnabled(on); } catch (Exception ignored) {}
        if (done || wm.isWifiEnabled() == on)
            return ok().put("on", wm.isWifiEnabled());
        // Android 10+ blocks apps from toggling Wi-Fi; open the system panel.
        try {
            Intent i = new Intent(Settings.Panel.ACTION_WIFI);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            new Handler(Looper.getMainLooper()).post(() -> {
                try { c.startActivity(i); } catch (Exception ignored) {}
            });
        } catch (Exception ignored) {}
        return err("Android 10+ blocks apps from toggling Wi-Fi — opened the Wi-Fi panel on the phone, switch it " + (on ? "on" : "off") + " there");
    }
    public static JSONObject bluetooth(Context c, JSONObject json) throws Exception {
        boolean on = json.optBoolean("on", true);
        if (Build.VERSION.SDK_INT >= 31 && !has(c, Manifest.permission.BLUETOOTH_CONNECT))
            return needPerm("BLUETOOTH_CONNECT");
        BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
        if (bt == null) return err("no Bluetooth hardware found");
        try {
            boolean done = on ? bt.enable() : bt.disable();
            return ok().put("requested", on).put("accepted", done).put("on", bt.isEnabled());
        } catch (SecurityException e) {
            return err("bluetooth toggle blocked: " + e.getMessage());
        }
    }
    @SuppressWarnings("deprecation")
    public static JSONObject wake(Context c) throws Exception {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        PowerManager.WakeLock wl = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "KatBridge:wake");
        wl.acquire(3000);
        boolean dismissed = false;
        try {
            KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
            if (!km.isKeyguardSecure()) {
                km.newKeyguardLock("KatBridge").disableKeyguard();
                dismissed = true;
            }
        } catch (Exception ignored) {}
        return ok().put("screenOn", pm.isInteractive()).put("keyguardDismissed", dismissed)
            .put("note", dismissed ? "screen woken"
                : "screen woken; secure lock is set, unlock it yourself");
    }
}
