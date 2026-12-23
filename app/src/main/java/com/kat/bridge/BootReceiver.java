package com.kat.bridge;
import android.content.*;
import android.os.Build;
public class BootReceiver extends BroadcastReceiver {
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        // BOOT_COMPLETED is exempt from Android 12+ background FGS-start
        // restrictions; QUICKBOOT_POWERON covers some OEM fast-boot paths,
        // MY_PACKAGE_REPLACED restarts us after an update install.
        if (Intent.ACTION_BOOT_COMPLETED.equals(a)
                || "android.intent.action.QUICKBOOT_POWERON".equals(a)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            // Refresh widgets immediately (v4.7): after an OTA install
            // the widget host can be left showing its white loading
            // placeholder if the service restart below is blocked.
            try { KatWidgets.refreshAll(c); } catch (Throwable ignored) {}
            // v4.12: re-arm Life reminders even if service start is blocked.
            try { V6.scheduleAll(c); } catch (Throwable ignored) {}
            // v4.13: arm Tailscale auto-start (callback + persisted jobs).
            // If Tailscale is already up at boot (always-on VPN), the
            // service start below covers it; if it connects later, the
            // monitor starts the bridge then.
            try { AutoStart.ensureMonitor(c); } catch (Throwable ignored) {}
            // v4.19: a deliberate Stop survives boot/update too.
            if (AutoStart.isManualStop(c)) return;
            try {
                Intent s = new Intent(c, BridgeService.class);
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s); else c.startService(s);
            } catch (Exception ignored) {
                // e.g. ForegroundServiceStartNotAllowedException for
                // MY_PACKAGE_REPLACED on some Android versions — opening
                // the app starts the service instead. Never crash here.
            }
        }
    }
}
