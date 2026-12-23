package com.kat.bridge;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayDeque;

// Keeps the last 50 notifications in memory for GET /notifications.
public class KatNotificationListener extends NotificationListenerService {
    public static volatile KatNotificationListener instance;
    static final ArrayDeque<JSONObject> recent = new ArrayDeque<>();

    public void onListenerConnected() {
        instance = this;
        try {
            StatusBarNotification[] active = getActiveNotifications();
            if (active != null) for (StatusBarNotification sbn : active) store(sbn);
        } catch (Exception ignored) {}
    }
    public void onListenerDisconnected() { instance = null; }
    public void onNotificationPosted(StatusBarNotification sbn) {
        store(sbn);
        // v4.11: optional mirror to PC as a Windows toast (opt-in).
        try {
            android.os.Bundle ex = sbn.getNotification().extras;
            V5.onNotification(this, sbn.getPackageName(),
                str(ex, Notification.EXTRA_TITLE),
                str(ex, Notification.EXTRA_TEXT));
            // v5.6: opt-in expense auto-capture (confirm before saving).
            V9.onNotification(this, sbn.getPackageName(),
                str(ex, Notification.EXTRA_TITLE),
                str(ex, Notification.EXTRA_TEXT) + " "
                    + str(ex, Notification.EXTRA_BIG_TEXT));
        } catch (Exception ignored) {}
    }

    static synchronized void store(StatusBarNotification sbn) {
        try {
            Notification n = sbn.getNotification();
            Bundle ex = n.extras;
            JSONObject o = new JSONObject()
                .put("key", sbn.getKey())
                .put("replyable", replyAction(n) != null)
                .put("package", sbn.getPackageName())
                .put("title", str(ex, Notification.EXTRA_TITLE))
                .put("text", str(ex, Notification.EXTRA_TEXT))
                .put("bigText", str(ex, Notification.EXTRA_BIG_TEXT))
                .put("subText", str(ex, Notification.EXTRA_SUB_TEXT))
                .put("time", sbn.getPostTime())
                .put("ongoing", sbn.isOngoing());
            recent.addFirst(o);
            while (recent.size() > 50) recent.removeLast();
        } catch (Exception ignored) {}
    }
    static String str(Bundle ex, String key) {
        if (ex == null) return "";
        CharSequence cs = ex.getCharSequence(key);
        return cs != null ? cs.toString() : "";
    }
    public static JSONObject list() throws Exception {
        if (instance == null)
            return new JSONObject().put("ok", false)
                .put("error", "notification access off — enable it from the Notification access row in the app");
        JSONArray arr = new JSONArray();
        synchronized (KatNotificationListener.class) {
            for (JSONObject o : recent) arr.put(o);
        }
        return new JSONObject().put("ok", true).put("count", arr.length()).put("notifications", arr);
    }
    // First action carrying a RemoteInput = inline reply (WhatsApp etc.).
    static Notification.Action replyAction(Notification n) {
        if (n == null || n.actions == null) return null;
        for (Notification.Action a : n.actions) {
            if (a.getRemoteInputs() != null && a.getRemoteInputs().length > 0)
                return a;
        }
        return null;
    }
    // POST /notifications/reply {key? | package?, title?, text}
    // Finds the live notification, fills its RemoteInput and fires the
    // action's PendingIntent — same path as typing in the shade.
    public static JSONObject reply(JSONObject json) throws Exception {
        if (instance == null)
            return new JSONObject().put("ok", false)
                .put("error", "notification access off — enable it from the Notification access row in the app");
        String text = json.optString("text");
        if (text.isEmpty())
            return new JSONObject().put("ok", false).put("error", "give text to reply with");
        String key = json.optString("key");
        String pkg = json.optString("package");
        String title = json.optString("title");
        StatusBarNotification[] active = instance.getActiveNotifications();
        if (active == null || active.length == 0)
            return new JSONObject().put("ok", false)
                .put("error", "no active notifications to reply to");
        StatusBarNotification match = null;
        for (StatusBarNotification sbn : active) {
            if (!key.isEmpty() && key.equals(sbn.getKey())) { match = sbn; break; }
        }
        if (match == null && (!pkg.isEmpty() || !title.isEmpty())) {
            long newest = -1;
            for (StatusBarNotification sbn : active) {
                if (!pkg.isEmpty() && !pkg.equals(sbn.getPackageName())) continue;
                if (!title.isEmpty()) {
                    String t = str(sbn.getNotification().extras, Notification.EXTRA_TITLE);
                    if (!t.toLowerCase().contains(title.toLowerCase())) continue;
                }
                if (replyAction(sbn.getNotification()) == null) continue;
                if (sbn.getPostTime() > newest) { newest = sbn.getPostTime(); match = sbn; }
            }
        }
        if (match == null)
            return new JSONObject().put("ok", false).put("error",
                "no matching live notification with a reply action — "
                + "GET /notifications shows keys and replyable flags; "
                + "the notification must still be in the shade");
        Notification.Action action = replyAction(match.getNotification());
        if (action == null)
            return new JSONObject().put("ok", false).put("error",
                "that notification has no inline-reply action");
        RemoteInput[] inputs = action.getRemoteInputs();
        Intent fill = new Intent();
        Bundle results = new Bundle();
        for (RemoteInput ri : inputs) results.putCharSequence(ri.getResultKey(), text);
        RemoteInput.addResultsToIntent(inputs, fill, results);
        try {
            action.actionIntent.send(instance, 0, fill);
        } catch (PendingIntent.CanceledException e) {
            return new JSONObject().put("ok", false)
                .put("error", "reply PendingIntent was cancelled: " + e.getMessage());
        }
        return new JSONObject().put("ok", true)
            .put("package", match.getPackageName())
            .put("title", str(match.getNotification().extras, Notification.EXTRA_TITLE))
            .put("key", match.getKey())
            .put("replied", text);
    }
    public static JSONObject clear() throws Exception {
        if (instance == null)
            return new JSONObject().put("ok", false).put("error", "notification access off");
        instance.cancelAllNotifications();
        synchronized (KatNotificationListener.class) { recent.clear(); }
        return new JSONObject().put("ok", true);
    }
}
