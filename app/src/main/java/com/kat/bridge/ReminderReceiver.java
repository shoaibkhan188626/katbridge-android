package com.kat.bridge;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

// v4.12: fires KatBridge Life reminders (water / Salah / medicine /
// DND schedule / usage-limit check) scheduled by V6.scheduleAll().
public class ReminderReceiver extends BroadcastReceiver {
    public void onReceive(Context c, Intent i) {
        String type = i.getStringExtra("type");
        String extra = i.getStringExtra("extra");
        if (type == null) return;
        // Usage check does network-free but potentially slow stats work.
        final PendingResult pr = goAsync();
        new Thread(() -> {
            try { V6.onReminder(c.getApplicationContext(), type, extra); }
            catch (Exception ignored) {}
            finally { pr.finish(); }
        }).start();
    }
}
