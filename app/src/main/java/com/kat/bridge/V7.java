package com.kat.bridge;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.BatteryManager;
import android.os.Environment;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// KatBridge v4.15 feature pack (NO music player — that is a separate
// app by the user's decision): clipboard history, battery history,
// app-usage chart data, phone file browser. All data stays on-phone
// in SharedPreferences "kat_v7".
public class V7 {
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("kat_v7", Context.MODE_PRIVATE);
    }
    static JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }

    // ---------- clipboard history ----------
    // Android 10+ only lets the foreground app read the clipboard, so
    // history is captured whenever KatBridge is open / refreshed and
    // whenever Catherine copies through the bridge. Honest limit.
    public static synchronized void captureClipboard(Context c) {
        try {
            ClipboardManager cm = (ClipboardManager)
                c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return;
            CharSequence cs = clip.getItemAt(0).coerceToText(c);
            if (cs == null) return;
            String text = cs.toString().trim();
            if (text.isEmpty() || text.length() > 4000) return;
            JSONArray arr = new JSONArray(prefs(c).getString("clip_history", "[]"));
            if (arr.length() > 0
                    && text.equals(arr.optJSONObject(0) == null ? ""
                        : arr.optJSONObject(0).optString("text"))) return;
            JSONArray out = new JSONArray();
            out.put(new JSONObject().put("text", text)
                .put("ts", System.currentTimeMillis()));
            for (int i = 0; i < arr.length() && out.length() < 50; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && !text.equals(o.optString("text"))) out.put(o);
            }
            prefs(c).edit().putString("clip_history", out.toString()).apply();
        } catch (Exception ignored) {}
    }
    public static JSONObject clipboardHistory(Context c) throws Exception {
        captureClipboard(c);
        JSONArray arr = new JSONArray(prefs(c).getString("clip_history", "[]"));
        return ok().put("count", arr.length()).put("items", arr)
            .put("note", "Captured while KatBridge is open (Android clipboard rule)");
    }
    public static JSONObject clipboardClear(Context c) throws Exception {
        prefs(c).edit().remove("clip_history").apply();
        return ok();
    }
    public static JSONObject clipboardSet(Context c, String text) throws Exception {
        ClipboardManager cm = (ClipboardManager)
            c.getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText("katbridge", text));
        captureClipboard(c);
        return ok();
    }

    // ---------- battery history ----------
    // Sampled whenever the app refreshes / health is polled; throttled
    // to one sample per 5 minutes or a >=2% change. Cap 500 samples.
    public static synchronized void recordBattery(Context c) {
        try {
            Intent bat = c.registerReceiver(null,
                new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat == null) return;
            int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            int pct = scale > 0 ? level * 100 / scale : -1;
            if (pct < 0) return;
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
            JSONArray arr = new JSONArray(prefs(c).getString("battery_history", "[]"));
            long now = System.currentTimeMillis();
            if (arr.length() > 0) {
                JSONObject last = arr.optJSONObject(arr.length() - 1);
                if (last != null && now - last.optLong("ts") < 5 * 60000L
                        && Math.abs(pct - last.optInt("pct")) < 2
                        && charging == last.optBoolean("charging")) return;
            }
            arr.put(new JSONObject().put("ts", now).put("pct", pct)
                .put("charging", charging));
            while (arr.length() > 500) arr.remove(0);
            prefs(c).edit().putString("battery_history", arr.toString()).apply();
        } catch (Exception ignored) {}
    }
    public static JSONObject batteryHistory(Context c) throws Exception {
        recordBattery(c);
        JSONArray arr = new JSONArray(prefs(c).getString("battery_history", "[]"));
        int min = 100, max = 0;
        long dayAgo = System.currentTimeMillis() - 24 * 3600000L;
        JSONArray day = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            min = Math.min(min, o.optInt("pct"));
            max = Math.max(max, o.optInt("pct"));
            if (o.optLong("ts") >= dayAgo) day.put(o);
        }
        return ok().put("count", arr.length()).put("last24h", day)
            .put("minPct", arr.length() == 0 ? -1 : min)
            .put("maxPct", arr.length() == 0 ? -1 : max)
            .put("samples", arr);
    }

    // ---------- app usage chart (today, top apps) ----------
    public static JSONObject usageChart(Context c) throws Exception {
        JSONObject out = ok();
        out.put("usageAccess", V3.usageAccessGranted(c));
        JSONArray arr = new JSONArray();
        try {
            UsageStatsManager usm = (UsageStatsManager)
                c.getSystemService(Context.USAGE_STATS_SERVICE);
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
            List<UsageStats> stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                cal.getTimeInMillis(), System.currentTimeMillis());
            Map<String, Long> byPkg = new HashMap<>();
            if (stats != null) for (UsageStats s : stats) {
                long t = s.getTotalTimeInForeground();
                if (t > 0) byPkg.merge(s.getPackageName(), t, Long::sum);
            }
            List<Map.Entry<String, Long>> list = new ArrayList<>(byPkg.entrySet());
            list.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
            long total = 0;
            for (Map.Entry<String, Long> e : list) total += e.getValue();
            for (int i = 0; i < Math.min(12, list.size()); i++) {
                Map.Entry<String, Long> e = list.get(i);
                arr.put(new JSONObject()
                    .put("package", e.getKey())
                    .put("name", V6.appLabel(c, e.getKey()))
                    .put("minutes", e.getValue() / 60000)
                    .put("pct", total > 0 ? Math.round(1000.0 * e.getValue() / total) / 10.0 : 0));
            }
            out.put("totalMinutes", total / 60000);
        } catch (Exception e) {
            out.put("error", String.valueOf(e.getMessage()));
        }
        out.put("apps", arr);
        return out;
    }

    // ---------- phone file browser ----------
    public static JSONObject fileBrowser(Context c, String path) throws Exception {
        File root = Environment.getExternalStorageDirectory();
        File dir = (path == null || path.isEmpty()) ? root : new File(path);
        // Stay inside shared storage.
        String canon = dir.getCanonicalPath();
        if (!canon.startsWith(root.getCanonicalPath())) dir = root;
        JSONObject out = ok();
        out.put("path", dir.getAbsolutePath());
        out.put("parent", dir.getParent() == null
            || dir.getAbsolutePath().equals(root.getAbsolutePath())
            ? JSONObject.NULL : dir.getParent());
        JSONArray arr = new JSONArray();
        File[] files = dir.listFiles();
        List<File> list = new ArrayList<>();
        if (files != null) Collections.addAll(list, files);
        list.sort((a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });
        SimpleDateFormat df = new SimpleDateFormat("dd MMM, h:mm a", Locale.US);
        for (int i = 0; i < Math.min(300, list.size()); i++) {
            File f = list.get(i);
            arr.put(new JSONObject().put("name", f.getName())
                .put("path", f.getAbsolutePath())
                .put("dir", f.isDirectory())
                .put("size", f.isDirectory() ? 0 : f.length())
                .put("modified", df.format(new java.util.Date(f.lastModified()))));
        }
        out.put("count", list.size()).put("items", arr);
        return out;
    }

    // ---------- salah countdown ----------
    public static JSONObject salahCountdown(Context c) throws Exception {
        JSONObject today = V6.salahTimes(c, new java.util.Date());
        // v4.19: sunrise is a marker, not a prayer — never "next prayer".
        String[][] names = {{"fajr", "Fajr"},
            {"dhuhr", "Dhuhr"}, {"asr", "Asr"}, {"maghrib", "Maghrib"},
            {"isha", "Isha"}};
        long now = System.currentTimeMillis();
        for (String[] n : names) {
            long ms = today.optLong(n[0] + "Ms", 0);
            if (ms > now) return ok().put("next", n[1])
                .put("at", today.optString(n[0]))
                .put("inMinutes", (ms - now) / 60000)
                .put("sunrise", today.optString("sunrise"))
                .put("times", today);
        }
        JSONObject tomorrow = V6.salahTimes(c,
            new java.util.Date(now + 24 * 3600000L));
        long ms = tomorrow.optLong("fajrMs", 0);
        return ok().put("next", "Fajr (tomorrow)")
            .put("at", tomorrow.optString("fajr"))
            .put("inMinutes", Math.max(0, (ms - now) / 60000))
            .put("sunrise", today.optString("sunrise"))
                .put("times", today);
    }
}
