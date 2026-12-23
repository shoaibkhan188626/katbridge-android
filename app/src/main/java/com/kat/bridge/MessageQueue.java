package com.kat.bridge;
import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

// v4.8: on-phone queue for messages Shoaib types in the floating
// composer. Catherine's VM polls GET /messages/pending?peek=1 over
// Tailscale (phone is reachable from VM; no phone->VM route needed),
// wakes in the main chat, then POST /messages/ack {ids} clears them.
// Plain GET /messages/pending returns and clears (drain). Persisted
// to filesDir so messages survive service/app restarts. Audit lines
// record counts only, never message text.
public class MessageQueue {
    static final String FILE = "messages_queue.json";
    static final int MAX_QUEUED = 50;
    static final int MAX_TEXT = 4000;
    static final int MAX_READ_ALOUD_TEXT = 12000;
    static final int MAX_SCREEN = 1200;

    static File file(Context c) { return new File(c.getFilesDir(), FILE); }

    static synchronized JSONArray load(Context c) {
        try {
            File f = file(c);
            if (!f.exists()) return new JSONArray();
            byte[] buf = new byte[(int) Math.min(f.length(), 1024 * 1024)];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0)
                    off += n;
                return new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
            }
        } catch (Exception e) { return new JSONArray(); }
    }

    static synchronized boolean save(Context c, JSONArray q) {
        // Atomic replace: write temp, fsync-ish flush, rename over.
        try {
            File tmp = new File(c.getFilesDir(), FILE + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(q.toString().getBytes(StandardCharsets.UTF_8));
                out.flush();
                try { out.getFD().sync(); } catch (Exception ignored) {}
            }
            if (tmp.renameTo(file(c))) return true;
            // rename can fail on some FS if target exists: fallback copy
            try (FileOutputStream out = new FileOutputStream(file(c))) {
                out.write(q.toString().getBytes(StandardCharsets.UTF_8));
            }
            tmp.delete();
            return true;
        } catch (Exception e) { return false; }
    }
    // v4.19: make room without ever dropping an unacknowledged user
    // message or copied read-aloud text. Oldest expendable events
    // (avatar_tap/speak_request) go first. Returns false if the queue
    // is full of protected text-bearing items.
    static boolean makeRoom(JSONArray q, boolean incomingIsUserMessage) {
        while (q.length() >= MAX_QUEUED) {
            int drop = -1;
            for (int i = 0; i < q.length(); i++) {
                JSONObject m = q.optJSONObject(i);
                String type = m == null ? "" : m.optString("type");
                if (m == null || (!"message".equals(type)
                        && !"read_aloud_request".equals(type))) {
                    drop = i; break;
                }
            }
            if (drop < 0) return false; // full of user messages: keep them
            q.remove(drop);
        }
        return true;
    }

    static String cap(String s, int max) {
        if (s == null) return "";
        s = s.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }

    // Enqueue one message. ctx may carry foregroundPackage /
    // foregroundLabel / screenText captured at composer-open time.
    public static synchronized JSONObject enqueue(Context c, String text,
            JSONObject ctx, String source) throws Exception {
        text = cap(text, MAX_TEXT);
        if (text.isEmpty())
            return new JSONObject().put("ok", false).put("error", "empty message");
        JSONObject m = new JSONObject();
        m.put("id", UUID.randomUUID().toString());
        m.put("type", "message");
        m.put("text", text);
        m.put("ts", System.currentTimeMillis());
        m.put("source", source == null ? "floating" : source);
        if (ctx != null) {
            m.put("foregroundPackage", cap(ctx.optString("foregroundPackage"), 200));
            m.put("foregroundLabel", cap(ctx.optString("foregroundLabel"), 100));
            m.put("screenText", cap(ctx.optString("screenText"), MAX_SCREEN));
            if (ctx.has("screenContextNote"))
                m.put("screenContextNote", cap(ctx.optString("screenContextNote"), 200));
        }
        JSONArray q = load(c);
        if (!makeRoom(q, true))
            return new JSONObject().put("ok", false)
                .put("error", "queue_full")
                .put("queued", q.length());
        q.put(m);
        if (!save(c, q))
            return new JSONObject().put("ok", false)
                .put("error", "save_failed");
        V8.outboxRecord(c, m);
        return new JSONObject().put("ok", true)
            .put("id", m.getString("id")).put("queued", q.length());
    }

    // Clipboard read-aloud (v5.7): exact copied Muse text for
    // Catherine to speak in her fresh real voice. This is not a user
    // chat message and must never be answered with robot/canned TTS.
    // The hook should consume type=read_aloud_request, generate fresh
    // Catherine voice for text, play it on the phone, then ack the id.
    public static synchronized JSONObject enqueueReadAloud(Context c,
            String text, JSONObject ctx) throws Exception {
        return enqueueReadAloud(c, text, ctx, "ishita");
    }

    public static synchronized JSONObject enqueueReadAloud(Context c,
            String text, JSONObject ctx, String voiceMode)
            throws Exception {
        String original = text == null ? "" : text.trim();
        if (original.isEmpty())
            return new JSONObject().put("ok", false)
                .put("error", "empty_message");
        boolean truncated = original.length() > MAX_READ_ALOUD_TEXT;
        String queuedText = truncated
            ? original.substring(0, MAX_READ_ALOUD_TEXT) : original;

        JSONObject m = new JSONObject();
        m.put("id", UUID.randomUUID().toString());
        m.put("type", "read_aloud_request");
        m.put("text", queuedText);
        m.put("ts", System.currentTimeMillis());
        m.put("source", "clipboard");
        m.put("voiceMode", voiceMode == null ? "ishita" : voiceMode);
        m.put("voice", "catherine".equals(voiceMode)
            ? "catherine_fresh"
            : "instant".equals(voiceMode) ? "instant_hindi"
            : "ishita_sarvam");
        m.put("truncated", truncated);
        m.put("originalCharacters", original.length());
        if (ctx != null) {
            m.put("foregroundPackage",
                cap(ctx.optString("foregroundPackage"), 200));
            m.put("foregroundLabel",
                cap(ctx.optString("foregroundLabel"), 100));
            // Deliberately empty for clipboard read-aloud; no unrelated
            // screen text rides along with the copied message.
            m.put("screenText", "");
        }

        JSONArray q = load(c);
        if (!makeRoom(q, true))
            return new JSONObject().put("ok", false)
                .put("error", "queue_full")
                .put("queued", q.length());
        q.put(m);
        if (!save(c, q))
            return new JSONObject().put("ok", false)
                .put("error", "save_failed");
        return new JSONObject().put("ok", true)
            .put("id", m.getString("id"))
            .put("type", "read_aloud_request")
            .put("queued", q.length())
            .put("characters", queuedText.length())
            .put("originalCharacters", original.length())
            .put("truncated", truncated);
    }

    // Speak events (avatar_tap / speak_request): no text — Catherine
    // composes a fresh line from the screen context and replies by
    // voice. Same queue, same hook, same ack flow.
    public static synchronized JSONObject enqueueEvent(Context c, String type,
            JSONObject ctx) throws Exception {
        JSONObject m = new JSONObject();
        m.put("id", UUID.randomUUID().toString());
        m.put("type", type == null ? "speak_request" : type);
        m.put("text", "");
        m.put("ts", System.currentTimeMillis());
        m.put("source", "floating");
        if (ctx != null) {
            m.put("foregroundPackage", cap(ctx.optString("foregroundPackage"), 200));
            m.put("foregroundLabel", cap(ctx.optString("foregroundLabel"), 100));
            m.put("screenText", cap(ctx.optString("screenText"), MAX_SCREEN));
            if (ctx.has("screenContextNote"))
                m.put("screenContextNote", cap(ctx.optString("screenContextNote"), 200));
        }
        JSONArray q = load(c);
        // Events are expendable: coalesce/drop rather than evict text.
        if (!makeRoom(q, false))
            return new JSONObject().put("ok", false)
                .put("error", "queue_full").put("dropped", "event");
        q.put(m);
        if (!save(c, q))
            return new JSONObject().put("ok", false)
                .put("error", "save_failed");
        return new JSONObject().put("ok", true)
            .put("id", m.getString("id")).put("type", m.getString("type"))
            .put("queued", q.length());
    }

    public static synchronized int count(Context c) { return load(c).length(); }

    // peek=true: return without clearing. peek=false: drain.
    public static synchronized JSONObject pending(Context c, boolean peek)
            throws Exception {
        JSONArray q = load(c);
        JSONObject o = new JSONObject().put("ok", true)
            .put("count", q.length()).put("messages", q).put("peek", peek);
        if (!peek && q.length() > 0) save(c, new JSONArray());
        return o;
    }

    // Remove exactly the acked ids (hook acks after delivering).
    public static synchronized JSONObject ack(Context c, JSONArray ids)
            throws Exception {
        JSONArray q = load(c);
        JSONArray keep = new JSONArray();
        int removed = 0;
        for (int i = 0; i < q.length(); i++) {
            JSONObject m = q.optJSONObject(i);
            boolean acked = false;
            if (m != null && ids != null)
                for (int j = 0; j < ids.length(); j++)
                    if (m.optString("id").equals(ids.optString(j))) {
                        acked = true; break;
                    }
            if (acked) removed++;
            else if (m != null) keep.put(m);
        }
        save(c, keep);
        V8.outboxAck(c, ids);
        return new JSONObject().put("ok", true)
            .put("removed", removed).put("remaining", keep.length());
    }
}
