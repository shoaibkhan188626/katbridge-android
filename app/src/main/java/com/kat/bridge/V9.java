package com.kat.bridge;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.Telephony;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.regex.*;

// v5.6 feature pack backend: proactive check-ins, follow-up memory,
// voice notes, universal clipboard, file shelf, PC thumbnail, handoff,
// Salah-aware DND, medicine adherence, expense auto-capture, sleep
// coaching. English only. Everything autonomy/quiet-hours gated where
// it interrupts; destructive/external actions still confirm in UI.
public class V9 {
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("kat_v9", Context.MODE_PRIVATE);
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
    static JSONArray loadArr(Context c, String name) {
        try {
            File f = new File(c.getFilesDir(), name);
            if (!f.exists()) return new JSONArray();
            byte[] buf = new byte[(int) f.length()];
            try (FileInputStream in = new FileInputStream(f)) {
                int n = 0, r;
                while (n < buf.length && (r = in.read(buf, n, buf.length - n)) > 0) n += r;
                return new JSONArray(new String(buf, 0, n, StandardCharsets.UTF_8));
            }
        } catch (Exception e) { return new JSONArray(); }
    }
    static synchronized void saveArr(Context c, String name, JSONArray a)
            throws Exception {
        File tmp = new File(c.getFilesDir(), name + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(a.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!tmp.renameTo(new File(c.getFilesDir(), name)))
            throw new Exception("save failed: " + name);
    }

    // ---------- settings ----------
    public static JSONObject settings(Context c, JSONObject j) throws Exception {
        SharedPreferences p = prefs(c);
        if (j != null) {
            SharedPreferences.Editor e = p.edit();
            String[] bools = {"checkins_on", "sleep_coach_on", "salah_dnd_on",
                "expense_capture_on", "followups_on"};
            for (String k : bools)
                if (j.has(k)) e.putBoolean(k, j.optBoolean(k));
            if (j.has("salah_dnd_minutes"))
                e.putInt("salah_dnd_minutes",
                    Math.max(5, Math.min(60, j.optInt("salah_dnd_minutes", 15))));
            if (j.has("clip_expiry_min"))
                e.putInt("clip_expiry_min",
                    Math.max(5, Math.min(1440, j.optInt("clip_expiry_min", 60))));
            e.apply();
        }
        return ok()
            .put("checkins_on", p.getBoolean("checkins_on", true))
            .put("sleep_coach_on", p.getBoolean("sleep_coach_on", true))
            .put("salah_dnd_on", p.getBoolean("salah_dnd_on", false))
            .put("salah_dnd_minutes", p.getInt("salah_dnd_minutes", 15))
            .put("expense_capture_on", p.getBoolean("expense_capture_on", false))
            .put("followups_on", p.getBoolean("followups_on", true))
            .put("clip_expiry_min", p.getInt("clip_expiry_min", 60))
            .put("autonomyLevel", Autonomy.level(c))
            .put("inQuietHours", Autonomy.inQuietHours(c));
    }

    // ---------- 1) proactive check-ins + 11) sleep coaching ----------
    // Fired every 15 min by BridgeService widget refresher and on demand
    // via /checkins/run. Each trigger fires at most once per day, only
    // inside autonomy level + quiet hours + daily interruption cap.
    static boolean fireCheckin(Context c, String trigger, String cap,
            String title, String msg) {
        SharedPreferences p = prefs(c);
        String key = "checkin_" + trigger + "_" + today();
        if (p.getBoolean(key, false)) return false;
        String blocked = Autonomy.gate(c, cap, false);
        if (blocked != null) {
            Autonomy.record(c, "checkin:" + trigger, "blocked:" + blocked);
            return false;
        }
        p.edit().putBoolean(key, true).apply();
        try {
            MessageQueue.enqueue(c, "[check-in] " + msg, null, "checkin");
        } catch (Exception ignored) {}
        V6.notify(c, title, msg, false);
        Autonomy.record(c, "checkin:" + trigger, "notified");
        return true;
    }
    public static JSONObject periodicCheck(Context c) throws Exception {
        JSONObject out = ok();
        JSONArray fired = new JSONArray();
        SharedPreferences p = prefs(c);
        Calendar cal = Calendar.getInstance();
        int hour = cal.get(Calendar.HOUR_OF_DAY);
        int minute = cal.get(Calendar.MINUTE);
        // Follow-ups + Salah DND + clipboard expiry run regardless of
        // check-in toggle (they have their own toggles/gates).
        try { out.put("followupsDue", fireDueFollowups(c)); }
        catch (Exception e) { out.put("followupsError", e.getMessage()); }
        try { out.put("salahDnd", salahDndTick(c)); }
        catch (Exception e) { out.put("salahDndError", e.getMessage()); }
        try { expireClipboard(c); } catch (Exception ignored) {}
        if (!p.getBoolean("checkins_on", true)) {
            out.put("checkins", "off").put("fired", fired);
            return out;
        }
        // Usage limit crossed (V6 already notifies; here we queue a
        // Catherine check-in once per app per day).
        try {
            JSONObject u = V6.checkUsageLimits(c);
            JSONArray apps = u.optJSONArray("apps");
            if (apps != null) for (int i = 0; i < apps.length(); i++) {
                JSONObject a = apps.optJSONObject(i);
                if (a != null && a.optBoolean("over")) {
                    String msg = "You have crossed your " + a.optString("name")
                        + " limit today (" + a.optInt("usedMinutesToday")
                        + " of " + a.optInt("limitMinutes")
                        + " minutes). Want a focus session instead?";
                    if (fireCheckin(c, "usage_" + a.optString("package"),
                            "usage_nudges", "Catherine", msg))
                        fired.put("usage:" + a.optString("package"));
                }
            }
        } catch (Exception ignored) {}
        // Habit missed by evening (20:00+).
        if (hour >= 20) {
            try {
                JSONArray habits = V6.habits(c).optJSONArray("habits");
                List<String> missed = new ArrayList<>();
                if (habits != null) for (int i = 0; i < habits.length(); i++) {
                    JSONObject h = habits.optJSONObject(i);
                    if (h != null && !h.optBoolean("doneToday"))
                        missed.add(h.optString("habit").equals("namaz")
                            ? "prayer" : h.optString("habit"));
                }
                if (!missed.isEmpty()) {
                    String msg = "Evening check-in: " + String.join(", ", missed)
                        + " still open today. Small step now, or shall we "
                        + "call it a rest day?";
                    if (fireCheckin(c, "habit_missed", "reminders",
                            "Catherine", msg))
                        fired.put("habit_missed");
                }
            } catch (Exception ignored) {}
        }
        // Late night + sleep coaching.
        boolean late = hour >= 23 || hour < 2;
        if (late && (hour > 23 || minute >= 30 || hour < 2)) {
            String msg = "It is late, Marc. Tomorrow will thank you for "
                + "wrapping up soon. I will keep the morning briefing ready.";
            if (fireCheckin(c, "late_night", "reminders", "Catherine", msg))
                fired.put("late_night");
            if (p.getBoolean("sleep_coach_on", true)) {
                String smsg = "Sleep note: screens this late push sleep "
                    + "later. Dim the phone, finish this one thing, then "
                    + "bed — no lecture, just care.";
                if (fireCheckin(c, "sleep_coach", "reminders",
                        "Catherine", smsg))
                    fired.put("sleep_coach");
            }
        }
        out.put("fired", fired);
        return out;
    }
    public static JSONObject checkinsStatus(Context c) throws Exception {
        JSONObject o = settings(c, null);
        JSONArray recent = new JSONArray();
        JSONArray h = Autonomy.history(c);
        for (int i = 0; i < h.length() && recent.length() < 10; i++) {
            JSONObject e = h.optJSONObject(i);
            if (e != null && e.optString("action").startsWith("checkin:"))
                recent.put(e);
        }
        return o.put("recentCheckins", recent)
            .put("interruptionsToday", Autonomy.interruptionsToday(c));
    }

    // ---------- 2) follow-up memory ----------
    static final String FOLLOWUPS = "followups.json";
    public static JSONObject followups(Context c) throws Exception {
        return ok().put("followups", loadArr(c, FOLLOWUPS));
    }
    public static synchronized JSONObject addFollowup(Context c, JSONObject j)
            throws Exception {
        String title = j.optString("title").trim();
        if (title.isEmpty()) return err("title required");
        long due = j.optLong("dueMs", 0);
        if (due <= 0) {
            int days = Math.max(1, j.optInt("inDays", 1));
            Calendar cal = Calendar.getInstance();
            cal.add(Calendar.DAY_OF_YEAR, days);
            cal.set(Calendar.HOUR_OF_DAY, 10);
            cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0);
            due = cal.getTimeInMillis();
        }
        JSONObject f = new JSONObject()
            .put("id", UUID.randomUUID().toString())
            .put("title", title)
            .put("note", j.optString("note"))
            .put("dueMs", due)
            .put("createdMs", System.currentTimeMillis())
            .put("done", false).put("reminded", false);
        JSONArray a = loadArr(c, FOLLOWUPS);
        a.put(f);
        saveArr(c, FOLLOWUPS, a);
        return ok().put("followup", f);
    }
    public static synchronized JSONObject followupAction(Context c, JSONObject j)
            throws Exception {
        String id = j.optString("id"), action = j.optString("action");
        JSONArray a = loadArr(c, FOLLOWUPS), keep = new JSONArray();
        int changed = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject f = a.optJSONObject(i);
            if (f == null) continue;
            if (id.equals(f.optString("id"))) {
                changed++;
                if (action.equals("delete")) continue;
                if (action.equals("done")) f.put("done", true);
                if (action.equals("reopen")) {
                    f.put("done", false); f.put("reminded", false);
                }
                if (action.equals("snooze")) {
                    f.put("dueMs", System.currentTimeMillis() + 86400000L);
                    f.put("reminded", false);
                }
            }
            keep.put(f);
        }
        saveArr(c, FOLLOWUPS, keep);
        return ok().put("changed", changed).put("followups", keep);
    }
    static synchronized int fireDueFollowups(Context c) throws Exception {
        if (!prefs(c).getBoolean("followups_on", true)) return 0;
        JSONArray a = loadArr(c, FOLLOWUPS);
        long now = System.currentTimeMillis();
        int fired = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject f = a.optJSONObject(i);
            if (f == null || f.optBoolean("done") || f.optBoolean("reminded"))
                continue;
            if (f.optLong("dueMs") <= now) {
                String blocked = Autonomy.gate(c, "reminders", false);
                if (blocked != null) continue; // retry next tick
                f.put("reminded", true);
                String msg = "Follow-up: " + f.optString("title")
                    + (f.optString("note").isEmpty() ? ""
                        : " — " + f.optString("note"))
                    + ". How did it go?";
                try {
                    MessageQueue.enqueue(c, "[follow-up] " + msg, null,
                        "followup");
                } catch (Exception ignored) {}
                V6.notify(c, "Follow-up", msg, false);
                Autonomy.record(c, "followup:" + f.optString("title"),
                    "notified");
                fired++;
            }
        }
        if (fired > 0) saveArr(c, FOLLOWUPS, a);
        return fired;
    }

    // ---------- 3) voice notes ----------
    static File voiceDir(Context c) {
        File d = new File(c.getFilesDir(), "voicenotes");
        d.mkdirs();
        return d;
    }
    public static JSONObject voiceNotes(Context c) throws Exception {
        JSONArray arr = new JSONArray();
        File[] files = voiceDir(c).listFiles();
        if (files != null) {
            Arrays.sort(files, (x, y) ->
                Long.compare(y.lastModified(), x.lastModified()));
            for (File f : files) {
                if (!f.isFile()) continue;
                arr.put(new JSONObject()
                    .put("name", f.getName())
                    .put("path", f.getAbsolutePath())
                    .put("bytes", f.length())
                    .put("ts", f.lastModified())
                    .put("from", f.getName().startsWith("catherine-")
                        ? "catherine" : "you"));
            }
        }
        // Catherine's latest spoken reply, if present in Download.
        File dl = new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS), "kat-dynamic-voice.mp3");
        if (dl.exists())
            arr.put(new JSONObject().put("name", "Catherine (latest reply)")
                .put("path", dl.getAbsolutePath()).put("bytes", dl.length())
                .put("ts", dl.lastModified()).put("from", "catherine"));
        return ok().put("voiceNotes", arr).put("count", arr.length());
    }
    public static JSONObject voiceNoteQueue(Context c, JSONObject j)
            throws Exception {
        String name = j.optString("name");
        File f = new File(voiceDir(c), name);
        if (!f.exists()) return err("voice note not found");
        JSONObject r = MessageQueue.enqueue(c,
            "[voice note] " + f.getAbsolutePath() + " (" + f.length()
                + " bytes) — please listen and reply.",
            null, "voice_note");
        return ok().put("queued", r);
    }
    public static JSONObject voiceNoteDelete(Context c, JSONObject j)
            throws Exception {
        File f = new File(voiceDir(c), j.optString("name"));
        boolean deleted = f.exists() && f.delete();
        return ok().put("deleted", deleted);
    }

    // ---------- 4) universal clipboard (phone <-> PC, expiry) ----------
    static final String CLIPS = "universal_clips.json";
    static synchronized JSONArray clips(Context c) { return loadArr(c, CLIPS); }
    static synchronized void addClip(Context c, String text, String source)
            throws Exception {
        text = text == null ? "" : text.trim();
        if (text.isEmpty()) return;
        if (text.length() > 20000) text = text.substring(0, 20000);
        JSONArray a = clips(c), keep = new JSONArray();
        long now = System.currentTimeMillis();
        int expiryMin = prefs(c).getInt("clip_expiry_min", 60);
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            if (e.optLong("expiresMs") <= now) continue;
            if (text.equals(e.optString("text"))) continue;
            keep.put(e);
        }
        JSONArray out = new JSONArray();
        out.put(new JSONObject().put("id", UUID.randomUUID().toString())
            .put("text", text).put("source", source).put("ts", now)
            .put("expiresMs", now + expiryMin * 60000L));
        for (int i = 0; i < keep.length() && out.length() < 50; i++)
            out.put(keep.get(i));
        saveArr(c, CLIPS, out);
    }
    static synchronized void expireClipboard(Context c) throws Exception {
        JSONArray a = clips(c), keep = new JSONArray();
        long now = System.currentTimeMillis();
        boolean dropped = false;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            if (e.optLong("expiresMs") <= now) { dropped = true; continue; }
            keep.put(e);
        }
        if (dropped) saveArr(c, CLIPS, keep);
    }
    public static JSONObject universalClipboard(Context c, JSONObject j)
            throws Exception {
        String action = j == null ? "list" : j.optString("action", "list");
        switch (action) {
            case "capture_phone": {
                JSONObject clip = Controls.clipboardGet(c);
                String text = clip.optString("text");
                if (text.isEmpty())
                    return err("phone clipboard empty (open KatBridge "
                        + "after copying — Android foreground rule)");
                addClip(c, text, "phone");
                break;
            }
            case "add":
                addClip(c, j.optString("text"), j.optString("source", "phone"));
                break;
            case "pull_pc": {
                JSONObject r = V5.pcRunSafe(c, "Get-Clipboard -Raw");
                if (!r.optBoolean("ok")) return r;
                String text = r.optString("stdout")
                    .replaceAll("\\r?\\n$", "");
                if (text.trim().isEmpty()) return err("PC clipboard empty");
                addClip(c, text, "pc");
                break;
            }
            case "push_pc": {
                String text = j.optString("text");
                if (text.isEmpty()) {
                    JSONArray a = clips(c);
                    if (a.length() > 0)
                        text = a.optJSONObject(0).optString("text");
                }
                if (text.isEmpty()) return err("nothing to push");
                JSONObject r = V5.pcRunSafe(c,
                    "Set-Clipboard -Value " + V5.psQuote(text)
                        + "; 'set " + text.length() + " chars'");
                if (!r.optBoolean("ok")) return r;
                addClip(c, text, "phone");
                break;
            }
            case "apply_phone": {
                String text = j.optString("text");
                if (text.isEmpty()) return err("text required");
                Controls.clipboardSet(c, text);
                break;
            }
            case "clear":
                saveArr(c, CLIPS, new JSONArray());
                break;
            case "list": break;
            default: return err("unknown action " + action);
        }
        expireClipboard(c);
        return ok().put("clips", clips(c))
            .put("expiryMinutes", prefs(c).getInt("clip_expiry_min", 60));
    }

    // ---------- 5) file shelf (phone <-> PC) ----------
    static File shelfDir(Context c) {
        File d = new File(c.getExternalFilesDir(null), "KatBridgeShelf");
        if (d == null) d = new File(c.getFilesDir(), "shelf");
        d.mkdirs();
        return d;
    }
    static String safeName(String n) {
        return n.replaceAll("[^A-Za-z0-9._\\- ]", "_");
    }
    public static JSONObject shelfList(Context c) throws Exception {
        JSONArray phone = new JSONArray();
        File[] files = shelfDir(c).listFiles();
        if (files != null) for (File f : files)
            if (f.isFile()) phone.put(new JSONObject()
                .put("name", f.getName()).put("bytes", f.length())
                .put("ts", f.lastModified()));
        JSONObject out = ok().put("phone", phone)
            .put("phoneDir", shelfDir(c).getAbsolutePath());
        JSONObject r = V5.pcRunSafe(c,
            "$d=\"$env:USERPROFILE\\Desktop\\KatBridgeShelf\";"
            + "New-Item -ItemType Directory -Force $d > $null;"
            + "Get-ChildItem $d -File | ForEach-Object {"
            + " \"$($_.Name)|$($_.Length)\" }");
        if (r.optBoolean("ok")) {
            JSONArray pc = new JSONArray();
            for (String line : r.optString("stdout").split("\\r?\\n")) {
                int bar = line.lastIndexOf('|');
                if (bar <= 0) continue;
                long bytes = 0;
                try { bytes = Long.parseLong(line.substring(bar + 1).trim()); }
                catch (Exception ignored) {}
                pc.put(new JSONObject().put("name", line.substring(0, bar))
                    .put("bytes", bytes));
            }
            out.put("pc", pc).put("pcOnline", true);
        } else {
            out.put("pc", new JSONArray()).put("pcOnline", false)
                .put("pcError", r.optString("error"));
        }
        return out;
    }
    public static JSONObject shelfUpload(Context c, JSONObject j)
            throws Exception {
        String name = safeName(j.optString("name"));
        File src = new File(shelfDir(c), name);
        if (!src.exists()) return err("shelf file not found: " + name);
        if (src.length() > 8L * 1024 * 1024)
            return err("shelf upload caps at 8MB per file");
        String dirPs = "$d=\"$env:USERPROFILE\\Desktop\\KatBridgeShelf\";"
            + "New-Item -ItemType Directory -Force $d > $null;";
        JSONObject init = V5.pcRunSafe(c, dirPs
            + "[IO.File]::WriteAllBytes(\"$d\\" + name + "\",@()); 'ready'");
        if (!init.optBoolean("ok")) return init;
        byte[] all;
        try (FileInputStream in = new FileInputStream(src);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            all = bos.toByteArray();
        }
        for (int off = 0; off < all.length; off += 120000) {
            int len = Math.min(120000, all.length - off);
            String b64 = Base64.encodeToString(all, off, len, Base64.NO_WRAP);
            JSONObject r = V5.pcRunSafe(c, dirPs
                + "$fs=[IO.File]::Open(\"$d\\" + name
                + "\",[IO.FileMode]::Append);"
                + "$b=[Convert]::FromBase64String('" + b64 + "');"
                + "$fs.Write($b,0,$b.Length);$fs.Close(); 'chunk'");
            if (!r.optBoolean("ok"))
                return err("shelf upload failed at byte " + off);
        }
        return ok().put("name", name).put("bytes", all.length)
            .put("pcPath", "Desktop\\KatBridgeShelf\\" + name);
    }
    public static JSONObject shelfDownload(Context c, JSONObject j)
            throws Exception {
        String name = safeName(j.optString("name"));
        String pathPs = "\"$env:USERPROFILE\\Desktop\\KatBridgeShelf\\"
            + name + "\"";
        JSONObject meta = V5.pcRunSafe(c,
            "if(Test-Path " + pathPs + "){"
            + "[Convert]::ToBase64String([IO.File]::ReadAllBytes("
            + pathPs + ")).Length}else{'missing'}");
        if (!meta.optBoolean("ok")) return meta;
        String stdout = meta.optString("stdout").trim();
        if (stdout.equals("missing")) return err("not on PC shelf: " + name);
        int total;
        try { total = Integer.parseInt(stdout); }
        catch (Exception e) { return err("shelf download failed: " + stdout); }
        if (total > 12 * 1024 * 1024)
            return err("shelf download caps at ~8MB per file");
        StringBuilder b64 = new StringBuilder(total);
        for (int off = 0; off < total; off += 90000) {
            JSONObject part = V5.pcRunSafe(c,
                "$s=[Convert]::ToBase64String([IO.File]::ReadAllBytes("
                + pathPs + "));$s.Substring(" + off + ",[Math]::Min(90000,"
                + "$s.Length-" + off + "))");
            if (!part.optBoolean("ok"))
                return err("shelf download failed at " + off);
            b64.append(part.optString("stdout").trim());
        }
        byte[] bytes = Base64.decode(b64.toString(), Base64.DEFAULT);
        File out = new File(shelfDir(c), name);
        try (FileOutputStream fos = new FileOutputStream(out)) {
            fos.write(bytes);
        }
        return ok().put("name", name).put("bytes", bytes.length)
            .put("path", out.getAbsolutePath());
    }

    // ---------- 6) PC screen thumbnail ----------
    public static JSONObject pcThumbnail(Context c) throws Exception {
        String capture =
            "Add-Type -AssemblyName System.Windows.Forms,System.Drawing;"
            + "$b=[System.Windows.Forms.Screen]::PrimaryScreen.Bounds;"
            + "$bmp=New-Object System.Drawing.Bitmap $b.Width,$b.Height;"
            + "$g=[System.Drawing.Graphics]::FromImage($bmp);"
            + "$g.CopyFromScreen($b.Location,[System.Drawing.Point]::Empty,$b.Size);"
            + "$w=640;$h=[int]($b.Height*$w/$b.Width);"
            + "$small=New-Object System.Drawing.Bitmap $bmp,$w,$h;"
            + "$p=\"$env:TEMP\\kat-pc-thumb.jpg\";"
            + "$small.Save($p,[System.Drawing.Imaging.ImageFormat]::Jpeg);"
            + "$g.Dispose();$bmp.Dispose();$small.Dispose();"
            + "[Convert]::ToBase64String([IO.File]::ReadAllBytes($p))";
        JSONObject r = V5.pcRunSafe(c, capture);
        if (!r.optBoolean("ok"))
            return err("PC offline or screenshot failed: "
                + r.optString("error", r.optString("stderr")));
        String b64 = r.optString("stdout").trim();
        if (b64.isEmpty()) return err("PC returned an empty thumbnail");
        return ok().put("base64Jpeg", b64).put("width", 640)
            .put("ts", System.currentTimeMillis());
    }

    // ---------- 7) handoff notes phone -> PC ----------
    public static JSONObject handoff(Context c, JSONObject j) throws Exception {
        String text = j.optString("text").trim();
        if (text.isEmpty()) {
            JSONArray notes = V6.listNotes(c).optJSONArray("notes");
            if (notes != null && notes.length() > 0)
                text = notes.optJSONObject(0).optString("text");
        }
        if (text.isEmpty()) return err("nothing to hand off");
        String ps = "$p=\"$env:USERPROFILE\\Desktop\\KatBridgeHandoff.txt\";"
            + "Set-Content -Path $p -Value " + V5.psQuote(text)
            + " -Encoding UTF8;"
            + "Set-Clipboard -Value " + V5.psQuote(text) + ";"
            + "Start-Process notepad.exe $p; 'handed off'";
        JSONObject r = V5.pcRunSafe(c, ps);
        if (!r.optBoolean("ok")) return r;
        return ok().put("chars", text.length())
            .put("pcPath", "Desktop\\KatBridgeHandoff.txt")
            .put("note", "Saved on PC desktop, copied to PC clipboard, "
                + "opened in Notepad.");
    }

    // ---------- 8) Salah-aware DND ----------
    static JSONObject salahDndTick(Context c) throws Exception {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean("salah_dnd_on", false))
            return ok().put("enabled", false);
        int mins = p.getInt("salah_dnd_minutes", 15);
        JSONObject times = V6.salahTimes(c, new Date());
        long now = System.currentTimeMillis();
        String active = null;
        for (String n : new String[]{"fajr", "dhuhr", "asr", "maghrib", "isha"}) {
            long t = times.optLong(n + "Ms", 0);
            if (t > 0 && now >= t && now < t + mins * 60000L) active = n;
        }
        boolean weSet = p.getBoolean("salah_dnd_we_set", false);
        JSONObject dnd = V3.dndGet(c);
        if (active != null && !weSet) {
            if (!dnd.optBoolean("policyAccess"))
                return ok().put("enabled", true).put("active", active)
                    .put("error", "DND policy access not granted");
            if (!dnd.optBoolean("dndOn")) {
                V3.dndSet(c, new JSONObject().put("on", true));
                p.edit().putBoolean("salah_dnd_we_set", true)
                    .putString("salah_dnd_prayer", active).apply();
                Autonomy.record(c, "salah_dnd:" + active, "acted");
                return ok().put("enabled", true).put("active", active)
                    .put("action", "dnd_on");
            }
            return ok().put("enabled", true).put("active", active)
                .put("action", "already_on");
        }
        if (active == null && weSet) {
            V3.dndSet(c, new JSONObject().put("on", false));
            p.edit().putBoolean("salah_dnd_we_set", false).apply();
            Autonomy.record(c, "salah_dnd:restore", "acted");
            return ok().put("enabled", true).put("action", "restored");
        }
        return ok().put("enabled", true)
            .put("active", active == null ? JSONObject.NULL : active)
            .put("weSet", weSet);
    }
    public static JSONObject salahDndStatus(Context c) throws Exception {
        return salahDndTick(c)
            .put("minutes", prefs(c).getInt("salah_dnd_minutes", 15));
    }

    // ---------- 9) medicine adherence ----------
    static final String MED_LOG = "medicine_log.json";
    public static void medicineNotify(Context c, String label, String slot) {
        try {
            Intent taken = new Intent(c, ReminderReceiver.class)
                .putExtra("type", "med_taken").putExtra("extra", slot);
            Intent missed = new Intent(c, ReminderReceiver.class)
                .putExtra("type", "med_missed").putExtra("extra", slot);
            int base = 9200 + Math.abs(slot.hashCode() % 100);
            PendingIntent piTaken = PendingIntent.getBroadcast(c, base,
                taken, PendingIntent.FLAG_UPDATE_CURRENT
                    | PendingIntent.FLAG_IMMUTABLE);
            PendingIntent piMissed = PendingIntent.getBroadcast(c, base + 500,
                missed, PendingIntent.FLAG_UPDATE_CURRENT
                    | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, "katbridge")
                .setContentTitle("Medicine time")
                .setContentText(label + " — " + slot
                    + " — please give this dose.")
                .setStyle(new Notification.BigTextStyle().bigText(
                    label + " — " + slot + " — please give this dose. "
                    + "Tap Taken or Missed so the weekly report stays true."))
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setAutoCancel(true)
                .addAction(new Notification.Action.Builder(null, "Taken",
                    piTaken).build())
                .addAction(new Notification.Action.Builder(null, "Missed",
                    piMissed).build())
                .build();
            NotificationManager nm = (NotificationManager)
                c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(base, n);
            // Record the scheduled dose (no response yet).
            recordMedicine(c, slot, "scheduled");
        } catch (Exception ignored) {}
    }
    public static synchronized void recordMedicine(Context c, String slot,
            String outcome) {
        try {
            JSONArray a = loadArr(c, MED_LOG);
            // One entry per dose slot per day; outcome upgrades it.
            String day = today();
            boolean found = false;
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.optJSONObject(i);
                if (e != null && day.equals(e.optString("date"))
                        && slot.equals(e.optString("slot"))) {
                    if (!outcome.equals("scheduled"))
                        e.put("outcome", outcome)
                         .put("respondedMs", System.currentTimeMillis());
                    found = true;
                }
            }
            if (!found)
                a.put(new JSONObject().put("date", day).put("slot", slot)
                    .put("outcome", outcome)
                    .put("ts", System.currentTimeMillis()));
            while (a.length() > 500) a.remove(0);
            saveArr(c, MED_LOG, a);
        } catch (Exception ignored) {}
    }
    public static JSONObject medicineReport(Context c) throws Exception {
        JSONArray a = loadArr(c, MED_LOG);
        long weekAgo = System.currentTimeMillis() - 7L * 86400000L;
        int taken = 0, missed = 0, noResponse = 0;
        JSONArray entries = new JSONArray();
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null || e.optLong("ts") < weekAgo) continue;
            entries.put(e);
            switch (e.optString("outcome")) {
                case "taken": taken++; break;
                case "missed": missed++; break;
                default: noResponse++; break;
            }
        }
        int total = taken + missed + noResponse;
        SharedPreferences life = c.getSharedPreferences("kat_v6",
            Context.MODE_PRIVATE);
        return ok().put("days", 7)
            .put("label", life.getString("med_label", "Father's medicine"))
            .put("times", life.getString("med_times", "08:00,14:00,21:00"))
            .put("enabled", life.getBoolean("med_on", false))
            .put("taken", taken).put("missed", missed)
            .put("noResponse", noResponse).put("totalDoses", total)
            .put("adherencePercent", total == 0 ? JSONObject.NULL
                : Math.round(100f * taken / total))
            .put("entries", entries);
    }

    // ---------- 10) expense auto-capture (opt-in, confirm first) ----------
    static final String EXP_PENDING = "expense_pending.json";
    static final Pattern AMOUNT = Pattern.compile(
        "(?:₹|Rs\\.?|INR)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
        Pattern.CASE_INSENSITIVE);
    static final Pattern AMOUNT2 = Pattern.compile(
        "([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*(?:₹|Rs\\.?|INR)",
        Pattern.CASE_INSENSITIVE);
    static boolean looksLikeSpend(String text) {
        String t = text.toLowerCase(Locale.US);
        return t.contains("debited") || t.contains("spent")
            || t.contains("paid") || t.contains("upi")
            || t.contains("purchase") || t.contains("withdrawn")
            || t.contains("payment of") || t.contains("txn");
    }
    static Double parseAmount(String text) {
        Matcher m = AMOUNT.matcher(text);
        if (!m.find()) {
            m = AMOUNT2.matcher(text);
            if (!m.find()) return null;
        }
        try {
            return Double.parseDouble(m.group(1).replace(",", ""));
        } catch (Exception e) { return null; }
    }
    // Called by KatNotificationListener for every posted notification.
    public static synchronized void onNotification(Context c, String pkg,
            String title, String text) {
        try {
            if (!prefs(c).getBoolean("expense_capture_on", false)) return;
            String all = (title == null ? "" : title) + " "
                + (text == null ? "" : text);
            if (!looksLikeSpend(all)) return;
            Double amount = parseAmount(all);
            if (amount == null || amount <= 0 || amount > 1000000) return;
            addExpenseCandidate(c, amount, all.trim(), pkg, "notification");
        } catch (Exception ignored) {}
    }
    static synchronized void addExpenseCandidate(Context c, double amount,
            String raw, String sourceApp, String source) throws Exception {
        JSONArray a = loadArr(c, EXP_PENDING);
        String fp = amount + "|" + raw.hashCode();
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e != null && fp.equals(e.optString("fingerprint"))) return;
        }
        a.put(new JSONObject().put("id", UUID.randomUUID().toString())
            .put("amount", amount)
            .put("raw", raw.length() > 300 ? raw.substring(0, 300) : raw)
            .put("sourceApp", sourceApp).put("source", source)
            .put("fingerprint", fp).put("ts", System.currentTimeMillis())
            .put("status", "pending"));
        while (a.length() > 100) a.remove(0);
        saveArr(c, EXP_PENDING, a);
        V6.notify(c, "Expense detected",
            "₹" + amount + " looks like a spend. Open KatBridge to "
            + "confirm before it is saved.", false);
    }
    public static JSONObject expensePending(Context c) throws Exception {
        return ok().put("enabled",
                prefs(c).getBoolean("expense_capture_on", false))
            .put("pending", loadArr(c, EXP_PENDING));
    }
    public static synchronized JSONObject expenseCandidateAction(Context c,
            JSONObject j) throws Exception {
        String id = j.optString("id"), action = j.optString("action");
        JSONArray a = loadArr(c, EXP_PENDING), keep = new JSONArray();
        JSONObject saved = null;
        for (int i = 0; i < a.length(); i++) {
            JSONObject e = a.optJSONObject(i);
            if (e == null) continue;
            if (id.equals(e.optString("id"))) {
                if (action.equals("confirm")) {
                    String note = j.optString("note");
                    if (note.isEmpty())
                        note = "Auto-captured: " + e.optString("raw");
                    if (note.length() > 120) note = note.substring(0, 120);
                    saved = V6.addExpense(c, e.optDouble("amount"), note);
                    continue;
                }
                if (action.equals("dismiss")) continue;
            }
            keep.put(e);
        }
        saveArr(c, EXP_PENDING, keep);
        JSONObject out = ok().put("pending", keep);
        if (saved != null) out.put("saved", saved);
        return out;
    }
    // Scan recent bank SMS (READ_SMS already granted for SMS features).
    public static JSONObject expenseScanSms(Context c) throws Exception {
        if (!prefs(c).getBoolean("expense_capture_on", false))
            return err("expense auto-capture is off (opt-in)");
        int found = 0;
        Cursor cur = null;
        try {
            cur = c.getContentResolver().query(
                Telephony.Sms.Inbox.CONTENT_URI,
                new String[]{"address", "body", "date"},
                "date > ?", new String[]{String.valueOf(
                    System.currentTimeMillis() - 7L * 86400000L)},
                "date DESC");
            if (cur != null) {
                int scanned = 0;
                while (cur.moveToNext() && scanned < 200) {
                    scanned++;
                    String body = cur.getString(1);
                    if (body == null || !looksLikeSpend(body)) continue;
                    Double amount = parseAmount(body);
                    if (amount == null || amount <= 0) continue;
                    int before = loadArr(c, EXP_PENDING).length();
                    addExpenseCandidate(c, amount, body.trim(),
                        cur.getString(0), "sms");
                    if (loadArr(c, EXP_PENDING).length() > before) found++;
                }
            }
        } catch (SecurityException e) {
            return err("SMS permission not granted");
        } finally { if (cur != null) cur.close(); }
        return ok().put("newCandidates", found)
            .put("pending", loadArr(c, EXP_PENDING));
    }
}
