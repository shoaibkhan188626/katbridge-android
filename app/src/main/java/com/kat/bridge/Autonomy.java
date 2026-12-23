package com.kat.bridge;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.Calendar;
// v5.0 Autonomy + routines + tasks. Stored on phone only.
// Levels: observer (record only), assistant (suggest), proactive
// (act on low-risk, notify), autonomous (act within capabilities),
// custom (per-capability toggles decide). Default: proactive.
// Tier A sensitive actions run freely at Proactive+; only Tier B
// (destructive/external) always requires confirmation. Quiet hours and a daily
// interruption cap gate every proactive notification.
public final class Autonomy {
    private Autonomy() {}
    static final String PREFS = "kat_autonomy";
    public static final String[] LEVELS =
        {"observer", "assistant", "proactive", "autonomous", "custom"};
    public static final String[] CAPS = {
        "reminders", "salah_alerts", "usage_nudges", "battery_alerts",
        "focus_sessions", "dnd_control", "pc_actions", "messages",
        "notes_expenses", "screen_context"};
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    public static String level(Context c) {
        SharedPreferences p = prefs(c);
        String lv = p.getString("level", null);
        // v5.1.1: default is Proactive. Migrate the old Assistant
        // default when the user never explicitly chose a level
        // (set() marks level_user_set from now on).
        if (lv == null) return "proactive";
        if (lv.equals("assistant") && !p.getBoolean("level_user_set", false))
            return "proactive";
        return lv;
    }
    public static boolean emergencyPaused(Context c) {
        return prefs(c).getBoolean("emergency_pause", false);
    }
    public static boolean capEnabled(Context c, String cap) {
        // Sensitive capabilities default off; benign ones on.
        boolean def = !(cap.equals("pc_actions") || cap.equals("screen_context")
                || cap.equals("dnd_control"));
        return prefs(c).getBoolean("cap_" + cap, def);
    }
    public static boolean inQuietHours(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("quiet_on", true)) return false;
        int start = p.getInt("quiet_start_min", 23 * 60);
        int end = p.getInt("quiet_end_min", 7 * 60);
        Calendar cal = Calendar.getInstance();
        int now = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE);
        return start <= end ? (now >= start && now < end)
                            : (now >= start || now < end);
    }
    static String todayKey() {
        Calendar cal = Calendar.getInstance();
        return cal.get(Calendar.YEAR) + "-" + cal.get(Calendar.DAY_OF_YEAR);
    }
    public static int interruptionsToday(Context c) {
        SharedPreferences p = prefs(c);
        return todayKey().equals(p.getString("int_day", ""))
                ? p.getInt("int_count", 0) : 0;
    }
    // Gate for any proactive interruption. Returns reason if blocked.
    public static String gate(Context c, String cap, boolean sensitive) {
        if (emergencyPaused(c)) return "emergency_pause";
        if (PrivacyPause.isPaused(c)) return "privacy_paused";
        if (sensitive) return "confirmation_required";
        String lv = level(c);
        if (lv.equals("observer")) return "observer_level";
        if (lv.equals("custom") && !capEnabled(c, cap)) return "capability_off";
        if ((lv.equals("proactive") || lv.equals("autonomous"))
                && !capEnabled(c, cap)) return "capability_off";
        if (inQuietHours(c)) return "quiet_hours";
        int max = prefs(c).getInt("max_daily", 8);
        if (interruptionsToday(c) >= max) return "daily_cap";
        return null;
    }
    public static void record(Context c, String action, String outcome) {
        try {
            JSONArray h = history(c);
            JSONObject e = new JSONObject()
                .put("at", System.currentTimeMillis())
                .put("action", action).put("outcome", outcome)
                .put("level", level(c));
            JSONArray out = new JSONArray(); out.put(e);
            for (int i = 0; i < h.length() && i < 99; i++) out.put(h.get(i));
            prefs(c).edit().putString("history", out.toString()).apply();
            if (outcome.equals("notified") || outcome.equals("acted")) {
                SharedPreferences p = prefs(c);
                int n = interruptionsToday(c) + 1;
                p.edit().putString("int_day", todayKey())
                        .putInt("int_count", n).apply();
            }
        } catch (Exception ignored) {}
    }
    public static JSONArray history(Context c) {
        try { return new JSONArray(prefs(c).getString("history", "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }
    public static JSONObject get(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        JSONObject caps = new JSONObject();
        for (String cap : CAPS) caps.put(cap, capEnabled(c, cap));
        return new JSONObject().put("ok", true)
            .put("level", level(c))
            .put("levels", new JSONArray(java.util.Arrays.asList(LEVELS)))
            .put("quietOn", p.getBoolean("quiet_on", true))
            .put("quietStartMin", p.getInt("quiet_start_min", 23 * 60))
            .put("quietEndMin", p.getInt("quiet_end_min", 7 * 60))
            .put("inQuietHours", inQuietHours(c))
            .put("maxDailyInterruptions", p.getInt("max_daily", 8))
            .put("interruptionsToday", interruptionsToday(c))
            .put("emergencyPause", emergencyPaused(c))
            .put("capabilities", caps)
            .put("sensitiveAlwaysConfirm", false)
            .put("gateTiers", "A: allowed at Proactive+; B: confirm destructive/external")
            .put("history", history(c));
    }
    public static JSONObject set(Context c, JSONObject j) throws Exception {
        SharedPreferences.Editor e = prefs(c).edit();
        if (j.has("level")) {
            String lv = j.optString("level");
            boolean ok = false;
            for (String l : LEVELS) if (l.equals(lv)) ok = true;
            if (!ok) return new JSONObject().put("ok", false)
                    .put("error", "unknown level " + lv);
            e.putString("level", lv).putBoolean("level_user_set", true);
        }
        if (j.has("quietOn")) e.putBoolean("quiet_on", j.optBoolean("quietOn"));
        if (j.has("quietStartMin")) e.putInt("quiet_start_min",
                Math.max(0, Math.min(1439, j.optInt("quietStartMin"))));
        if (j.has("quietEndMin")) e.putInt("quiet_end_min",
                Math.max(0, Math.min(1439, j.optInt("quietEndMin"))));
        if (j.has("maxDailyInterruptions")) e.putInt("max_daily",
                Math.max(0, Math.min(100, j.optInt("maxDailyInterruptions"))));
        if (j.has("emergencyPause")) e.putBoolean("emergency_pause",
                j.optBoolean("emergencyPause"));
        JSONObject caps = j.optJSONObject("capabilities");
        if (caps != null) for (String cap : CAPS)
            if (caps.has(cap)) e.putBoolean("cap_" + cap, caps.optBoolean(cap));
        e.apply();
        record(c, "autonomy_settings_changed", "recorded");
        return get(c);
    }

    // ---------- Routines (local definitions + trigger evaluation) ----
    public static final String[] ROUTINES = {"morning", "coding", "prayer", "sleep"};
    public static boolean routineEnabled(Context c, String r) {
        return prefs(c).getBoolean("routine_" + r, true);
    }
    public static JSONObject routines(Context c) throws Exception {
        JSONArray arr = new JSONArray();
        String[][] defs = {
            {"morning", "Morning", "charging_or_wake", "Briefing: next prayer, tasks, weather"},
            {"coding", "Coding", "usage_limit_or_manual", "Focus session suggestion, DND offer"},
            {"prayer", "Prayer", "salah_approaching", "Gentle alert before each prayer"},
            {"sleep", "Sleep", "late_night", "Wind-down nudge, quiet hours respected"}};
        for (String[] d : defs) arr.put(new JSONObject()
            .put("id", d[0]).put("name", d[1]).put("trigger", d[2])
            .put("action", d[3]).put("enabled", routineEnabled(c, d[0])));
        return new JSONObject().put("ok", true).put("routines", arr)
            .put("level", level(c)).put("inQuietHours", inQuietHours(c));
    }
    public static JSONObject setRoutine(Context c, JSONObject j) throws Exception {
        String id = j.optString("id");
        boolean known = false;
        for (String r : ROUTINES) if (r.equals(id)) known = true;
        if (!known) return new JSONObject().put("ok", false)
                .put("error", "unknown routine " + id);
        prefs(c).edit().putBoolean("routine_" + id,
                j.optBoolean("enabled", true)).apply();
        return routines(c);
    }
    // Evaluate an event trigger. Never performs sensitive actions;
    // returns decision so caller/UI/Catherine can act appropriately.
    public static JSONObject evaluate(Context c, String trigger) throws Exception {
        String routine = null, cap = "reminders", msg = "";
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        switch (trigger) {
            case "charging": routine = "morning"; cap = "reminders";
                msg = "Charging started. Morning briefing is ready when you are."; break;
            case "usage_limit": routine = "coding"; cap = "usage_nudges";
                msg = "Usage limit reached. A focus session may help."; break;
            case "salah_approaching": routine = "prayer"; cap = "salah_alerts";
                msg = "Prayer time is approaching."; break;
            case "low_battery": routine = "sleep"; cap = "battery_alerts";
                msg = "Battery is low. Consider charging."; break;
            case "late_night": routine = "sleep"; cap = "reminders";
                msg = hour >= 23 || hour < 4
                    ? "It is late. Wind down when you can." : "Not late night."; break;
            default: return new JSONObject().put("ok", false)
                    .put("error", "unknown trigger " + trigger);
        }
        if (!routineEnabled(c, routine)) {
            record(c, "routine_" + routine + ":" + trigger, "routine_off");
            return new JSONObject().put("ok", true).put("decision", "routine_off")
                    .put("routine", routine);
        }
        String blocked = gate(c, cap, false);
        String lv = level(c);
        String decision = blocked != null ? "blocked:" + blocked
            : lv.equals("assistant") ? "suggest" : "notify";
        record(c, "routine_" + routine + ":" + trigger,
               decision.equals("notify") ? "notified" : decision);
        return new JSONObject().put("ok", true).put("decision", decision)
            .put("routine", routine).put("message", msg).put("level", lv);
    }


    // ---------- v5.1.1 tiered gate (ask-first redesigned) ----------
    // User feedback: blanket ask-first kills autonomy. Two tiers:
    // Tier A (everyday Catherine actions): screenshot/screen, tap/
    // text/key/swipe/lock, DND/focus, camera/mic, PC actions, /run,
    // update push, file transfer. Allowed without confirmation at
    // Proactive (the default) and Autonomous. Assistant asks first.
    // Tier B (destructive / irreversible / external): delete files
    // or records, uninstall, PC shutdown/restart, send SMS/call/
    // notification reply to other people, cleaner delete. Always
    // requires confirmed:true (or X-Kat-Confirmed: 1), every level.
    // Observer blocks all sensitive actions. Custom: Tier A follows
    // the capability toggle; Tier B still confirms.
    public static String sensitiveCap(String path) {
        if (path.equals("/sms/send") || path.equals("/call")
                || path.equals("/notifications/reply")) return "messages";
        if (path.startsWith("/pc/") || path.equals("/run")
                || path.equals("/uninstall") || path.startsWith("/update/")
                || path.equals("/cleaner/delete")
                || path.equals("/file/to-pc")) return "pc_actions";
        if (path.equals("/screen") || path.startsWith("/screenshot")
                || path.equals("/camera") || path.equals("/mic/record")
                || path.equals("/tap") || path.equals("/swipe")
                || path.equals("/text") || path.equals("/key")
                || path.equals("/lock")) return "screen_context";
        if (path.equals("/dnd") || path.equals("/focus")) return "dnd_control";
        if (path.equals("/notes/delete") || path.equals("/expenses/delete")
                || path.equals("/tasks/delete")
                || path.equals("/clipboard/history/clear")
                || path.equals("/notifications/clear")) return "notes_expenses";
        return null;
    }
    public static boolean isTierB(String path, String action) {
        if (path.equals("/sms/send") || path.equals("/call")
                || path.equals("/notifications/reply")
                || path.equals("/uninstall")
                || path.equals("/cleaner/delete")
                || path.equals("/notes/delete")
                || path.equals("/expenses/delete")
                || path.equals("/tasks/delete")
                || path.equals("/clipboard/history/clear")
                || path.equals("/notifications/clear")) return true;
        if (path.equals("/pc/action") && action != null
                && (action.equals("shutdown") || action.equals("restart")))
            return true;
        return false;
    }
    public static String sensitiveGate(Context c, String path, boolean confirmed) {
        return sensitiveGate(c, path, null, confirmed);
    }
    public static String sensitiveGate(Context c, String path, String action,
                                       boolean confirmed) {
        String cap = sensitiveCap(path);
        if (cap == null) return null;
        if (emergencyPaused(c)) return "emergency_pause";
        String lv = level(c);
        if (lv.equals("observer")) return "observer_level";
        if (isTierB(path, action))
            return confirmed ? null : "confirmation_required";
        // Tier A
        if (lv.equals("proactive") || lv.equals("autonomous")) return null;
        if (lv.equals("custom"))
            return capEnabled(c, cap) || confirmed ? null
                    : "confirmation_required";
        // assistant: ask first
        return confirmed ? null : "confirmation_required";
    }
    public static int enabledCapCount(Context c) {
        int n = 0;
        for (String cap : CAPS) if (capEnabled(c, cap)) n++;
        return n;
    }
    // ---------- v5.1 routine event listeners ----------
    // Called by BridgeService receivers (charging, low battery).
    // Throttled per trigger; evaluate() applies all gates; notify /
    // suggest decisions surface as a local notification.
    public static void onEvent(Context c, String trigger) {
        try {
            SharedPreferences p = prefs(c);
            long last = p.getLong("event_" + trigger, 0);
            long now = System.currentTimeMillis();
            if (now - last < 30 * 60000L) return;
            p.edit().putLong("event_" + trigger, now).apply();
            JSONObject r = evaluate(c, trigger);
            String decision = r.optString("decision");
            if (decision.equals("notify") || decision.equals("suggest")) {
                Notification n = new Notification.Builder(c, "katbridge")
                    .setContentTitle("Catherine")
                    .setContentText(r.optString("message"))
                    .setStyle(new Notification.BigTextStyle()
                        .bigText(r.optString("message")))
                    .setSmallIcon(android.R.drawable.ic_dialog_info)
                    .setAutoCancel(true).build();
                NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null) nm.notify(8790 + trigger.hashCode() % 100, n);
            }
        } catch (Exception ignored) {}
    }

    // ---------- Tasks (persistent, on phone) ----------
    static File tasksFile(Context c) { return new File(c.getFilesDir(), "tasks.json"); }
    static synchronized JSONArray loadTasks(Context c) {
        try {
            File f = tasksFile(c);
            if (!f.exists()) return new JSONArray();
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int n = in.read(buf);
                return new JSONArray(new String(buf, 0, Math.max(0, n), "UTF-8"));
            }
        } catch (Exception e) { return new JSONArray(); }
    }
    static synchronized void saveTasks(Context c, JSONArray a) throws Exception {
        File tmp = new File(c.getFilesDir(), "tasks.json.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(a.toString().getBytes("UTF-8"));
        }
        if (!tmp.renameTo(tasksFile(c))) throw new Exception("task save failed");
    }
    public static JSONObject tasks(Context c) throws Exception {
        return new JSONObject().put("ok", true).put("tasks", loadTasks(c));
    }
    public static JSONObject addTask(Context c, JSONObject j) throws Exception {
        String title = j.optString("title").trim();
        if (title.isEmpty()) return new JSONObject().put("ok", false)
                .put("error", "title required");
        JSONArray a = loadTasks(c);
        JSONObject t = new JSONObject()
            .put("id", "t" + System.currentTimeMillis())
            .put("title", title)
            .put("note", j.optString("note"))
            .put("dueMs", j.optLong("dueMs", 0))
            .put("priority", j.optString("priority", "normal"))
            .put("done", false)
            .put("createdMs", System.currentTimeMillis());
        a.put(t); saveTasks(c, a);
        record(c, "task_added", "recorded");
        return new JSONObject().put("ok", true).put("task", t).put("tasks", a);
    }
    public static JSONObject updateTask(Context c, JSONObject j) throws Exception {
        String id = j.optString("id");
        JSONArray a = loadTasks(c); boolean found = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject t = a.getJSONObject(i);
            if (t.optString("id").equals(id)) {
                if (j.has("title")) t.put("title", j.optString("title"));
                if (j.has("note")) t.put("note", j.optString("note"));
                if (j.has("dueMs")) t.put("dueMs", j.optLong("dueMs"));
                if (j.has("priority")) t.put("priority", j.optString("priority"));
                if (j.has("done")) t.put("done", j.optBoolean("done"));
                found = true;
            }
        }
        if (!found) return new JSONObject().put("ok", false).put("error", "task not found");
        saveTasks(c, a);
        return new JSONObject().put("ok", true).put("tasks", a);
    }
    public static JSONObject deleteTask(Context c, JSONObject j) throws Exception {
        String id = j.optString("id");
        JSONArray a = loadTasks(c), out = new JSONArray();
        for (int i = 0; i < a.length(); i++)
            if (!a.getJSONObject(i).optString("id").equals(id)) out.put(a.get(i));
        saveTasks(c, out);
        return new JSONObject().put("ok", true).put("tasks", out);
    }
}
