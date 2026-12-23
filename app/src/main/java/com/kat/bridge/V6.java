package com.kat.bridge;
import android.app.*;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.*;
import android.os.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

// v4.12 Life pack: usage limits, water, Salah (Nanded), medicine,
// charging reaction, weather (Open-Meteo), quick notes, expenses,
// habits, DND schedule. All state on-phone in SharedPreferences
// (kat_v6) / filesDir. Reminders via AlarmManager -> ReminderReceiver.
public class V6 {
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("kat_v6", Context.MODE_PRIVATE);
    }
    static JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }
    static JSONObject err(String m) throws Exception {
        return new JSONObject().put("ok", false).put("error", m);
    }
    static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }
    static String fmtTime(long ms) {
        return new SimpleDateFormat("h:mm a", Locale.US).format(new Date(ms));
    }

    // ---------- notifications / toast ----------
    public static void notify(Context c, String title, String text, boolean high) {
        try {
            NotificationManager nm = (NotificationManager)
                c.getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(
                "katbridge_life", "KatBridge reminders",
                high ? NotificationManager.IMPORTANCE_HIGH
                     : NotificationManager.IMPORTANCE_DEFAULT));
            Intent open = new Intent(c, MainActivity.class)
                .putExtra("tab", 2)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, 61, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, "katbridge_life")
                .setContentTitle(title).setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pi).setAutoCancel(true).build();
            nm.notify((int) (System.currentTimeMillis() % 100000), n);
        } catch (Exception ignored) {}
        try { KatToast.showOverlay(c, title + " — " + text); }
        catch (Exception ignored) {}
    }

    // ---------- alarm scheduling ----------
    static PendingIntent reminderPi(Context c, String type, String extra, int code) {
        Intent i = new Intent(c, ReminderReceiver.class)
            .setAction("com.kat.bridge.REMINDER")
            .putExtra("type", type).putExtra("extra", extra == null ? "" : extra);
        return PendingIntent.getBroadcast(c, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static void scheduleAt(Context c, long atMs, String type, String extra, int code) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = reminderPi(c, type, extra, code);
            if (Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms())
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
            else
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi);
        } catch (Exception ignored) {}
    }
    static void cancelAlarm(Context c, String type, String extra, int code) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) am.cancel(reminderPi(c, type, extra, code));
        } catch (Exception ignored) {}
    }
    // Next occurrence of "HH:mm" (today if still ahead, else tomorrow).
    static long nextTime(String hhmm) {
        try {
            String[] p = hhmm.trim().split(":");
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, Integer.parseInt(p[0]));
            cal.set(Calendar.MINUTE, Integer.parseInt(p[1]));
            cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
            if (cal.getTimeInMillis() <= System.currentTimeMillis())
                cal.add(Calendar.DAY_OF_YEAR, 1);
            return cal.getTimeInMillis();
        } catch (Exception e) { return -1; }
    }

    // Reschedule everything from prefs. Called on service start, boot,
    // after any settings change, and after each reminder fires.
    public static void scheduleAll(Context c) {
        SharedPreferences p = prefs(c);
        // Water: next in interval hours (skip night handled at fire time).
        if (p.getBoolean("water_on", false)) {
            float hrs = p.getFloat("water_hours", 2f);
            long next = p.getLong("water_next", 0);
            if (next <= System.currentTimeMillis())
                next = System.currentTimeMillis() + (long) (hrs * 3600000L);
            p.edit().putLong("water_next", next).apply();
            scheduleAt(c, next, "water", "", 6101);
        } else cancelAlarm(c, "water", "", 6101);
        // Salah: next prayer.
        if (p.getBoolean("salah_on", false)) {
            JSONObject s = salahTimes(c, new Date());
            long now = System.currentTimeMillis();
            String[] names = {"Fajr", "Dhuhr", "Asr", "Maghrib", "Isha"};
            boolean done = false;
            for (String n : names) {
                long t = s.optLong(n.toLowerCase() + "Ms", 0);
                if (t > now) { scheduleAt(c, t, "salah", n, 6102); done = true; break; }
            }
            if (!done) {
                Calendar tom = Calendar.getInstance();
                tom.add(Calendar.DAY_OF_YEAR, 1);
                JSONObject s2 = salahTimes(c, tom.getTime());
                scheduleAt(c, s2.optLong("fajrMs"), "salah", "Fajr", 6102);
            }
        } else cancelAlarm(c, "salah", "", 6102);
        // Medicine: each configured time gets its own alarm slot.
        String[] meds = p.getString("med_times", "08:00,14:00,21:00").split(",");
        for (int i = 0; i < 8; i++) {
            if (p.getBoolean("med_on", false) && i < meds.length
                    && !meds[i].trim().isEmpty()) {
                long t = nextTime(meds[i]);
                if (t > 0) scheduleAt(c, t, "medicine", meds[i].trim(), 6110 + i);
            } else cancelAlarm(c, "medicine", i < meds.length ? meds[i].trim() : "", 6110 + i);
        }
        // DND schedule.
        if (p.getBoolean("dnd_sched_on", false)) {
            scheduleAt(c, nextTime(p.getString("dnd_on_time", "23:00")),
                "dnd_on", "", 6120);
            scheduleAt(c, nextTime(p.getString("dnd_off_time", "07:00")),
                "dnd_off", "", 6121);
        } else {
            cancelAlarm(c, "dnd_on", "", 6120);
            cancelAlarm(c, "dnd_off", "", 6121);
        }
        // Usage-limit check every 15 min while enabled.
        if (p.getBoolean("usage_limits_on", false))
            scheduleAt(c, System.currentTimeMillis() + 15 * 60000L,
                "usage_check", "", 6130);
        else cancelAlarm(c, "usage_check", "", 6130);
    }

    // Fired by ReminderReceiver.
    public static void onReminder(Context c, String type, String extra) {
        SharedPreferences p = prefs(c);
        try {
            switch (type) {
                case "water": {
                    int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
                    if (hour >= 8 && hour < 23)
                        notify(c, "Drink water 💧",
                            "Catherine says — one glass of water, right now.", false);
                    float hrs = p.getFloat("water_hours", 2f);
                    p.edit().putLong("water_next",
                        System.currentTimeMillis() + (long) (hrs * 3600000L)).apply();
                    break;
                }
                case "salah":
                    notify(c, extra + " time 🕌",
                        "In Nanded, it is " + extra + " time, Marc. "
                        + "Please pray; I am right here.", true);
                    try {
                        MessageQueue.enqueue(c,
                            "[auto] " + extra + " reminder fired at "
                            + fmtTime(System.currentTimeMillis()), null, "salah");
                    } catch (Exception ignored) {}
                    break;
                case "medicine":
                    // v5.6: Taken/Missed actions for adherence report.
                    V9.medicineNotify(c,
                        p.getString("med_label", "Father's medicine"),
                        extra);
                    break;
                case "med_taken":
                    V9.recordMedicine(c, extra, "taken");
                    break;
                case "med_missed":
                    V9.recordMedicine(c, extra, "missed");
                    break;
                case "dnd_on":
                    try {
                        JSONObject r = V3.dndSet(c, new JSONObject().put("on", true));
                        if (!r.optBoolean("ok"))
                            notify(c, "DND schedule",
                                "Could not turn DND on: " + r.optString("error"), false);
                    } catch (Exception ignored) {}
                    break;
                case "dnd_off":
                    try { V3.dndSet(c, new JSONObject().put("on", false)); }
                    catch (Exception ignored) {}
                    break;
                case "usage_check":
                    checkUsageLimits(c);
                    break;
                case "routine_morning":
                case "routine_sleep":
                case "focus_end":
                case "clip_expire":
                    V8.onRoutineAlarm(c, type);
                    break;
            }
        } catch (Exception ignored) {}
        scheduleAll(c);
    }

    // ---------- settings endpoint ----------
    public static JSONObject settings(Context c, JSONObject json) throws Exception {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor e = p.edit();
        if (json.has("water_on")) e.putBoolean("water_on", json.optBoolean("water_on"));
        if (json.has("water_hours"))
            e.putFloat("water_hours", (float) json.optDouble("water_hours", 2));
        if (json.has("salah_on")) e.putBoolean("salah_on", json.optBoolean("salah_on"));
        if (json.has("salah_asr_hanafi"))
            e.putBoolean("salah_asr_hanafi", json.optBoolean("salah_asr_hanafi"));
        if (json.has("med_on")) e.putBoolean("med_on", json.optBoolean("med_on"));
        if (json.has("med_times")) e.putString("med_times", json.optString("med_times"));
        if (json.has("med_label")) e.putString("med_label", json.optString("med_label"));
        if (json.has("dnd_sched_on"))
            e.putBoolean("dnd_sched_on", json.optBoolean("dnd_sched_on"));
        if (json.has("dnd_on_time")) e.putString("dnd_on_time", json.optString("dnd_on_time"));
        if (json.has("dnd_off_time")) e.putString("dnd_off_time", json.optString("dnd_off_time"));
        if (json.has("usage_limits_on"))
            e.putBoolean("usage_limits_on", json.optBoolean("usage_limits_on"));
        if (json.has("usage_limits"))
            e.putString("usage_limits", json.optJSONObject("usage_limits") == null
                ? "{}" : json.optJSONObject("usage_limits").toString());
        if (json.has("charging_anim"))
            e.putBoolean("charging_anim", json.optBoolean("charging_anim"));
        e.apply();
        scheduleAll(c);
        return status(c);
    }
    public static JSONObject status(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        JSONObject o = ok();
        o.put("waterOn", p.getBoolean("water_on", false))
         .put("waterHours", p.getFloat("water_hours", 2f))
         .put("salahOn", p.getBoolean("salah_on", false))
         .put("salahAsrHanafi", p.getBoolean("salah_asr_hanafi", true))
         .put("medOn", p.getBoolean("med_on", false))
         .put("medTimes", p.getString("med_times", "08:00,14:00,21:00"))
         .put("medLabel", p.getString("med_label", "Father's medicine"))
         .put("dndSchedOn", p.getBoolean("dnd_sched_on", false))
         .put("dndOnTime", p.getString("dnd_on_time", "23:00"))
         .put("dndOffTime", p.getString("dnd_off_time", "07:00"))
         .put("usageLimitsOn", p.getBoolean("usage_limits_on", false))
         .put("usageLimits", new JSONObject(p.getString("usage_limits", "{}")))
         .put("chargingAnim", p.getBoolean("charging_anim", true))
         .put("salahToday", salahTimes(c, new Date()));
        return o;
    }

    // ---------- 1) app usage limits ----------
    static JSONObject limits(Context c) {
        try {
            JSONObject l = new JSONObject(
                prefs(c).getString("usage_limits", "{}"));
            if (l.length() == 0) { // sensible defaults, editable in UI
                l.put("com.instagram.android", 60);
                l.put("com.google.android.youtube", 120);
            }
            return l;
        } catch (Exception e) { return new JSONObject(); }
    }
    static long foregroundTodayMs(Context c, String pkg) {
        try {
            UsageStatsManager usm = (UsageStatsManager)
                c.getSystemService(Context.USAGE_STATS_SERVICE);
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
            List<UsageStats> stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                cal.getTimeInMillis(), System.currentTimeMillis());
            long total = 0;
            if (stats != null) for (UsageStats s : stats)
                if (pkg.equals(s.getPackageName()))
                    total += s.getTotalTimeInForeground();
            return total;
        } catch (Exception e) { return -1; }
    }
    static String appLabel(Context c, String pkg) {
        try {
            return String.valueOf(c.getPackageManager()
                .getApplicationLabel(c.getPackageManager()
                    .getApplicationInfo(pkg, 0)));
        } catch (Exception e) { return pkg; }
    }
    public static JSONObject checkUsageLimits(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        JSONObject out = ok();
        JSONArray arr = new JSONArray();
        out.put("usageAccess", V3.usageAccessGranted(c));
        JSONObject lim = limits(c);
        Iterator<String> keys = lim.keys();
        while (keys.hasNext()) {
            String pkg = keys.next();
            int limitMin = lim.optInt(pkg, 0);
            long usedMs = foregroundTodayMs(c, pkg);
            int usedMin = usedMs < 0 ? -1 : (int) (usedMs / 60000);
            boolean over = limitMin > 0 && usedMin >= limitMin;
            arr.put(new JSONObject().put("package", pkg)
                .put("name", appLabel(c, pkg))
                .put("limitMinutes", limitMin)
                .put("usedMinutesToday", usedMin).put("over", over));
            String alertKey = "usage_alerted_" + pkg + "_" + today();
            if (over && p.getBoolean("usage_limits_on", false)
                    && !p.getBoolean(alertKey, false)) {
                p.edit().putBoolean(alertKey, true).apply();
                String msg = appLabel(c, pkg) + " today: " + usedMin
                    + " minutes used — the limit was " + limitMin
                    + " minutes. That is enough, Marc 💚";
                notify(c, "App limit ⏰", msg, true);
                try {
                    MessageQueue.enqueue(c, "[auto] usage limit: " + msg,
                        null, "usage_limit");
                } catch (Exception ignored) {}
            }
        }
        out.put("apps", arr);
        return out;
    }

    // ---------- 3) Salah times, Nanded (calculated, approx) ----------
    // Solar calculation (standard prayer-time maths). Fajr/Isha 18°
    // (Karachi convention, common in India), Asr Hanafi factor 2 by
    // default (toggle in UI). Approx to a few minutes vs the local mosque
    // timetable — labelled as such in UI.
    static final double LAT = 19.1383, LON = 77.3210, TZ = 5.5;
    static double fixAngle(double a) { a = a % 360; return a < 0 ? a + 360 : a; }
    static double fixHour(double h) { h = h % 24; return h < 0 ? h + 24 : h; }
    static double dsin(double d) { return Math.sin(Math.toRadians(d)); }
    static double dcos(double d) { return Math.cos(Math.toRadians(d)); }
    static double dtan(double d) { return Math.tan(Math.toRadians(d)); }
    static double dasin(double x) { return Math.toDegrees(Math.asin(x)); }
    static double dacos(double x) { return Math.toDegrees(Math.acos(x)); }
    static double datan2(double y, double x) { return Math.toDegrees(Math.atan2(y, x)); }
    static double julian(Calendar cal) {
        int y = cal.get(Calendar.YEAR), m = cal.get(Calendar.MONTH) + 1,
            d = cal.get(Calendar.DAY_OF_MONTH);
        if (m <= 2) { y--; m += 12; }
        double a = Math.floor(y / 100.0);
        double b = 2 - a + Math.floor(a / 4.0);
        return Math.floor(365.25 * (y + 4716))
            + Math.floor(30.6001 * (m + 1)) + d + b - 1524.5;
    }
    // Returns {declination, equationOfTimeHours} for julian day jd.
    static double[] sunPosition(double jd) {
        double d = jd - 2451545.0;
        double g = fixAngle(357.529 + 0.98560028 * d);
        double q = fixAngle(280.459 + 0.98564736 * d);
        double l = fixAngle(q + 1.915 * dsin(g) + 0.020 * dsin(2 * g));
        double e = 23.439 - 0.00000036 * d;
        double ra = fixHour(datan2(dcos(e) * dsin(l), dcos(l)) / 15.0);
        double decl = dasin(dsin(e) * dsin(l));
        double eqt = q / 15.0 - ra;
        return new double[]{decl, eqt};
    }
    static double hourAngle(double angle, double decl) {
        double cosH = (-dsin(angle) - dsin(decl) * dsin(LAT))
            / (dcos(decl) * dcos(LAT));
        if (cosH < -1 || cosH > 1) return Double.NaN;
        return dacos(cosH) / 15.0;
    }
    public static JSONObject salahTimes(Context c, Date date) {
        JSONObject o = new JSONObject();
        try {
            Calendar cal = Calendar.getInstance();
            cal.setTime(date);
            cal.set(Calendar.HOUR_OF_DAY, 12);
            double jd = julian(cal) - LON / (15.0 * 24.0);
            double[] sp = sunPosition(jd);
            double decl = sp[0], eqt = sp[1];
            double noon = fixHour(12 - eqt);
            boolean hanafi = prefs(c).getBoolean("salah_asr_hanafi", true);
            double asrAngle = -Math.toDegrees(Math.atan(
                1.0 / ((hanafi ? 2 : 1) + dtan(Math.abs(LAT - decl)))));
            // hourAngle() takes depression angle; Asr altitude is negative of that.
            double fajr = noon - hourAngle(18, decl);
            double sunrise = noon - hourAngle(0.833, decl);
            double dhuhr = noon + 1.0 / 60.0; // +1 min precaution
            double asr = noon + hourAngle(asrAngle, decl);
            double maghrib = noon + hourAngle(0.833, decl);
            double isha = noon + hourAngle(18, decl);
            String[] names = {"fajr", "sunrise", "dhuhr", "asr", "maghrib", "isha"};
            double[] hrs = {fajr, sunrise, dhuhr, asr, maghrib, isha};
            for (int i = 0; i < names.length; i++) {
                double local = fixHour(hrs[i] + TZ - LON / 15.0);
                Calendar t = Calendar.getInstance();
                t.setTime(date);
                t.set(Calendar.HOUR_OF_DAY, (int) local);
                t.set(Calendar.MINUTE, (int) Math.round((local % 1) * 60) % 60);
                if ((int) Math.round((local % 1) * 60) == 60)
                    t.add(Calendar.HOUR_OF_DAY, 1);
                t.set(Calendar.SECOND, 0); t.set(Calendar.MILLISECOND, 0);
                o.put(names[i], fmtTime(t.getTimeInMillis()));
                o.put(names[i] + "Ms", t.getTimeInMillis());
            }
            o.put("place", "Nanded, Maharashtra")
             .put("method", "Calculated · Fajr/Isha 18° · Asr "
                 + (hanafi ? "Hanafi" : "Shafi") + " · approximate; compare with the mosque timetable");
        } catch (Exception e) {
            try { o.put("error", String.valueOf(e.getMessage())); }
            catch (Exception ignored) {}
        }
        return o;
    }

    // ---------- 5) charging reaction ----------
    static BroadcastReceiver chargingReceiver;
    public static synchronized void registerCharging(final Context ctx) {
        if (chargingReceiver != null) return;
        chargingReceiver = new BroadcastReceiver() {
            public void onReceive(Context c, Intent i) {
                if (!prefs(c).getBoolean("charging_anim", true)) return;
                if (Intent.ACTION_POWER_CONNECTED.equals(i.getAction())) {
                    try {
                        KatToast.showOverlay(c,
                            "Charging ⚡ Catherine is happy 💚");
                    } catch (Exception ignored) {}
                    FloatingAvatar.celebrate();
                }
            }
        };
        try {
            ctx.registerReceiver(chargingReceiver,
                new IntentFilter(Intent.ACTION_POWER_CONNECTED));
        } catch (Exception ignored) {}
    }

    // ---------- 6) weather, Nanded via Open-Meteo (no key) ----------
    static String wmoText(int code) {
        if (code == 0) return "Clear sky ☀️";
        if (code <= 2) return "Light clouds 🌤️";
        if (code == 3) return "Overcast ☁️";
        if (code == 45 || code == 48) return "Fog 🌫️";
        if (code >= 51 && code <= 57) return "Drizzle 🌦️";
        if (code >= 61 && code <= 67) return "Rain 🌧️";
        if (code >= 71 && code <= 77) return "Snow ❄️";
        if (code >= 80 && code <= 82) return "Heavy rain 🌧️";
        if (code >= 95) return "Thunderstorm ⛈️";
        return "Weather code " + code;
    }
    public static JSONObject weather(Context c, boolean force) throws Exception {
        SharedPreferences p = prefs(c);
        long cachedAt = p.getLong("weather_at", 0);
        String cached = p.getString("weather_json", "");
        if (!force && !cached.isEmpty()
                && System.currentTimeMillis() - cachedAt < 30 * 60000L) {
            JSONObject o = new JSONObject(cached);
            o.put("cached", true);
            return o;
        }
        String url = "https://api.open-meteo.com/v1/forecast?latitude=" + LAT
            + "&longitude=" + LON
            + "&current=temperature_2m,relative_humidity_2m,"
            + "apparent_temperature,weather_code,wind_speed_10m"
            + "&daily=temperature_2m_max,temperature_2m_min,"
            + "precipitation_probability_max&timezone=Asia%2FKolkata&forecast_days=1";
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10000); conn.setReadTimeout(10000);
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                conn.getInputStream(), StandardCharsets.UTF_8))) {
            String line; while ((line = r.readLine()) != null) sb.append(line);
        }
        JSONObject raw = new JSONObject(sb.toString());
        JSONObject cur = raw.optJSONObject("current");
        JSONObject daily = raw.optJSONObject("daily");
        JSONObject o = ok();
        o.put("place", "Nanded, Maharashtra");
        if (cur != null) {
            int code = cur.optInt("weather_code", -1);
            o.put("tempC", cur.optDouble("temperature_2m"))
             .put("feelsLikeC", cur.optDouble("apparent_temperature"))
             .put("humidityPct", cur.optInt("relative_humidity_2m"))
             .put("windKmh", cur.optDouble("wind_speed_10m"))
             .put("condition", wmoText(code)).put("weatherCode", code);
        }
        if (daily != null) {
            o.put("maxC", daily.optJSONArray("temperature_2m_max") != null
                    ? daily.getJSONArray("temperature_2m_max").optDouble(0) : 0)
             .put("minC", daily.optJSONArray("temperature_2m_min") != null
                    ? daily.getJSONArray("temperature_2m_min").optDouble(0) : 0)
             .put("rainChancePct",
                    daily.optJSONArray("precipitation_probability_max") != null
                    ? daily.getJSONArray("precipitation_probability_max").optInt(0) : 0);
        }
        o.put("source", "Open-Meteo").put("fetchedAt", System.currentTimeMillis());
        p.edit().putString("weather_json", o.toString())
            .putLong("weather_at", System.currentTimeMillis()).apply();
        return o;
    }

    // ---------- 7) quick notes ----------
    static File notesFile(Context c) { return new File(c.getFilesDir(), "notes.json"); }
    static synchronized JSONArray loadArray(File f) {
        try {
            if (!f.exists()) return new JSONArray();
            byte[] buf = new byte[(int) Math.min(f.length(), 2 * 1024 * 1024)];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0)
                    off += n;
                return new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
            }
        } catch (Exception e) { return new JSONArray(); }
    }
    static synchronized void saveArray(File f, JSONArray a) {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }
    public static JSONObject addNote(Context c, String text) throws Exception {
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) return err("empty note");
        JSONArray notes = loadArray(notesFile(c));
        JSONObject n = new JSONObject().put("id", UUID.randomUUID().toString())
            .put("text", text.length() > 2000 ? text.substring(0, 2000) : text)
            .put("ts", System.currentTimeMillis());
        notes.put(n);
        while (notes.length() > 500) notes.remove(0);
        saveArray(notesFile(c), notes);
        // Queue to Catherine so she sees it in chat too.
        MessageQueue.enqueue(c, "📝 Note: " + text, null, "quick_note");
        return ok().put("note", n).put("count", notes.length());
    }
    public static JSONObject listNotes(Context c) throws Exception {
        JSONArray notes = loadArray(notesFile(c));
        JSONArray rev = new JSONArray();
        for (int i = notes.length() - 1; i >= 0; i--) rev.put(notes.opt(i));
        return ok().put("count", notes.length()).put("notes", rev);
    }
    public static JSONObject deleteNote(Context c, String id) throws Exception {
        JSONArray notes = loadArray(notesFile(c));
        JSONArray keep = new JSONArray();
        int removed = 0;
        for (int i = 0; i < notes.length(); i++) {
            JSONObject n = notes.optJSONObject(i);
            if (n != null && id.equals(n.optString("id"))) removed++;
            else if (n != null) keep.put(n);
        }
        saveArray(notesFile(c), keep);
        return ok().put("removed", removed).put("count", keep.length());
    }

    // ---------- 8) expense tracker ----------
    static File expensesFile(Context c) {
        return new File(c.getFilesDir(), "expenses.json");
    }
    public static JSONObject addExpense(Context c, double amount, String note)
            throws Exception {
        if (amount <= 0) return err("amount must be > 0");
        JSONArray ex = loadArray(expensesFile(c));
        JSONObject e = new JSONObject().put("id", UUID.randomUUID().toString())
            .put("amount", amount)
            .put("note", note == null ? "" : note.trim())
            .put("ts", System.currentTimeMillis())
            .put("date", today());
        ex.put(e);
        while (ex.length() > 2000) ex.remove(0);
        saveArray(expensesFile(c), ex);
        return ok().put("expense", e).put("month", monthSummary(c));
    }
    public static JSONObject monthSummary(Context c) throws Exception {
        JSONArray ex = loadArray(expensesFile(c));
        String month = today().substring(0, 7);
        double total = 0, todayTotal = 0;
        int count = 0;
        JSONArray recent = new JSONArray();
        for (int i = ex.length() - 1; i >= 0; i--) {
            JSONObject e = ex.optJSONObject(i);
            if (e == null) continue;
            if (recent.length() < 30) recent.put(e);
            if (e.optString("date").startsWith(month)) {
                total += e.optDouble("amount"); count++;
            }
            if (e.optString("date").equals(today()))
                todayTotal += e.optDouble("amount");
        }
        return ok().put("month", month).put("monthTotal", total)
            .put("monthCount", count).put("todayTotal", todayTotal)
            .put("recent", recent);
    }
    public static JSONObject deleteExpense(Context c, String id) throws Exception {
        JSONArray ex = loadArray(expensesFile(c));
        JSONArray keep = new JSONArray();
        int removed = 0;
        for (int i = 0; i < ex.length(); i++) {
            JSONObject e = ex.optJSONObject(i);
            if (e != null && id.equals(e.optString("id"))) removed++;
            else if (e != null) keep.put(e);
        }
        saveArray(expensesFile(c), keep);
        return ok().put("removed", removed).put("month", monthSummary(c));
    }

    // ---------- 9) habit tracker (gym / prayer / sleep) ----------
    static final String[] HABITS = {"gym", "namaz", "sleep"};
    public static JSONObject habits(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        JSONObject o = ok();
        JSONArray arr = new JSONArray();
        for (String h : HABITS) {
            Set<String> days = p.getStringSet("habit_" + h, new HashSet<>());
            // Streak: consecutive days ending today or yesterday.
            int streak = 0;
            Calendar cal = Calendar.getInstance();
            SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            if (!days.contains(df.format(cal.getTime())))
                cal.add(Calendar.DAY_OF_YEAR, -1);
            while (days.contains(df.format(cal.getTime()))) {
                streak++;
                cal.add(Calendar.DAY_OF_YEAR, -1);
            }
            arr.put(new JSONObject().put("habit", h)
                .put("doneToday", days.contains(today()))
                .put("streak", streak).put("totalDays", days.size()));
        }
        o.put("habits", arr).put("date", today());
        return o;
    }
    public static JSONObject tickHabit(Context c, String habit, boolean done)
            throws Exception {
        boolean known = false;
        for (String h : HABITS) if (h.equals(habit)) known = true;
        if (!known) return err("habit must be gym, namaz (prayer) or sleep");
        SharedPreferences p = prefs(c);
        Set<String> days = new HashSet<>(
            p.getStringSet("habit_" + habit, new HashSet<>()));
        if (done) days.add(today()); else days.remove(today());
        p.edit().putStringSet("habit_" + habit, days).apply();
        return habits(c);
    }
}
