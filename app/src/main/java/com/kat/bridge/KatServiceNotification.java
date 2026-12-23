package com.kat.bridge;
import android.app.*;
import android.content.*;
import android.graphics.drawable.Icon;
import android.os.BatteryManager;
import org.json.JSONObject;

// v4.16: the persistent foreground-service notification, properly
// utilised (user request 2026-12-22, after seeing Tailscale's
// notification with its Disconnect action): live status instead of a
// static "is running" line, plus action buttons.
//  - Tap            -> open KatBridge
//  - Speak 💚       -> Catherine fresh voice line (DynamicVoice)
//  - Torch on/off   -> flashlight toggle, label shows state
//  - Stop           -> stop bridge + suppress Tailscale auto-start
//                      until next Tailscale reconnect / manual start
// Collapsed: battery · Tailscale IP:port. Expanded (BigText):
// bridge/Tailscale, battery, next Salah, cached Nanded weather.
// Refreshed every 5 min by BridgeService and on battery change;
// weather is read from the V6 cache only — building a notification
// never touches the network.
public class KatServiceNotification {
    public static final String ACTION_STOP = "com.kat.bridge.NOTIF_STOP";
    public static final String ACTION_SPEAK = "com.kat.bridge.NOTIF_SPEAK";
    public static final String ACTION_TORCH = "com.kat.bridge.NOTIF_TORCH";
    static final int VIOLET = Shadcn.PRIMARY; // shadcn primary / Prism violet

    static PendingIntent actionIntent(Context c, String action, int req) {
        Intent i = new Intent(c, KatWidgetActionReceiver.class)
                .setAction(action);
        return PendingIntent.getBroadcast(c, req, i,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);
    }

    public static Notification build(Context c, long startedAtMs) {
        String ip = null;
        try { ip = TailscaleHelper.tailscaleIp(c); } catch (Throwable ignored) {}
        int pct = -1; boolean charging = false;
        try {
            Intent bat = c.registerReceiver(null,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                if (level >= 0 && scale > 0) pct = level * 100 / scale;
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (Throwable ignored) {}

        boolean paused = PrivacyPause.isPaused(c);
        // v5.1 simplified: status title + ONE line (next prayer, else
        // battery). No IP, weather, emoji clutter or instructions.
        String title = paused
                ? "KatBridge \u00b7 Privacy paused"
                : ip != null
                ? "KatBridge \u00b7 Connected"
                : TailscaleHelper.unverifiedVpnIp(c) != null
                ? "KatBridge \u00b7 Local only"
                : "KatBridge \u00b7 Tailscale off";
        String text = null;
        try {
            JSONObject cd = V7.salahCountdown(c);
            long mins = cd.optLong("inMinutes", -1);
            if (mins >= 0)
                text = "Next prayer: " + cd.optString("next") + " "
                    + cd.optString("at") + " ("
                    + (mins >= 60 ? (mins / 60) + "h " + (mins % 60) + "m"
                                  : mins + "m") + " left)";
        } catch (Throwable ignored) {}
        if (text == null)
            text = pct >= 0
                ? "Battery " + pct + "%" + (charging ? " \u00b7 charging" : "")
                : "Bridge running";
        if (paused) text = PrivacyPause.label(c);

        Intent open = new Intent(c, MainActivity.class)
                .putExtra("tab", 0)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent openPi = PendingIntent.getActivity(c, 41600, open,
                PendingIntent.FLAG_UPDATE_CURRENT
                        | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(c, "katbridge")
                .setContentTitle(title)
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setColor(VIOLET)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(c,
                                android.R.drawable.ic_btn_speak_now),
                        "Speak",
                        actionIntent(c, ACTION_SPEAK, 41601)).build())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(c,
                                android.R.drawable.btn_star),
                        Controls.torchOn ? "Torch off" : "Torch on",
                        actionIntent(c, ACTION_TORCH, 41602)).build())
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(c,
                                android.R.drawable.ic_menu_close_clear_cancel),
                        "Stop",
                        actionIntent(c, ACTION_STOP, 41603)).build());
        if (startedAtMs > 0) {
            b.setWhen(startedAtMs);
            b.setUsesChronometer(true); // live uptime in the shade
        }
        return b.build();
    }
}
