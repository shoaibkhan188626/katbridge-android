package com.kat.bridge;
import android.content.*;
import android.os.Build;

// v4.13: notification-tap route for auto-start. When Android 12+
// blocks the background foreground-service start, AutoStart posts a
// notification; tapping it (or its Start action) lands here and the
// user-initiated start is allowed.
public class AutoStartReceiver extends BroadcastReceiver {
    public static final String ACTION_START = "com.kat.bridge.AUTOSTART_START";

    public void onReceive(Context c, Intent i) {
        if (!ACTION_START.equals(i.getAction())) return;
        if (BridgeService.running) return;
        AutoStart.setManualStop(c, false);
        try {
            Intent s = new Intent(c, BridgeService.class);
            s.putExtra("autostart_source", "notification-tap");
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
            AutoStart.audit(c, "autostart_started source=notification-tap");
            KatToast.showOverlay(c, "KatBridge started 💚");
        } catch (Throwable e) {
            AutoStart.audit(c, "autostart_tap_failed " + e);
            // Last resort: open the app, which auto-starts the bridge.
            try {
                Intent open = new Intent(c, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(open);
            } catch (Exception ignored) {}
        }
    }
}
