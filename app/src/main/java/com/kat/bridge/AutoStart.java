package com.kat.bridge;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.net.*;
import android.os.*;
import java.io.*;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.List;

// v4.13: auto-start the bridge when Tailscale connects, even if the
// bridge service was off (user request 2026-12-21).
//
// How detection works, in layers (no single Android API covers all):
//  1. NetworkCallback for TRANSPORT_VPN, registered from KatApp
//     (Application.onCreate) — fires the moment a VPN comes up while
//     our process is alive for any reason (accessibility service,
//     notification listener, widget, recent UI), even if BridgeService
//     itself is stopped.
//  2. A persisted JobScheduler job whose required network is a VPN —
//     survives process death and reboot; Android wakes us when a VPN
//     network appears. After it fires it is re-armed only once the VPN
//     is gone again (else it would re-fire immediately in a loop).
//  3. A persisted 15-minute periodic job (Android minimum) that
//     re-arms layer 2 when the VPN is down and catches any missed
//     connect while the VPN is up.
// A VPN coming up is not enough: we verify a 100.64.0.0/10 address
// (Tailscale's range) before starting, retrying briefly because the
// interface address can lag the callback by a second or two. Another
// VPN app connecting therefore never starts the bridge.
//
// HONEST ANDROID LIMITS:
//  - If the user force-stops KatBridge (Settings > Force stop), no
//    callback, job or receiver runs until they open the app once.
//    Nothing a normal app can do about that.
//  - Android 12+ restricts starting a foreground service from the
//    background. Exemptions that can apply here: SYSTEM_ALERT_WINDOW
//    granted (Android 15+: only with a visible overlay), battery
//    optimization off for KatBridge, app recently visible. We try the
//    direct start first; if Android refuses
//    (ForegroundServiceStartNotAllowedException) we post a
//    high-priority notification — one tap on it starts the bridge
//    (notification tap is an allowed route). We never claim the
//    bridge auto-started when it did not.
//  - OEM battery killers (Vivo/Funtouch) can still delay jobs;
//    "unrestricted battery" + autostart permission help.
public class AutoStart {
    static final String PREFS = "kat_autostart";
    static final String KEY_ENABLED = "enabled";
    static final String KEY_LAST_NOTIFY = "last_notify_ms";
    static final String KEY_LAST_START = "last_start_ms";
    static final String KEY_MANUAL_STOP = "manual_stop";
    static final int JOB_VPN_WAIT = 41301;
    static final int JOB_PERIODIC = 41302;
    static final int NOTIFY_ID = 41303;
    static final long NOTIFY_COOLDOWN_MS = 30 * 60 * 1000L;

    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static volatile boolean callbackRegistered = false;
    static volatile long lastAttemptMs = 0;

    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, true); // default ON
    }

    // v4.16: user tapped Stop (notification/app). Auto-start must
    // not resurrect the bridge minutes later; cleared on Tailscale
    // disconnect (next connect auto-starts again) or manual start.
    public static void setManualStop(Context c, boolean stopped) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_MANUAL_STOP, stopped).apply();
    }
    public static boolean isManualStop(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_MANUAL_STOP, false);
    }

    public static void setEnabled(Context c, boolean on) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ENABLED, on).apply();
        if (on) {
            ensureMonitor(c);
            // If Tailscale is already up, start right away.
            maybeStart(c, "toggle-on");
        } else {
            cancelJobs(c);
            unregisterCallback(c);
        }
    }

    // Idempotent; safe to call from Application, boot, service start,
    // MainActivity. Arms every detection layer that is not armed yet.
    public static void ensureMonitor(Context c) {
        if (!isEnabled(c)) return;
        registerCallback(c);
        schedulePeriodic(c);
        if (TailscaleHelper.tailscaleIp(c) == null) scheduleVpnWait(c);
    }

    // ---- layer 1: NetworkCallback (process alive) ----
    static ConnectivityManager.NetworkCallback callback;
    static synchronized void registerCallback(Context c) {
        if (callbackRegistered) return;
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            NetworkRequest req = new NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build();
            final Context app = c.getApplicationContext();
            callback = new ConnectivityManager.NetworkCallback() {
                public void onAvailable(Network n) {
                    maybeStart(app, "vpn-callback");
                }
                public void onCapabilitiesChanged(Network n,
                        NetworkCapabilities caps) {
                    maybeStart(app, "vpn-callback");
                }
                public void onLinkPropertiesChanged(Network n,
                        LinkProperties lp) {
                    // The 100.x address can appear here before it is
                    // visible via NetworkInterface enumeration.
                    if (lp != null) {
                        for (LinkAddress la : lp.getLinkAddresses()) {
                            InetAddress a = la.getAddress();
                            if (a instanceof Inet4Address) {
                                byte[] x = a.getAddress();
                                int f = x[0] & 0xff, s = x[1] & 0xff;
                                if (f == 100 && s >= 64 && s <= 127) {
                                    maybeStart(app, "vpn-linkprops");
                                    return;
                                }
                            }
                        }
                    }
                }
                public void onLost(Network n) {
                    setManualStop(app, false); // next connect may auto-start
                    // VPN gone: re-arm the persisted wait job for the
                    // next connect (covers process death meanwhile).
                    MAIN.postDelayed(() -> {
                        if (isEnabled(app)
                                && TailscaleHelper.tailscaleIp(c) == null)
                            scheduleVpnWait(app);
                    }, 2000);
                }
            };
            cm.registerNetworkCallback(req, callback);
            callbackRegistered = true;
        } catch (Exception ignored) {}
    }
    static synchronized void unregisterCallback(Context c) {
        if (!callbackRegistered || callback == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager)
                    c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(callback);
        } catch (Exception ignored) {}
        callbackRegistered = false;
        callback = null;
    }

    // ---- layers 2+3: persisted jobs (process dead / reboot) ----
    static NetworkRequest vpnRequest() {
        return new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build();
    }
    static void scheduleVpnWait(Context c) {
        try {
            JobScheduler js = (JobScheduler)
                    c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            for (JobInfo j : js.getAllPendingJobs())
                if (j.getId() == JOB_VPN_WAIT) return; // already armed
            JobInfo.Builder b = new JobInfo.Builder(JOB_VPN_WAIT,
                    new ComponentName(c, AutoStartJobService.class))
                    .setRequiredNetwork(vpnRequest())
                    .setPersisted(true);
            if (Build.VERSION.SDK_INT >= 31) b.setExpedited(true);
            if (js.schedule(b.build()) == JobScheduler.RESULT_FAILURE
                    && Build.VERSION.SDK_INT >= 31) {
                // Expedited quota exhausted: plain job still wakes us.
                js.schedule(new JobInfo.Builder(JOB_VPN_WAIT,
                        new ComponentName(c, AutoStartJobService.class))
                        .setRequiredNetwork(vpnRequest())
                        .setPersisted(true).build());
            }
        } catch (Exception ignored) {}
    }
    static void schedulePeriodic(Context c) {
        try {
            JobScheduler js = (JobScheduler)
                    c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            for (JobInfo j : js.getAllPendingJobs())
                if (j.getId() == JOB_PERIODIC) return;
            js.schedule(new JobInfo.Builder(JOB_PERIODIC,
                    new ComponentName(c, AutoStartJobService.class))
                    .setPeriodic(15 * 60 * 1000L) // Android minimum
                    .setPersisted(true)
                    .build());
        } catch (Exception ignored) {}
    }
    static void cancelJobs(Context c) {
        try {
            JobScheduler js = (JobScheduler)
                    c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) { js.cancel(JOB_VPN_WAIT); js.cancel(JOB_PERIODIC); }
        } catch (Exception ignored) {}
    }

    // Called by AutoStartJobService. Returns true if the bridge is (or
    // is being) started / nothing more to do right now.
    static void onJob(Context c, int jobId) {
        if (!isEnabled(c)) { cancelJobs(c); return; }
        registerCallback(c);
        String ip = TailscaleHelper.tailscaleIp(c);
        if (ip != null) {
            if (!isManualStop(c))
                maybeStart(c, jobId == JOB_VPN_WAIT ? "vpn-job" : "periodic-job");
            // Do NOT re-arm the wait job while the VPN is up: it would
            // fire again immediately. onLost / the periodic job re-arms
            // it once Tailscale disconnects.
        } else {
            scheduleVpnWait(c);
        }
        schedulePeriodic(c);
    }

    // ---- the start itself ----
    // Verify Tailscale (100.64/10) with brief retries, then start.
    public static void maybeStart(Context c, String source) {
        if (!isEnabled(c) || BridgeService.running || isManualStop(c)) return;
        long now = System.currentTimeMillis();
        synchronized (AutoStart.class) {
            if (now - lastAttemptMs < 5000) return; // debounce bursts
            lastAttemptMs = now;
        }
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            String ip = null;
            for (int i = 0; i < 6 && ip == null; i++) {
                ip = TailscaleHelper.tailscaleIp(app);
                if (ip == null) {
                    try { Thread.sleep(700); }
                    catch (InterruptedException e) { return; }
                }
            }
            if (ip == null) return; // some other VPN, or not up yet
            if (BridgeService.running || !isEnabled(app)) return;
            startBridge(app, source, ip);
        }).start();
    }

    static boolean startBridge(Context c, String source, String ip) {
        try {
            Intent s = new Intent(c, BridgeService.class);
            s.putExtra("autostart_source", source);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
            else c.startService(s);
            c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putLong(KEY_LAST_START, System.currentTimeMillis())
                    .apply();
            audit(c, "autostart_started source=" + source + " ip=" + ip);
            MAIN.post(() -> KatToast.showOverlay(c,
                    "Tailscale connected — KatBridge auto-started 💚"));
            return true;
        } catch (Throwable e) {
            // Android 12+ background FGS restriction (or OEM block):
            // honest fallback — one tap on the notification starts it.
            audit(c, "autostart_blocked source=" + source + " " + e);
            notifyTapToStart(c, ip);
            return false;
        }
    }

    // Notification-tap route: tapping (or the Start action) sends a
    // broadcast to AutoStartReceiver, which starts the service — a
    // user-initiated route Android allows from the background.
    static void notifyTapToStart(Context c, String ip) {
        long now = System.currentTimeMillis();
        SharedPreferences p = c.getSharedPreferences(PREFS,
                Context.MODE_PRIVATE);
        if (now - p.getLong(KEY_LAST_NOTIFY, 0) < NOTIFY_COOLDOWN_MS)
            return; // don't nag every periodic check
        p.edit().putLong(KEY_LAST_NOTIFY, now).apply();
        try {
            NotificationManager nm = (NotificationManager)
                    c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            nm.createNotificationChannel(new NotificationChannel(
                    "kat_autostart", "KatBridge auto-start",
                    NotificationManager.IMPORTANCE_HIGH));
            Intent tap = new Intent(c, AutoStartReceiver.class)
                    .setAction(AutoStartReceiver.ACTION_START);
            PendingIntent pi = PendingIntent.getBroadcast(c, 41303, tap,
                    PendingIntent.FLAG_UPDATE_CURRENT
                            | PendingIntent.FLAG_IMMUTABLE);
            Notification n = new Notification.Builder(c, "kat_autostart")
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setContentTitle("Tailscale is connected 💚")
                    .setContentText("Android blocked the auto-start — "
                            + "tap to start KatBridge (" + ip + ")")
                    .setStyle(new Notification.BigTextStyle().bigText(
                            "Tailscale connected (" + ip + ") but Android "
                            + "would not let KatBridge start itself from "
                            + "the background. Tap to start it. Tip: "
                            + "unrestricted battery + \"Display over other "
                            + "apps\" usually let it start on its own."))
                    .setContentIntent(pi)
                    .addAction(new Notification.Action.Builder(null,
                            "Start KatBridge", pi).build())
                    .setAutoCancel(true)
                    .build();
            nm.notify(NOTIFY_ID, n);
        } catch (Exception ignored) {}
    }

    static void audit(Context c, String line) {
        try {
            File f = new File(c.getFilesDir(), "audit.log");
            FileWriter w = new FileWriter(f, true);
            w.write(System.currentTimeMillis() + " " + line + "\n");
            w.close();
        } catch (Exception ignored) {}
    }
}
