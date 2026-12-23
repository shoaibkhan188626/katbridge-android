package com.kat.bridge;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.VibrationEffect;
import android.os.Vibrator;
import org.json.JSONObject;

// Fires for POST /alarm/exact: loud notification + vibration pattern,
// plus optional TTS line. Also tries the find-my-phone ring so it is
// heard even on silent (alarm stream).
public class AlarmReceiver extends BroadcastReceiver {
    public void onReceive(Context c, Intent i) {
        String label = i.getStringExtra("label");
        if (label == null) label = "KatBridge alarm";
        String speak = i.getStringExtra("speak");
        try {
            NotificationManager nm =
                (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            nm.createNotificationChannel(new NotificationChannel(
                "katbridge_alarm", "KatBridge alarms",
                NotificationManager.IMPORTANCE_HIGH));
            Notification n = new Notification.Builder(c, "katbridge_alarm")
                .setContentTitle(label)
                .setContentText("KatBridge exact alarm")
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setCategory(Notification.CATEGORY_ALARM)
                .setAutoCancel(true)
                .build();
            nm.notify((int) (System.currentTimeMillis() % 100000), n);
        } catch (Exception ignored) {}
        try {
            Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(VibrationEffect.createWaveform(
                new long[]{0, 700, 300, 700, 300, 700}, -1));
        } catch (Exception ignored) {}
        // Ring for 60s on the alarm stream; POST /ring/stop silences it.
        new Thread(() -> {
            try { V3.ring(c, new JSONObject().put("seconds", 60)); }
            catch (Exception ignored) {}
            if (speak != null && !speak.isEmpty()) {
                try { Thread.sleep(1500); } catch (Exception ignored) {}
                try { V3.speak(c, new JSONObject().put("text", speak)); }
                catch (Exception ignored) {}
            }
        }).start();
    }
}
