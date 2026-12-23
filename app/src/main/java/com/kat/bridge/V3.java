package com.kat.bridge;
import android.Manifest;
import android.app.AlarmManager;
import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.hardware.camera2.*;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaPlayer;
import android.media.MediaScannerConnection;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.StatFs;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.AlarmClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.Voice;
import android.util.Base64;
import android.util.Size;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// KatBridge v3.0 features. All methods return JSON; permission problems
// come back as {ok:false,error:"..."} naming the exact grant needed.
public class V3 {
    static JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }
    static JSONObject err(String m) throws Exception {
        return new JSONObject().put("ok", false).put("error", m);
    }
    static boolean has(Context c, String perm) {
        return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    // ---------- battery ----------
    public static JSONObject battery(Context c) throws Exception {
        Intent bat = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat == null) return err("no battery intent available");
        int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        int plugged = bat.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int health = bat.getIntExtra(BatteryManager.EXTRA_HEALTH, -1);
        int tempTenths = bat.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
        int voltageMv = bat.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
        String statusName;
        switch (status) {
            case BatteryManager.BATTERY_STATUS_CHARGING: statusName = "charging"; break;
            case BatteryManager.BATTERY_STATUS_FULL: statusName = "full"; break;
            case BatteryManager.BATTERY_STATUS_DISCHARGING: statusName = "discharging"; break;
            case BatteryManager.BATTERY_STATUS_NOT_CHARGING: statusName = "not_charging"; break;
            default: statusName = "unknown";
        }
        String pluggedName = plugged == BatteryManager.BATTERY_PLUGGED_AC ? "ac"
            : plugged == BatteryManager.BATTERY_PLUGGED_USB ? "usb"
            : plugged == BatteryManager.BATTERY_PLUGGED_WIRELESS ? "wireless" : "none";
        JSONObject o = ok()
            .put("percent", scale > 0 ? Math.round(level * 100f / scale) : -1)
            .put("level", level).put("scale", scale)
            .put("status", statusName)
            .put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL)
            .put("plugged", pluggedName)
            .put("temperatureC", tempTenths >= 0 ? tempTenths / 10.0 : JSONObject.NULL)
            .put("voltageMv", voltageMv)
            .put("health", health)
            .put("technology", bat.getStringExtra(BatteryManager.EXTRA_TECHNOLOGY));
        BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
        if (bm != null) {
            o.put("capacityPercent", bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY));
            if (Build.VERSION.SDK_INT >= 28) {
                long remain = bm.computeChargeTimeRemaining();
                o.put("chargeTimeRemainingMs", remain >= 0 ? remain : JSONObject.NULL);
            }
        }
        return o;
    }

    // ---------- alarm / timer ----------
    // Uses the system Clock app (AlarmClock intents, skip-UI). Needs the
    // SET_ALARM permission (normal, auto-granted). Some OEM clock apps
    // may still show UI; that is reported honestly in the note.
    public static JSONObject alarm(Context c, JSONObject json) throws Exception {
        if (!json.has("hour") || !json.has("minute"))
            return err("give hour (0-23) and minute (0-59)");
        int hour = json.optInt("hour"), minute = json.optInt("minute");
        if (hour < 0 || hour > 23 || minute < 0 || minute > 59)
            return err("hour must be 0-23, minute 0-59");
        Intent i = new Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, json.optString("label", "KatBridge"))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, json.optBoolean("skipUi", true))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (json.has("days")) { // JSONArray of Calendar day ints 1=Sun..7=Sat
            JSONArray d = json.optJSONArray("days");
            ArrayList<Integer> days = new ArrayList<>();
            if (d != null) for (int k = 0; k < d.length(); k++) days.add(d.optInt(k));
            i.putIntegerArrayListExtra(AlarmClock.EXTRA_DAYS, days);
        }
        if (i.resolveActivity(c.getPackageManager()) == null)
            return err("no clock app handles ACTION_SET_ALARM on this phone");
        new Handler(Looper.getMainLooper()).post(() -> {
            try { c.startActivity(i); } catch (Exception ignored) {}
        });
        return ok().put("hour", hour).put("minute", minute)
            .put("label", json.optString("label", "KatBridge"))
            .put("note", "sent to the system Clock app; verify it appears there");
    }
    public static JSONObject timer(Context c, JSONObject json) throws Exception {
        int seconds = json.optInt("seconds", 0);
        if (seconds <= 0) return err("give seconds > 0");
        Intent i = new Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, json.optString("label", "KatBridge"))
            .putExtra(AlarmClock.EXTRA_SKIP_UI, json.optBoolean("skipUi", true))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (i.resolveActivity(c.getPackageManager()) == null)
            return err("no clock app handles ACTION_SET_TIMER on this phone");
        new Handler(Looper.getMainLooper()).post(() -> {
            try { c.startActivity(i); } catch (Exception ignored) {}
        });
        return ok().put("seconds", seconds)
            .put("note", "sent to the system Clock app; verify the timer is running there");
    }
    // Own exact alarm: fires a loud notification + vibration (+ optional
    // TTS) at atEpochMs, independent of the Clock app. Needs the
    // "Alarms & reminders" special access on Android 12+ if the user
    // revoked it; falls back to inexact with a warning.
    public static JSONObject alarmExact(Context c, JSONObject json) throws Exception {
        long at = json.optLong("atEpochMs", 0);
        if (at <= System.currentTimeMillis()) return err("give atEpochMs in the future");
        String label = json.optString("label", "KatBridge alarm");
        Intent i = new Intent(c, AlarmReceiver.class)
            .putExtra("label", label)
            .putExtra("speak", json.optString("speak", ""));
        int req = (int) (at % 1000000);
        PendingIntent pi = PendingIntent.getBroadcast(c, req, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
        boolean exact = true;
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                exact = false;
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (SecurityException e) {
            exact = false;
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
        }
        JSONObject o = ok().put("atEpochMs", at).put("label", label).put("exact", exact);
        if (!exact) o.put("warning",
            "exact-alarm access not granted — alarm may fire a few minutes late. "
            + "Grant it via the Exact alarms row in the KatBridge app");
        return o;
    }

    // ---------- DND ----------
    public static JSONObject dndGet(Context c) throws Exception {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        int filter = nm.getCurrentInterruptionFilter();
        return ok().put("policyAccess", nm.isNotificationPolicyAccessGranted())
            .put("filter", filterName(filter))
            .put("dndOn", filter != NotificationManager.INTERRUPTION_FILTER_ALL
                && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN);
    }
    static String filterName(int f) {
        switch (f) {
            case NotificationManager.INTERRUPTION_FILTER_ALL: return "all";
            case NotificationManager.INTERRUPTION_FILTER_PRIORITY: return "priority";
            case NotificationManager.INTERRUPTION_FILTER_NONE: return "none";
            case NotificationManager.INTERRUPTION_FILTER_ALARMS: return "alarms";
            default: return "unknown";
        }
    }
    public static JSONObject dndSet(Context c, JSONObject json) throws Exception {
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (!nm.isNotificationPolicyAccessGranted())
            return err("DND policy access not granted — allow it via the Do Not Disturb row in the KatBridge app");
        String mode = json.optString("mode", json.optBoolean("on", true) ? "priority" : "all")
            .toLowerCase(Locale.US);
        int filter;
        switch (mode) {
            case "all": case "off": filter = NotificationManager.INTERRUPTION_FILTER_ALL; break;
            case "priority": case "on": filter = NotificationManager.INTERRUPTION_FILTER_PRIORITY; break;
            case "none": case "total": filter = NotificationManager.INTERRUPTION_FILTER_NONE; break;
            case "alarms": filter = NotificationManager.INTERRUPTION_FILTER_ALARMS; break;
            default: return err("mode must be all/off, priority/on, none, or alarms");
        }
        nm.setInterruptionFilter(filter);
        return dndGet(c);
    }

    // ---------- media scan ----------
    public static JSONObject mediaScan(Context c, JSONObject json) throws Exception {
        List<String> paths = new ArrayList<>();
        JSONArray arr = json.optJSONArray("paths");
        if (arr != null) for (int i = 0; i < arr.length(); i++) paths.add(arr.optString(i));
        else paths.add(json.optString("path",
            Environment.getExternalStorageDirectory().getAbsolutePath()));
        List<String> files = new ArrayList<>();
        for (String p : paths) {
            File f = new File(p);
            if (f.isDirectory()) collectFiles(f, files, 5000);
            else if (f.exists()) files.add(p);
        }
        if (files.isEmpty()) return err("no files found to scan under: " + paths);
        final int[] scanned = {0};
        CountDownLatch latch = new CountDownLatch(1);
        MediaScannerConnection.scanFile(c.getApplicationContext(),
            files.toArray(new String[0]), null,
            (path, uri) -> { synchronized (scanned) { scanned[0]++; }
                if (scanned[0] >= files.size()) latch.countDown(); });
        boolean done = latch.await(25, TimeUnit.SECONDS);
        return ok().put("requested", files.size()).put("scanned", scanned[0])
            .put("complete", done)
            .put("note", done ? "media store refreshed"
                : "scan still running in background; gallery/music will update shortly");
    }
    static void collectFiles(File dir, List<String> out, int cap) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (out.size() >= cap) return;
            if (f.isDirectory()) collectFiles(f, out, cap);
            else out.add(f.getAbsolutePath());
        }
    }

    // ---------- file upload / download (base64 JSON) ----------
    static final long MAX_TRANSFER = 50L * 1024 * 1024;
    public static JSONObject fileDownload(Context c, String path) throws Exception {
        if (path == null || path.isEmpty()) return err("give ?path=/sdcard/...");
        File f = new File(path);
        if (!f.exists() || f.isDirectory()) return err("file not found: " + path);
        if (f.length() > MAX_TRANSFER)
            return err("file too large for base64 transfer (" + f.length()
                + " bytes, cap " + MAX_TRANSFER + ")");
        byte[] data = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n < 0) break;
                off += n;
            }
        }
        return ok().put("path", path).put("name", f.getName()).put("size", f.length())
            .put("base64", Base64.encodeToString(data, Base64.NO_WRAP));
    }
    public static JSONObject fileUpload(Context c, JSONObject json) throws Exception {
        String path = json.optString("path");
        String b64 = json.optString("base64");
        if (path.isEmpty() || b64.isEmpty()) return err("give path and base64");
        byte[] data = Base64.decode(b64, Base64.DEFAULT);
        if (data.length > MAX_TRANSFER) return err("payload too large, cap " + MAX_TRANSFER);
        File f = new File(path);
        File parent = f.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs())
            return err("could not create folder: " + parent);
        boolean append = json.optBoolean("append", false);
        try (FileOutputStream out = new FileOutputStream(f, append)) {
            out.write(data);
        }
        boolean scan = json.optBoolean("scan", true);
        if (scan) MediaScannerConnection.scanFile(c.getApplicationContext(),
            new String[]{path}, null, null);
        return ok().put("path", path).put("size", data.length)
            .put("fileSize", f.length()).put("append", append)
            .put("scanned", scan);
    }

    // ---------- storage analyzer ----------
    public static JSONObject storage(Context c, String path, int limit) throws Exception {
        File root = new File(path == null || path.isEmpty()
            ? Environment.getExternalStorageDirectory().getAbsolutePath() : path);
        if (!root.exists()) return err("path not found: " + root);
        StatFs fs = new StatFs(root.getPath());
        JSONObject o = ok().put("path", root.getAbsolutePath())
            .put("totalBytes", fs.getTotalBytes())
            .put("freeBytes", fs.getAvailableBytes())
            .put("usedBytes", fs.getTotalBytes() - fs.getAvailableBytes());
        File[] kids = root.listFiles();
        List<JSONObject> entries = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 25000;
        if (kids != null) {
            for (File f : kids) {
                long size = f.isDirectory() ? dirSize(f, deadline) : f.length();
                entries.add(new JSONObject().put("name", f.getName())
                    .put("path", f.getAbsolutePath()).put("isDir", f.isDirectory())
                    .put("sizeBytes", size));
                if (System.currentTimeMillis() > deadline) break;
            }
        }
        Collections.sort(entries, (a, b) ->
            Long.compare(b.optLong("sizeBytes"), a.optLong("sizeBytes")));
        JSONArray arr = new JSONArray();
        for (int i = 0; i < Math.min(limit, entries.size()); i++) arr.put(entries.get(i));
        o.put("entries", arr)
         .put("note", "sizes are recursive; very large trees may be cut off at 25s");
        return o;
    }
    static long dirSize(File dir, long deadline) {
        long total = 0;
        File[] kids = dir.listFiles();
        if (kids == null) return 0;
        for (File f : kids) {
            if (System.currentTimeMillis() > deadline) break;
            total += f.isDirectory() ? dirSize(f, deadline) : f.length();
        }
        return total;
    }

    // ---------- app usage stats ----------
    public static boolean usageAccessGranted(Context c) {
        try {
            AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
            int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(), c.getPackageName());
            return mode == AppOpsManager.MODE_ALLOWED;
        } catch (Exception e) { return false; }
    }
    public static JSONObject usage(Context c, int hours) throws Exception {
        if (!usageAccessGranted(c))
            return err("usage access not granted — allow it via the Usage access row in the KatBridge app");
        if (hours <= 0) hours = 24;
        long end = System.currentTimeMillis();
        long start = end - hours * 3600_000L;
        UsageStatsManager usm = (UsageStatsManager) c.getSystemService(Context.USAGE_STATS_SERVICE);
        List<UsageStats> stats = usm.queryUsageStats(
            UsageStatsManager.INTERVAL_DAILY, start, end);
        Map<String, Long> fg = new HashMap<>();
        Map<String, Long> last = new HashMap<>();
        if (stats != null) for (UsageStats s : stats) {
            if (s.getTotalTimeInForeground() <= 0) continue;
            fg.merge(s.getPackageName(), s.getTotalTimeInForeground(), Long::sum);
            last.merge(s.getPackageName(), s.getLastTimeUsed(), Math::max);
        }
        PackageManager pm = c.getPackageManager();
        List<JSONObject> rows = new ArrayList<>();
        for (Map.Entry<String, Long> e : fg.entrySet()) {
            String label = e.getKey();
            try {
                ApplicationInfo ai = pm.getApplicationInfo(e.getKey(), 0);
                label = String.valueOf(pm.getApplicationLabel(ai));
            } catch (Exception ignored) {}
            rows.add(new JSONObject().put("package", e.getKey()).put("name", label)
                .put("foregroundMs", e.getValue())
                .put("foregroundMinutes", Math.round(e.getValue() / 60000.0))
                .put("lastUsed", last.getOrDefault(e.getKey(), 0L)));
        }
        Collections.sort(rows, (a, b) ->
            Long.compare(b.optLong("foregroundMs"), a.optLong("foregroundMs")));
        JSONArray arr = new JSONArray();
        for (int i = 0; i < Math.min(50, rows.size()); i++) arr.put(rows.get(i));
        return ok().put("hours", hours).put("apps", arr);
    }

    // ---------- find-my-phone ring ----------
    static MediaPlayer ringPlayer;
    static int[] savedVolumes;
    static int savedRingerMode = -1;
    static Handler ringHandler;
    public static synchronized JSONObject ring(Context c, JSONObject json) throws Exception {
        ringStopInternal(c, false);
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        int seconds = Math.max(5, Math.min(300, json.optInt("seconds", 60)));
        savedVolumes = new int[]{
            am.getStreamVolume(AudioManager.STREAM_ALARM),
            am.getStreamVolume(AudioManager.STREAM_RING),
            am.getStreamVolume(AudioManager.STREAM_MUSIC)};
        savedRingerMode = am.getRingerMode();
        String ringerNote = "ringer set to normal";
        try { am.setRingerMode(AudioManager.RINGER_MODE_NORMAL); }
        catch (Exception e) { ringerNote = "could not change ringer mode (DND?): " + e.getMessage(); }
        // Alarm stream plays even in silent/vibrate on most devices.
        am.setStreamVolume(AudioManager.STREAM_ALARM,
            am.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0);
        am.setStreamVolume(AudioManager.STREAM_RING,
            am.getStreamMaxVolume(AudioManager.STREAM_RING), 0);
        Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE);
        if (uri == null) return err("no default alarm/ringtone sound found");
        ringPlayer = new MediaPlayer();
        ringPlayer.setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
        ringPlayer.setDataSource(c, uri);
        ringPlayer.setLooping(true);
        ringPlayer.prepare();
        ringPlayer.start();
        Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        if (v != null) v.vibrate(VibrationEffect.createWaveform(
            new long[]{0, 600, 400}, 0));
        if (ringHandler == null) ringHandler = new Handler(Looper.getMainLooper());
        ringHandler.postDelayed(() -> { synchronized (V3.class) { ringStopInternal(c, true); } },
            seconds * 1000L);
        return ok().put("ringing", true).put("seconds", seconds).put("note", ringerNote
            + "; volumes restored on stop. POST /ring/stop to silence early");
    }
    public static synchronized boolean ringActive() { return ringPlayer != null; }
    public static synchronized JSONObject ringStop(Context c) throws Exception {
        boolean was = ringPlayer != null;
        ringStopInternal(c, true);
        return ok().put("wasRinging", was);
    }
    static synchronized void ringStopInternal(Context c, boolean restore) {
        if (ringHandler != null) ringHandler.removeCallbacksAndMessages(null);
        if (ringPlayer != null) {
            try { ringPlayer.stop(); } catch (Exception ignored) {}
            try { ringPlayer.release(); } catch (Exception ignored) {}
            ringPlayer = null;
        }
        try {
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.cancel();
        } catch (Exception ignored) {}
        if (restore && savedVolumes != null) {
            try {
                AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
                am.setStreamVolume(AudioManager.STREAM_ALARM, savedVolumes[0], 0);
                am.setStreamVolume(AudioManager.STREAM_RING, savedVolumes[1], 0);
                am.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolumes[2], 0);
                if (savedRingerMode >= 0) am.setRingerMode(savedRingerMode);
            } catch (Exception ignored) {}
            savedVolumes = null;
            savedRingerMode = -1;
        }
    }

    // ---------- TTS ----------
    static TextToSpeech tts;
    static volatile boolean ttsReady = false;
    static volatile String ttsError = null;
    static String ensureTts(Context c) throws Exception {
        if (tts == null) {
            ttsReady = false; ttsError = null;
            CountDownLatch latch = new CountDownLatch(1);
            new Handler(Looper.getMainLooper()).post(() -> {
                tts = new TextToSpeech(c.getApplicationContext(), status -> {
                    ttsReady = status == TextToSpeech.SUCCESS;
                    if (!ttsReady) ttsError = "TTS engine init failed, status=" + status;
                    latch.countDown();
                });
            });
            latch.await(8, TimeUnit.SECONDS);
        }
        if (!ttsReady)
            return ttsError != null ? ttsError
                : "TTS not ready yet — retry in a few seconds";
        return null;
    }
    public static JSONObject voices(Context c) throws Exception {
        String e = ensureTts(c);
        if (e != null) return err(e);
        JSONArray arr = new JSONArray();
        java.util.Set<Voice> vs = tts.getVoices();
        if (vs != null) {
            List<Voice> list = new ArrayList<>(vs);
            Collections.sort(list, Comparator.comparing(Voice::getName));
            for (Voice v : list) {
                arr.put(new JSONObject().put("name", v.getName())
                    .put("locale", v.getLocale() != null
                        ? v.getLocale().toLanguageTag() : "")
                    .put("quality", v.getQuality())
                    .put("latency", v.getLatency())
                    .put("networkRequired", v.isNetworkConnectionRequired()));
            }
        }
        JSONObject o = ok().put("voices", arr).put("count", arr.length());
        try {
            Voice cur = tts.getVoice();
            if (cur != null) o.put("currentVoice", cur.getName());
            o.put("defaultEngine", tts.getDefaultEngine());
        } catch (Exception ignored) {}
        return o;
    }
    public static JSONObject speak(Context c, JSONObject json) throws Exception {
        String text = json.optString("text");
        if (text.isEmpty()) return err("give text");
        String e = ensureTts(c);
        if (e != null) return err(e);
        String voiceName = json.optString("voice");
        String voiceNote = null;
        if (!voiceName.isEmpty()) {
            Voice found = null;
            java.util.Set<Voice> vs = tts.getVoices();
            if (vs != null) for (Voice v : vs)
                if (voiceName.equals(v.getName())) { found = v; break; }
            if (found == null)
                return err("voice not found: " + voiceName
                    + " — GET /voices lists available voices");
            int vr = tts.setVoice(found);
            if (vr != TextToSpeech.SUCCESS)
                return err("setVoice failed for " + voiceName + ", code " + vr);
            voiceNote = voiceName;
        }
        String lang = json.optString("lang", "en-IN");
        Locale locale = Locale.forLanguageTag(lang);
        int langResult = tts.setLanguage(locale);
        if (langResult == TextToSpeech.LANG_MISSING_DATA
                || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            tts.setLanguage(Locale.ENGLISH);
        }
        tts.setSpeechRate((float) json.optDouble("rate", 1.0));
        tts.setPitch((float) json.optDouble("pitch", 1.0));
        Bundle params = new Bundle();
        params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC);
        int r = tts.speak(text, json.optBoolean("flush", true)
            ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD,
            params, "kat-" + System.currentTimeMillis());
        if (r != TextToSpeech.SUCCESS) return err("TTS speak() returned error " + r);
        JSONObject so = ok().put("spoken", text)
            .put("engine", "google-tts-fallback")
            .put("note", "Google TTS fallback only — Catherine's real voice "
                + "is dynamic: tap/Speak enqueues an event, she generates a fresh line and plays it via /play");
        if (voiceNote != null) so.put("voice", voiceNote);
        return so.put("language", langResult == TextToSpeech.LANG_MISSING_DATA
                || langResult == TextToSpeech.LANG_NOT_SUPPORTED
                ? "en (fallback, " + lang + " voice data missing)" : lang);
    }

    // ---------- remote camera ----------
    // Explicit-call only. Saves a JPEG under Pictures/KatBridge and
    // returns its path; fetch the bytes via GET /file/download?path=...
    // Needs CAMERA permission. On Android 14+ the service promotes its
    // FGS type to include camera for the capture (see BridgeService).
    public static JSONObject camera(Context c, JSONObject json, Runnable promote,
                                    Runnable demote) throws Exception {
        if (!has(c, Manifest.permission.CAMERA))
            return err("missing permission: CAMERA — grant it via the Camera row in the KatBridge app");
        boolean front = "front".equalsIgnoreCase(json.optString("facing", "back"));
        CameraManager cm = (CameraManager) c.getSystemService(Context.CAMERA_SERVICE);
        String camId = null;
        Size best = null;
        for (String id : cm.getCameraIdList()) {
            CameraCharacteristics ch = cm.getCameraCharacteristics(id);
            Integer facing = ch.get(CameraCharacteristics.LENS_FACING);
            int want = front ? CameraCharacteristics.LENS_FACING_FRONT
                             : CameraCharacteristics.LENS_FACING_BACK;
            if (facing == null || facing != want) continue;
            camId = id;
            android.hardware.camera2.params.StreamConfigurationMap map =
                ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] sizes = map.getOutputSizes(ImageFormat.JPEG);
                if (sizes != null && sizes.length > 0) {
                    Arrays.sort(sizes, Comparator.comparingLong(
                        s -> (long) s.getWidth() * s.getHeight()));
                    // Largest size up to ~8MP keeps files transfer-friendly.
                    best = sizes[sizes.length - 1];
                    for (Size s : sizes)
                        if ((long) s.getWidth() * s.getHeight() <= 8_000_000L) best = s;
                }
            }
            break;
        }
        if (camId == null) return err("no " + (front ? "front" : "back") + " camera found");
        if (best == null) best = new Size(1920, 1080);
        File dir = new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_PICTURES), "KatBridge");
        if (!dir.exists() && !dir.mkdirs()) dir = c.getExternalFilesDir(null);
        File outFile = new File(dir, "kat-" + System.currentTimeMillis() + ".jpg");
        HandlerThread thread = new HandlerThread("kat-camera");
        thread.start();
        Handler handler = new Handler(thread.getLooper());
        ImageReader reader = ImageReader.newInstance(
            best.getWidth(), best.getHeight(), ImageFormat.JPEG, 1);
        CountDownLatch latch = new CountDownLatch(1);
        final String[] error = {null};
        final long[] savedBytes = {0};
        reader.setOnImageAvailableListener(r -> {
            try (Image img = r.acquireLatestImage()) {
                if (img != null) {
                    ByteBuffer buf = img.getPlanes()[0].getBuffer();
                    byte[] bytes = new byte[buf.remaining()];
                    buf.get(bytes);
                    try (FileOutputStream fos = new FileOutputStream(outFile)) {
                        fos.write(bytes);
                    }
                    savedBytes[0] = bytes.length;
                }
            } catch (Exception e) { error[0] = String.valueOf(e.getMessage()); }
            latch.countDown();
        }, handler);
        final CameraDevice[] device = {null};
        try {
            if (promote != null) promote.run();
            CountDownLatch openLatch = new CountDownLatch(1);
            cm.openCamera(camId, new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice d) { device[0] = d; openLatch.countDown(); }
                public void onDisconnected(CameraDevice d) {
                    error[0] = "camera disconnected"; d.close(); openLatch.countDown();
                }
                public void onError(CameraDevice d, int e) {
                    error[0] = "camera error " + e
                        + " (background camera access may be blocked — "
                        + "open the KatBridge app once, then retry)";
                    d.close(); openLatch.countDown();
                }
            }, handler);
            if (!openLatch.await(8, TimeUnit.SECONDS) || device[0] == null) {
                return err(error[0] != null ? error[0] : "camera open timed out");
            }
            CountDownLatch sessionLatch = new CountDownLatch(1);
            final CameraCaptureSession[] session = {null};
            device[0].createCaptureSession(
                Collections.singletonList(reader.getSurface()),
                new CameraCaptureSession.StateCallback() {
                    public void onConfigured(CameraCaptureSession s) {
                        session[0] = s; sessionLatch.countDown();
                    }
                    public void onConfigureFailed(CameraCaptureSession s) {
                        error[0] = "capture session configure failed";
                        sessionLatch.countDown();
                    }
                }, handler);
            if (!sessionLatch.await(8, TimeUnit.SECONDS) || session[0] == null)
                return err(error[0] != null ? error[0] : "capture session timed out");
            CaptureRequest.Builder req =
                device[0].createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            req.addTarget(reader.getSurface());
            req.set(CaptureRequest.CONTROL_AF_MODE,
                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
            req.set(CaptureRequest.JPEG_QUALITY, (byte) 90);
            session[0].capture(req.build(), null, handler);
            if (!latch.await(12, TimeUnit.SECONDS))
                return err("photo capture timed out");
            if (error[0] != null) return err(error[0]);
            MediaScannerConnection.scanFile(c.getApplicationContext(),
                new String[]{outFile.getAbsolutePath()}, null, null);
            return ok().put("path", outFile.getAbsolutePath())
                .put("size", savedBytes[0])
                .put("width", best.getWidth()).put("height", best.getHeight())
                .put("facing", front ? "front" : "back")
                .put("note", "fetch bytes via GET /file/download?path=" + outFile.getAbsolutePath());
        } catch (SecurityException e) {
            return err("camera access denied: " + e.getMessage()
                + " — check CAMERA permission and that no other app is using the camera");
        } finally {
            try { if (device[0] != null) device[0].close(); } catch (Exception ignored) {}
            try { reader.close(); } catch (Exception ignored) {}
            try { thread.quitSafely(); } catch (Exception ignored) {}
            if (demote != null) demote.run();
        }
    }

    // ---------- geofence (best-effort, no Play services) ----------
    // Home point + radius in SharedPreferences. BridgeService polls
    // last-known location every 60s while configured and records
    // enter/exit transitions; GET /geofence reports state + last event.
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("katbridge_v3", Context.MODE_PRIVATE);
    }
    public static JSONObject geofenceSet(Context c, JSONObject json) throws Exception {
        double lat, lng;
        if (json.optBoolean("useCurrent", false)) {
            JSONObject loc = Controls.location(c);
            if (!loc.optBoolean("ok")) return loc;
            lat = loc.optDouble("lat"); lng = loc.optDouble("lng");
        } else {
            if (!json.has("lat") || !json.has("lng"))
                return err("give lat+lng, or useCurrent:true while at home");
            lat = json.optDouble("lat"); lng = json.optDouble("lng");
        }
        float radius = (float) json.optDouble("radiusM", 150);
        prefs(c).edit()
            .putBoolean("geo_configured", true)
            .putFloat("geo_lat", (float) lat)
            .putFloat("geo_lng", (float) lng)
            .putFloat("geo_radius", radius)
            .putBoolean("geo_inside_known", false)
            .apply();
        return geofenceGet(c).put("note",
            "polling every 60s while the service runs; needs Location permission "
            + "(background location 'Allow all the time' for reliable checks while locked)");
    }
    public static JSONObject geofenceClear(Context c) throws Exception {
        prefs(c).edit().putBoolean("geo_configured", false).apply();
        return ok().put("configured", false);
    }
    public static JSONObject geofenceGet(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        JSONObject o = ok().put("configured", p.getBoolean("geo_configured", false));
        if (p.getBoolean("geo_configured", false)) {
            o.put("lat", p.getFloat("geo_lat", 0))
             .put("lng", p.getFloat("geo_lng", 0))
             .put("radiusM", p.getFloat("geo_radius", 150))
             .put("insideKnown", p.getBoolean("geo_inside_known", false))
             .put("inside", p.getBoolean("geo_inside", false))
             .put("lastEvent", p.getString("geo_last_event", ""))
             .put("lastEventTime", p.getLong("geo_last_event_time", 0))
             .put("lastCheckTime", p.getLong("geo_last_check", 0))
             .put("lastDistanceM", p.getFloat("geo_last_distance", -1));
        }
        return o;
    }
    // Called by BridgeService's poll thread. Returns "entered"/"exited"
    // on a transition, else null. Caller audits + notifies.
    public static String geofencePoll(Context c) {
        try {
            SharedPreferences p = prefs(c);
            if (!p.getBoolean("geo_configured", false)) return null;
            if (!has(c, Manifest.permission.ACCESS_FINE_LOCATION)
                    && !has(c, Manifest.permission.ACCESS_COARSE_LOCATION)) return null;
            LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
            Location best = null;
            for (String provider : new String[]{LocationManager.GPS_PROVIDER,
                    LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
                try {
                    Location l = lm.getLastKnownLocation(provider);
                    if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                } catch (Exception ignored) {}
            }
            if (best == null) return null;
            // Ignore stale fixes older than 10 minutes.
            if (System.currentTimeMillis() - best.getTime() > 10 * 60_000L) return null;
            float[] dist = new float[1];
            Location.distanceBetween(best.getLatitude(), best.getLongitude(),
                p.getFloat("geo_lat", 0), p.getFloat("geo_lng", 0), dist);
            boolean inside = dist[0] <= p.getFloat("geo_radius", 150);
            boolean known = p.getBoolean("geo_inside_known", false);
            boolean wasInside = p.getBoolean("geo_inside", false);
            SharedPreferences.Editor e = p.edit()
                .putLong("geo_last_check", System.currentTimeMillis())
                .putFloat("geo_last_distance", dist[0])
                .putBoolean("geo_inside", inside)
                .putBoolean("geo_inside_known", true);
            String event = null;
            if (known && inside && !wasInside) event = "entered";
            else if (known && !inside && wasInside) event = "exited";
            if (event != null)
                e.putString("geo_last_event", event)
                 .putLong("geo_last_event_time", System.currentTimeMillis());
            e.apply();
            return event;
        } catch (Exception e) {
            return null;
        }
    }
}
