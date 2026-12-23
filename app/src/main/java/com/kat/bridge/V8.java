package com.kat.bridge;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

// v5.4 feature pack backend: briefing, outbox, digest, focus,
// insights, clipboard share, timeline, dashboard, widget config,
// routine firing, system-wide search. English only.
public class V8 {
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("kat_v8", Context.MODE_PRIVATE);
    }
    static JSONObject ok() throws Exception {
        return new JSONObject().put("ok", true);
    }
    static JSONObject err(String e) throws Exception {
        return new JSONObject().put("ok", false).put("error", e);
    }
    static String today() {
        return new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
    }

    // ---------- 1) Morning briefing ----------
    public static JSONObject briefing(Context c) throws Exception {
        JSONObject o = ok();
        o.put("date", today());
        try { o.put("salah", V7.salahCountdown(c)); } catch (Exception ignored) {}
        try { o.put("weather", V6.weather(c, false)); } catch (Exception ignored) {}
        JSONArray open = new JSONArray();
        JSONArray tasks = Autonomy.loadTasks(c);
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t != null && !t.optBoolean("done")) open.put(t);
        }
        o.put("openTasks", open).put("openTaskCount", open.length());
        // Yesterday screen time (usage access permitting).
        long yesterdayMin = -1; String topApp = "";
        try {
            UsageStatsManager usm = (UsageStatsManager)
                c.getSystemService(Context.USAGE_STATS_SERVICE);
            Calendar cal = Calendar.getInstance();
            cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0);
            cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0);
            long end = cal.getTimeInMillis();
            List<UsageStats> stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY, end - 86400000L, end);
            Map<String, Long> byPkg = new HashMap<>();
            if (stats != null) for (UsageStats s : stats)
                if (s.getTotalTimeInForeground() > 0)
                    byPkg.merge(s.getPackageName(),
                        s.getTotalTimeInForeground(), Long::sum);
            long total = 0, best = 0;
            for (Map.Entry<String, Long> e : byPkg.entrySet()) {
                total += e.getValue();
                if (e.getValue() > best) {
                    best = e.getValue(); topApp = V6.appLabel(c, e.getKey());
                }
            }
            yesterdayMin = total / 60000;
        } catch (Exception ignored) {}
        o.put("yesterdayScreenMinutes", yesterdayMin)
         .put("yesterdayTopApp", topApp);
        o.put("pcIp", "100.x.x.x")
         .put("pcNote", "PC reachability is checked live in the app UI.");
        try { o.put("habits", V6.habits(c)); } catch (Exception ignored) {}
        try { o.put("expenses", V6.monthSummary(c)); } catch (Exception ignored) {}
        StringBuilder s = new StringBuilder("Good morning, Marc. ");
        JSONObject cd = o.optJSONObject("salah");
        if (cd != null) s.append("Next prayer ").append(cd.optString("next"))
            .append(" at ").append(cd.optString("at")).append(". ");
        s.append(open.length()).append(" open task")
         .append(open.length() == 1 ? "" : "s").append(". ");
        if (yesterdayMin >= 0)
            s.append("Yesterday screen time ").append(yesterdayMin / 60)
             .append("h ").append(yesterdayMin % 60).append("m. ");
        o.put("summary", s.toString().trim());
        return o;
    }

    // ---------- 2) Catherine Outbox ----------
    static File outboxFile(Context c) {
        return new File(c.getFilesDir(), "outbox.json");
    }
    static synchronized JSONArray loadOutbox(Context c) {
        try {
            File f = outboxFile(c);
            if (!f.exists()) return new JSONArray();
            byte[] buf = new byte[(int) Math.min(f.length(), 1024 * 1024)];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length
                        && (n = in.read(buf, off, buf.length - off)) > 0)
                    off += n;
                return new JSONArray(new String(buf, 0, off,
                    StandardCharsets.UTF_8));
            }
        } catch (Exception e) { return new JSONArray(); }
    }
    static synchronized void saveOutbox(Context c, JSONArray a) {
        try (FileOutputStream out = new FileOutputStream(outboxFile(c))) {
            out.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }
    public static synchronized void outboxRecord(Context c, JSONObject m) {
        try {
            JSONArray a = loadOutbox(c);
            String id = m.optString("id");
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o != null && id.equals(o.optString("id"))) return;
            }
            String text = m.optString("text");
            a.put(new JSONObject().put("id", id)
                .put("type", m.optString("type", "message"))
                .put("preview", text.length() > 120
                    ? text.substring(0, 120) + "…" : text)
                .put("state", "queued")
                .put("ts", m.optLong("ts", System.currentTimeMillis()))
                .put("updatedAt", System.currentTimeMillis())
                .put("attempts", 1));
            while (a.length() > 100) a.remove(0);
            saveOutbox(c, a);
        } catch (Exception ignored) {}
    }
    public static synchronized void outboxAck(Context c, JSONArray ids) {
        try {
            JSONArray a = loadOutbox(c);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null || ids == null) continue;
                for (int j = 0; j < ids.length(); j++)
                    if (o.optString("id").equals(ids.optString(j))) {
                        o.put("state", "delivered");
                        o.put("updatedAt", System.currentTimeMillis());
                    }
            }
            saveOutbox(c, a);
        } catch (Exception ignored) {}
    }
    // Queued >10 min with no ack reads as failed (retryable).
    static String effectiveState(JSONObject o) {
        String st = o.optString("state", "queued");
        if (st.equals("queued")
                && System.currentTimeMillis() - o.optLong("ts") > 10 * 60000L)
            return "failed";
        return st;
    }
    public static JSONObject outbox(Context c) throws Exception {
        JSONArray a = loadOutbox(c), rev = new JSONArray();
        for (int i = a.length() - 1; i >= 0; i--) {
            JSONObject o = new JSONObject(a.optJSONObject(i).toString());
            o.put("state", effectiveState(o));
            rev.put(o);
        }
        return ok().put("count", rev.length()).put("items", rev);
    }
    public static synchronized JSONObject outboxAction(Context c,
            JSONObject j) throws Exception {
        String id = j.optString("id"), action = j.optString("action");
        JSONArray a = loadOutbox(c);
        JSONObject found = null;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && id.equals(o.optString("id"))) found = o;
        }
        if (found == null) return err("outbox item not found");
        if (action.equals("cancel")) {
            // Remove from live queue too so it never delivers.
            JSONArray q = MessageQueue.load(c), keep = new JSONArray();
            for (int i = 0; i < q.length(); i++) {
                JSONObject m = q.optJSONObject(i);
                if (m != null && !id.equals(m.optString("id"))) keep.put(m);
            }
            MessageQueue.save(c, keep);
            found.put("state", "cancelled");
        } else if (action.equals("retry")) {
            // Re-queue the full message if still present; else re-queue
            // the preview text as a fresh message.
            JSONArray q = MessageQueue.load(c);
            boolean present = false;
            for (int i = 0; i < q.length(); i++) {
                JSONObject m = q.optJSONObject(i);
                if (m != null && id.equals(m.optString("id"))) present = true;
            }
            if (!present) {
                JSONObject r = MessageQueue.enqueue(c,
                    found.optString("preview"), null, "outbox_retry");
                if (!r.optBoolean("ok")) return r;
                found.put("id", r.optString("id"));
            }
            found.put("state", "queued");
            found.put("ts", System.currentTimeMillis());
            found.put("attempts", found.optInt("attempts", 1) + 1);
        } else return err("action must be retry or cancel");
        found.put("updatedAt", System.currentTimeMillis());
        saveOutbox(c, a);
        return outbox(c);
    }

    // ---------- 5) Notification digest (opt-in, selected apps) ----------
    public static JSONObject digestSettings(Context c, JSONObject j)
            throws Exception {
        SharedPreferences p = prefs(c);
        if (j != null) {
            SharedPreferences.Editor e = p.edit();
            if (j.has("enabled")) e.putBoolean("digest_on",
                j.optBoolean("enabled"));
            if (j.has("apps")) e.putString("digest_apps",
                j.optJSONArray("apps") == null ? "[]"
                    : j.optJSONArray("apps").toString());
            e.apply();
        }
        return ok().put("enabled", p.getBoolean("digest_on", false))
            .put("apps", new JSONArray(p.getString("digest_apps", "[]")));
    }
    public static JSONObject digest(Context c) throws Exception {
        JSONObject cfg = digestSettings(c, null);
        if (!cfg.optBoolean("enabled"))
            return ok().put("enabled", false)
                .put("note", "Notification digest is off (opt-in).")
                .put("groups", new JSONArray());
        Set<String> allowed = new HashSet<>();
        JSONArray apps = cfg.optJSONArray("apps");
        if (apps != null) for (int i = 0; i < apps.length(); i++)
            allowed.add(apps.optString(i));
        JSONObject list = KatNotificationListener.list();
        Map<String, JSONArray> byApp = new LinkedHashMap<>();
        JSONArray notifs = list.optJSONArray("notifications");
        if (notifs != null) for (int i = 0; i < notifs.length(); i++) {
            JSONObject n = notifs.optJSONObject(i);
            if (n == null) continue;
            String pkg = n.optString("package");
            if (!allowed.isEmpty() && !allowed.contains(pkg)) continue;
            byApp.computeIfAbsent(pkg, k -> new JSONArray()).put(n);
        }
        JSONArray groups = new JSONArray();
        for (Map.Entry<String, JSONArray> e : byApp.entrySet())
            groups.put(new JSONObject().put("package", e.getKey())
                .put("app", V6.appLabel(c, e.getKey()))
                .put("count", e.getValue().length())
                .put("items", e.getValue()));
        return ok().put("enabled", true).put("groups", groups)
            .put("total", notifs == null ? 0 : notifs.length());
    }

    // ---------- 6) Focus sessions (Pomodoro) ----------
    public static JSONObject focusStatus(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        long end = p.getLong("focus_end", 0);
        boolean active = end > System.currentTimeMillis();
        if (!active && end > 0) { restoreFocus(c); end = 0; }
        return ok().put("active", active)
            .put("endsAt", end)
            .put("remainingMinutes",
                active ? (end - System.currentTimeMillis()) / 60000 : 0)
            .put("label", p.getString("focus_label", ""));
    }
    static void restoreFocus(Context c) {
        SharedPreferences p = prefs(c);
        try {
            if (p.getBoolean("focus_dnd_was_on", false) == false)
                V3.dndSet(c, new JSONObject().put("on", false));
            AudioManager am = (AudioManager)
                c.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && p.contains("focus_ringer"))
                am.setRingerMode(p.getInt("focus_ringer",
                    AudioManager.RINGER_MODE_NORMAL));
        } catch (Exception ignored) {}
        p.edit().remove("focus_end").remove("focus_label")
            .remove("focus_ringer").remove("focus_dnd_was_on").apply();
    }
    public static JSONObject focusStart(Context c, JSONObject j)
            throws Exception {
        int minutes = Math.max(5, Math.min(180, j.optInt("minutes", 25)));
        SharedPreferences p = prefs(c);
        AudioManager am = (AudioManager)
            c.getSystemService(Context.AUDIO_SERVICE);
        boolean dndWasOn = false;
        try { dndWasOn = V3.dndGet(c).optBoolean("dndOn"); }
        catch (Exception ignored) {}
        long end = System.currentTimeMillis() + minutes * 60000L;
        p.edit().putLong("focus_end", end)
            .putString("focus_label", j.optString("label", "Focus"))
            .putInt("focus_ringer", am == null
                ? AudioManager.RINGER_MODE_NORMAL : am.getRingerMode())
            .putBoolean("focus_dnd_was_on", dndWasOn).apply();
        JSONObject dnd = V3.dndSet(c, new JSONObject().put("on", true));
        V6.scheduleAt(c, end, "focus_end", "", 6140);
        // Distraction check: current usage vs limits, reported honestly.
        JSONObject limits = null;
        try { limits = V6.checkUsageLimits(c); } catch (Exception ignored) {}
        return focusStatus(c).put("dnd", dnd)
            .put("usageLimits", limits == null ? JSONObject.NULL : limits);
    }
    public static JSONObject focusStop(Context c) throws Exception {
        V6.cancelAlarm(c, "focus_end", "", 6140);
        restoreFocus(c);
        return focusStatus(c);
    }

    // ---------- 8) Monthly insights ----------
    public static JSONObject insights(Context c) throws Exception {
        JSONObject o = ok().put("month", today().substring(0, 7));
        JSONArray ex = V6.loadArray(V6.expensesFile(c));
        Map<String, Double> byNote = new HashMap<>();
        double total = 0; int count = 0; double biggest = 0;
        String biggestNote = "";
        for (int i = 0; i < ex.length(); i++) {
            JSONObject e = ex.optJSONObject(i);
            if (e == null || !e.optString("date")
                    .startsWith(today().substring(0, 7))) continue;
            double amt = e.optDouble("amount");
            total += amt; count++;
            String note = e.optString("note", "other");
            if (note.isEmpty()) note = "other";
            byNote.merge(note.toLowerCase(), amt, Double::sum);
            if (amt > biggest) { biggest = amt; biggestNote = note; }
        }
        JSONArray cats = new JSONArray();
        List<Map.Entry<String, Double>> sorted =
            new ArrayList<>(byNote.entrySet());
        sorted.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        for (int i = 0; i < Math.min(8, sorted.size()); i++)
            cats.put(new JSONObject().put("category", sorted.get(i).getKey())
                .put("total", sorted.get(i).getValue()));
        o.put("expenseTotal", total).put("expenseCount", count)
         .put("biggestExpense", biggest).put("biggestNote", biggestNote)
         .put("categories", cats);
        try { o.put("habits", V6.habits(c)); } catch (Exception ignored) {}
        try { o.put("usageToday", V7.usageChart(c)); } catch (Exception ignored) {}
        JSONArray tasks = Autonomy.loadTasks(c);
        int done = 0, open = 0;
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t == null) continue;
            if (t.optBoolean("done")) done++; else open++;
        }
        o.put("tasksDone", done).put("tasksOpen", open);
        o.put("notesCount", V6.loadArray(V6.notesFile(c)).length());
        return o;
    }

    // ---------- 9) Cross-device clipboard (selected + expiry) ----------
    public static JSONObject clipboardShare(Context c, JSONObject j)
            throws Exception {
        String text = j.optString("text");
        if (text.isEmpty()) {
            JSONObject clip = Controls.clipboardGet(c);
            text = clip.optString("text");
        }
        if (text.isEmpty()) return err("nothing to share — copy text first, "
            + "open KatBridge, then share");
        int expiryMin = Math.max(1, Math.min(1440,
            j.optInt("expiryMinutes", 15)));
        JSONObject r = V5.pcRunSafe(c,
            "Set-Clipboard -Value " + V5.psQuote(text)
            + "; 'set " + text.length() + " chars'");
        if (!r.optBoolean("ok")) return r;
        long expires = System.currentTimeMillis() + expiryMin * 60000L;
        prefs(c).edit().putLong("clip_share_expires", expires)
            .putInt("clip_share_chars", text.length()).apply();
        V6.scheduleAt(c, expires, "clip_expire", "", 6141);
        return ok().put("chars", text.length()).put("expiresAt", expires)
            .put("expiryMinutes", expiryMin)
            .put("note", "PC clipboard will be cleared at expiry if the "
                + "bridge can reach the PC then.");
    }
    public static JSONObject clipboardShareStatus(Context c) throws Exception {
        long exp = prefs(c).getLong("clip_share_expires", 0);
        return ok().put("active", exp > System.currentTimeMillis())
            .put("expiresAt", exp)
            .put("chars", prefs(c).getInt("clip_share_chars", 0));
    }

    // ---------- 10) Personal timeline ----------
    public static JSONObject timeline(Context c, String query)
            throws Exception {
        String q = query == null ? "" : query.toLowerCase().trim();
        JSONArray items = new JSONArray();
        JSONArray notes = V6.loadArray(V6.notesFile(c));
        for (int i = 0; i < notes.length(); i++) {
            JSONObject n = notes.optJSONObject(i);
            if (n != null) items.put(new JSONObject().put("kind", "note")
                .put("title", n.optString("text"))
                .put("ts", n.optLong("ts")));
        }
        JSONArray ex = V6.loadArray(V6.expensesFile(c));
        for (int i = 0; i < ex.length(); i++) {
            JSONObject e = ex.optJSONObject(i);
            if (e != null) items.put(new JSONObject().put("kind", "expense")
                .put("title", "₹" + e.optDouble("amount") + " "
                    + e.optString("note"))
                .put("ts", e.optLong("ts")));
        }
        JSONArray tasks = Autonomy.loadTasks(c);
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t != null) items.put(new JSONObject().put("kind", "task")
                .put("title", t.optString("title")
                    + (t.optBoolean("done") ? " (done)" : ""))
                .put("ts", t.optLong("ts", t.optLong("createdAt"))));
        }
        // Audit tail as activity milestones (last 100 lines).
        try {
            File f = new File(c.getFilesDir(), "audit.log");
            if (f.exists()) {
                List<String> lines = new ArrayList<>();
                try (BufferedReader br = new BufferedReader(
                        new FileReader(f))) {
                    String line;
                    while ((line = br.readLine()) != null) lines.add(line);
                }
                for (int i = Math.max(0, lines.size() - 100);
                        i < lines.size(); i++) {
                    String line = lines.get(i);
                    items.put(new JSONObject().put("kind", "activity")
                        .put("title", line.length() > 25
                            ? line.substring(25).trim() : line)
                        .put("tsText", line.length() > 19
                            ? line.substring(0, 19) : "")
                        .put("ts", 0));
                }
            }
        } catch (Exception ignored) {}
        List<JSONObject> list = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.optJSONObject(i);
            if (o == null) continue;
            if (!q.isEmpty() && !o.optString("title").toLowerCase()
                    .contains(q) && !o.optString("kind").contains(q))
                continue;
            list.add(o);
        }
        list.sort((a, b) -> Long.compare(b.optLong("ts"), a.optLong("ts")));
        JSONArray out = new JSONArray();
        for (int i = 0; i < Math.min(200, list.size()); i++)
            out.put(list.get(i));
        return ok().put("count", out.length()).put("items", out);
    }

    // ---------- 4) Custom dashboard (pin / reorder / hide) ----------
    public static final String[][] SHORTCUTS = {
        {"message", "Message"}, {"focus", "Focus"}, {"note", "Note"},
        {"expense", "Expense"}, {"salah", "Salah"}, {"weather", "Weather"},
        {"usage", "Usage"}, {"habits", "Habits"}, {"clipboard", "Clipboard"},
        {"files", "Files"}, {"battery", "Battery"}, {"speak", "Speak"},
        {"torch", "Torch"}, {"pc", "PC"}, {"vault", "Vault"},
        {"search", "Search"}, {"briefing", "Briefing"},
        {"timeline", "Timeline"}, {"checkins", "Check-ins"},
        {"followups", "Follow-ups"}, {"voicenotes", "Voice notes"},
        {"shelf", "File shelf"}, {"medicine", "Medicine"}};
    public static List<String> dashboardOrder(Context c) {
        String saved = prefs(c).getString("dashboard_order", "");
        List<String> order = new ArrayList<>();
        if (!saved.isEmpty())
            for (String s : saved.split(",")) if (!s.isEmpty()) order.add(s);
        for (String[] s : SHORTCUTS)
            if (!order.contains(s[0])) order.add(s[0]);
        return order;
    }
    public static Set<String> dashboardHidden(Context c) {
        String saved = prefs(c).getString("dashboard_hidden", "");
        Set<String> hidden = new HashSet<>();
        if (!saved.isEmpty())
            for (String s : saved.split(",")) if (!s.isEmpty()) hidden.add(s);
        return hidden;
    }
    public static JSONObject dashboard(Context c, JSONObject j)
            throws Exception {
        if (j != null) {
            SharedPreferences.Editor e = prefs(c).edit();
            if (j.has("order")) {
                JSONArray a = j.optJSONArray("order");
                StringBuilder sb = new StringBuilder();
                if (a != null) for (int i = 0; i < a.length(); i++) {
                    if (sb.length() > 0) sb.append(",");
                    sb.append(a.optString(i));
                }
                e.putString("dashboard_order", sb.toString());
            }
            if (j.has("hidden")) {
                JSONArray a = j.optJSONArray("hidden");
                StringBuilder sb = new StringBuilder();
                if (a != null) for (int i = 0; i < a.length(); i++) {
                    if (sb.length() > 0) sb.append(",");
                    sb.append(a.optString(i));
                }
                e.putString("dashboard_hidden", sb.toString());
            }
            e.apply();
        }
        JSONArray order = new JSONArray();
        for (String s : dashboardOrder(c)) order.put(s);
        JSONArray hidden = new JSONArray();
        for (String s : dashboardHidden(c)) hidden.put(s);
        JSONArray all = new JSONArray();
        for (String[] s : SHORTCUTS)
            all.put(new JSONObject().put("id", s[0]).put("label", s[1]));
        return ok().put("order", order).put("hidden", hidden)
            .put("shortcuts", all);
    }

    // ---------- 11) Custom widget configuration ----------
    public static JSONObject widgetConfig(Context c, JSONObject j)
            throws Exception {
        SharedPreferences p = prefs(c);
        if (j != null) {
            SharedPreferences.Editor e = p.edit();
            for (String k : new String[]{"battery", "salah", "weather",
                    "tasks", "pc"})
                if (j.has(k)) e.putBoolean("widget_" + k, j.optBoolean(k));
            e.apply();
            try { KatWidgets.refreshAll(c); } catch (Throwable ignored) {}
        }
        JSONObject o = ok();
        for (String k : new String[]{"battery", "salah", "weather",
                "tasks", "pc"})
            o.put(k, p.getBoolean("widget_" + k, true));
        return o;
    }
    public static boolean widgetShow(Context c, String k) {
        return prefs(c).getBoolean("widget_" + k, true);
    }

    // ---------- 7) Routines actually firing ----------
    // Daily alarms: morning briefing 07:00, prayer pre-alerts handled
    // by V6 salah alarms + evaluate, sleep wind-down 23:00, coding is
    // manual/usage-triggered. All gated by Autonomy.evaluate.
    public static void scheduleRoutines(Context c) {
        try {
            if (Autonomy.routineEnabled(c, "morning"))
                V6.scheduleAt(c, V6.nextTime("07:00"),
                    "routine_morning", "", 6150);
            else V6.cancelAlarm(c, "routine_morning", "", 6150);
            if (Autonomy.routineEnabled(c, "sleep"))
                V6.scheduleAt(c, V6.nextTime("23:00"),
                    "routine_sleep", "", 6151);
            else V6.cancelAlarm(c, "routine_sleep", "", 6151);
        } catch (Exception ignored) {}
    }
    public static void onRoutineAlarm(Context c, String type) {
        try {
            if (type.equals("routine_morning")) {
                JSONObject r = Autonomy.evaluate(c, "charging");
                if (!r.optString("decision").startsWith("blocked")
                        && !r.optString("decision").equals("routine_off")) {
                    JSONObject b = briefing(c);
                    V6.notify(c, "Morning briefing",
                        b.optString("summary"), false);
                    MessageQueue.enqueue(c,
                        "[auto] Morning briefing: " + b.optString("summary"),
                        null, "routine_morning");
                }
            } else if (type.equals("routine_sleep")) {
                JSONObject r = Autonomy.evaluate(c, "late_night");
                if (r.optString("decision").equals("notify")
                        || r.optString("decision").equals("suggest"))
                    V6.notify(c, "Catherine",
                        "It is late, Marc. Wind down when you can — "
                        + "tomorrow's first prayer and tasks are ready.",
                        false);
            } else if (type.equals("focus_end")) {
                restoreFocus(c);
                V6.notify(c, "Focus session complete",
                    "Settings restored. Well done, Marc.", false);
            } else if (type.equals("clip_expire")) {
                // Clear PC clipboard if reachable; honest either way.
                JSONObject r = V5.pcRunSafe(c,
                    "Set-Clipboard -Value ''; 'cleared'");
                prefs(c).edit().remove("clip_share_expires").apply();
                Autonomy.record(c, "clipboard_share_expire",
                    r.optBoolean("ok") ? "pc_cleared" : "pc_unreachable");
            }
        } catch (Exception ignored) {}
        scheduleRoutines(c);
    }

    // ---------- 12) System-wide search ----------
    static volatile List<JSONObject> appCache = null;
    static volatile long appCacheAt = 0;
    static volatile List<JSONObject> fileCache = null;
    static volatile long fileCacheAt = 0;

    static List<JSONObject> apps(Context c) {
        if (appCache != null
                && System.currentTimeMillis() - appCacheAt < 5 * 60000L)
            return appCache;
        List<JSONObject> out = new ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> infos = pm.queryIntentActivities(main, 0);
            Set<String> seen = new HashSet<>();
            for (ResolveInfo ri : infos) {
                String pkg = ri.activityInfo.packageName;
                if (!seen.add(pkg)) continue;
                out.add(new JSONObject().put("kind", "app")
                    .put("title", ri.loadLabel(pm).toString())
                    .put("subtitle", pkg).put("package", pkg));
            }
        } catch (Exception ignored) {}
        appCache = out; appCacheAt = System.currentTimeMillis();
        return out;
    }
    static List<JSONObject> files(Context c) {
        if (fileCache != null
                && System.currentTimeMillis() - fileCacheAt < 2 * 60000L)
            return fileCache;
        List<JSONObject> out = new ArrayList<>();
        // MediaStore first: fast, permission-aware.
        try {
            Uri uri = MediaStore.Files.getContentUri("external");
            String[] proj = {MediaStore.Files.FileColumns.DISPLAY_NAME,
                MediaStore.Files.FileColumns.DATA,
                MediaStore.Files.FileColumns.MIME_TYPE,
                MediaStore.Files.FileColumns.SIZE};
            try (Cursor cur = c.getContentResolver().query(uri, proj,
                    null, null, MediaStore.Files.FileColumns.DATE_MODIFIED
                        + " DESC")) {
                if (cur != null) {
                    int cap = 6000;
                    while (cur.moveToNext() && out.size() < cap) {
                        String name = cur.getString(0);
                        String path = cur.getString(1);
                        if (name == null || path == null) continue;
                        out.add(new JSONObject().put("kind", "file")
                            .put("title", name).put("subtitle", path)
                            .put("path", path)
                            .put("mime", cur.getString(2) == null
                                ? "" : cur.getString(2))
                            .put("size", cur.getLong(3)));
                    }
                }
            }
        } catch (Exception ignored) {}
        // Filesystem walk of common folders for non-media files.
        try {
            File root = Environment.getExternalStorageDirectory();
            String[] dirs = {"Download", "Documents", "DCIM", "Pictures",
                "Music", "Movies"};
            for (String d : dirs)
                walk(new File(root, d), out, 0);
        } catch (Exception ignored) {}
        // Dedupe by path.
        Map<String, JSONObject> byPath = new LinkedHashMap<>();
        for (JSONObject o : out) byPath.put(o.optString("path"), o);
        List<JSONObject> deduped = new ArrayList<>(byPath.values());
        fileCache = deduped; fileCacheAt = System.currentTimeMillis();
        return deduped;
    }
    static void walk(File dir, List<JSONObject> out, int depth) {
        if (depth > 3 || out.size() > 9000 || dir == null || !dir.exists())
            return;
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            if (out.size() > 9000) return;
            if (f.isDirectory()) {
                if (!f.getName().startsWith(".")) walk(f, out, depth + 1);
            } else {
                try {
                    out.add(new JSONObject().put("kind", "file")
                        .put("title", f.getName())
                        .put("subtitle", f.getAbsolutePath())
                        .put("path", f.getAbsolutePath())
                        .put("mime", KatFileProvider.mimeForName(f.getName()))
                            .put("size", f.length()));
                } catch (Exception ignored) {}
            }
        }
    }
    public static final String[][] ACTIONS = {
        {"message", "Message Catherine"}, {"vault", "Vault"},
        {"briefing", "Morning briefing"}, {"outbox", "Catherine Outbox"},
        {"focus", "Focus session"}, {"notes", "Notes"},
        {"expense", "Add expense"}, {"salah", "Salah times"},
        {"weather", "Weather"}, {"usage", "App usage"},
        {"habits", "Habits"}, {"clipboard", "Clipboard history"},
        {"clipshare", "Share clipboard to PC"}, {"files", "Files"},
        {"battery", "Battery history"}, {"digest", "Notification digest"},
        {"insights", "Monthly insights"}, {"timeline", "Personal timeline"},
        {"dashboard", "Customise dashboard"},
        {"widgets", "Widget settings"}, {"phone", "Phone controls"},
        {"pc", "PC controls"}, {"today", "Today and tasks"},
        {"activity", "Activity"}, {"autonomy", "Autonomy and routines"},
        {"settings", "Settings and permissions"},
        {"privacy", "Privacy Pause"}, {"speak", "Speak, Catherine"},
        {"torch", "Torch"}, {"search", "System search"},
        {"checkins", "Proactive check-ins"},
        {"followups", "Follow-ups"}, {"voicenotes", "Voice notes"},
        {"clipuniversal", "Universal clipboard"},
        {"shelf", "File shelf"}, {"pcthumb", "PC screen thumbnail"},
        {"handoff", "Handoff note to PC"},
        {"medicine", "Medicine adherence"},
        {"expensecapture", "Expense auto-capture"},
        {"digestapps", "Digest app picker"}};
    static int score(String title, String q) {
        String t = title.toLowerCase();
        if (t.equals(q)) return 100;
        if (t.startsWith(q)) return 80;
        for (String w : t.split("[^a-z0-9]+"))
            if (w.startsWith(q)) return 60;
        if (t.contains(q)) return 40;
        return 0;
    }
    // Grouped results + autocomplete suggestions.
    public static JSONObject search(Context c, String query)
            throws Exception {
        String q = query == null ? "" : query.toLowerCase().trim();
        Map<String, List<JSONObject>> groups = new LinkedHashMap<>();
        List<String> suggestions = new ArrayList<>();
        if (q.isEmpty()) {
            // Recent searches as suggestions.
            String recent = prefs(c).getString("recent_searches", "");
            if (!recent.isEmpty())
                for (String s : recent.split("\n")) suggestions.add(s);
            return ok().put("query", q).put("groups", new JSONObject())
                .put("suggestions", new JSONArray(suggestions))
                .put("note", "Type to search apps, files, notes, tasks, "
                    + "expenses, activity and actions.");
        }
        // Actions / settings.
        for (String[] a : ACTIONS) {
            int sc = score(a[1], q);
            if (sc > 0) addResult(groups, "Actions", new JSONObject()
                .put("kind", "action").put("title", a[1])
                .put("subtitle", "KatBridge").put("action", a[0])
                .put("score", sc + 5));
        }
        for (JSONObject o : apps(c)) {
            int sc = score(o.optString("title"), q);
            if (sc > 0) addResult(groups, "Apps",
                new JSONObject(o.toString()).put("score", sc));
        }
        for (JSONObject o : files(c)) {
            int sc = score(o.optString("title"), q);
            if (sc > 0) addResult(groups, "Files",
                new JSONObject(o.toString()).put("score", sc));
        }
        JSONArray notes = V6.loadArray(V6.notesFile(c));
        for (int i = 0; i < notes.length(); i++) {
            JSONObject n = notes.optJSONObject(i);
            if (n == null) continue;
            int sc = score(n.optString("text"), q);
            if (sc > 0) addResult(groups, "Notes", new JSONObject()
                .put("kind", "note").put("title", n.optString("text"))
                .put("subtitle", "Note").put("action", "notes")
                .put("score", sc));
        }
        JSONArray tasks = Autonomy.loadTasks(c);
        for (int i = 0; i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t == null) continue;
            int sc = score(t.optString("title"), q);
            if (sc > 0) addResult(groups, "Tasks", new JSONObject()
                .put("kind", "task").put("title", t.optString("title"))
                .put("subtitle", t.optBoolean("done") ? "Done" : "Open")
                .put("action", "today").put("score", sc));
        }
        JSONArray ex = V6.loadArray(V6.expensesFile(c));
        for (int i = 0; i < ex.length(); i++) {
            JSONObject e = ex.optJSONObject(i);
            if (e == null) continue;
            String title = "₹" + e.optDouble("amount") + " "
                + e.optString("note");
            int sc = score(title, q);
            if (sc > 0) addResult(groups, "Expenses", new JSONObject()
                .put("kind", "expense").put("title", title)
                .put("subtitle", e.optString("date"))
                .put("action", "expense").put("score", sc));
        }
        // Reminders (configured life reminders as searchable items).
        String[][] reminders = {{"Salah reminder", "salah"},
            {"Water reminder", "today"}, {"Medicine reminder", "today"},
            {"DND schedule", "today"}, {"Usage limits", "usage"}};
        for (String[] r : reminders) {
            int sc = score(r[0], q);
            if (sc > 0) addResult(groups, "Reminders", new JSONObject()
                .put("kind", "reminder").put("title", r[0])
                .put("subtitle", "Reminder").put("action", r[1])
                .put("score", sc));
        }
        JSONObject groupsJson = new JSONObject();
        int total = 0;
        for (Map.Entry<String, List<JSONObject>> e : groups.entrySet()) {
            List<JSONObject> list = e.getValue();
            list.sort((a, b) -> Integer.compare(
                b.optInt("score"), a.optInt("score")));
            JSONArray arr = new JSONArray();
            for (int i = 0; i < Math.min(20, list.size()); i++) {
                arr.put(list.get(i));
                String title = list.get(i).optString("title");
                if (suggestions.size() < 8
                        && title.toLowerCase().startsWith(q)
                        && !suggestions.contains(title))
                    suggestions.add(title);
            }
            total += list.size();
            groupsJson.put(e.getKey(), arr);
        }
        return ok().put("query", q).put("total", total)
            .put("groups", groupsJson)
            .put("suggestions", new JSONArray(suggestions));
    }
    static void addResult(Map<String, List<JSONObject>> groups,
            String group, JSONObject item) {
        groups.computeIfAbsent(group, k -> new ArrayList<>()).add(item);
    }
    public static void rememberSearch(Context c, String q) {
        if (q == null || q.trim().isEmpty()) return;
        String recent = prefs(c).getString("recent_searches", "");
        List<String> list = new ArrayList<>();
        list.add(q.trim());
        if (!recent.isEmpty())
            for (String s : recent.split("\n"))
                if (!s.equalsIgnoreCase(q.trim()) && list.size() < 8)
                    list.add(s);
        prefs(c).edit().putString("recent_searches",
            String.join("\n", list)).apply();
    }
}
