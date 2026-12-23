package com.kat.bridge;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.AudioAttributes;
import android.media.Image;
import android.media.ImageReader;
import android.media.MediaPlayer;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.content.pm.ServiceInfo;
import android.os.*;
import android.widget.Toast;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;

public class BridgeService extends Service {
    public static final int PORT = 8789;
    public static volatile boolean running = false;
    public static volatile boolean listening = false;
    public static volatile long lastRemoteAtMs = 0;
    // v5.1 binding: NEVER all interfaces. Two sockets only:
    //  - loopbackSocket on 127.0.0.1 (token required per request)
    //  - tailscaleSocket on the verified Tailscale address only,
    //    opened/closed by the monitor as Tailscale comes and goes.
    // When another VPN replaces Tailscale, the Tailscale address
    // disappears, the socket closes, and the bridge is remotely
    // unreachable — exactly as it should be.
    ServerSocket loopbackSocket;
    volatile ServerSocket tailscaleSocket;
    public static volatile String boundTailscaleIp = null;
    public static volatile boolean remoteListening = false;
    Thread acceptThread;
    Thread monitorThread;
    ExecutorService pool = Executors.newCachedThreadPool();
    Handler main = new Handler(Looper.getMainLooper());
    // In-app audio playback (v1.2): VIEW intents didn't play on the Vivo,
    // so the service owns a MediaPlayer and plays files itself.
    MediaPlayer player;
    String playingPath;
    // v5.8.0: sequential play queue for chunked TTS (Sarvam Ishita):
    // first chunk plays immediately, later chunks queue behind it.
    final java.util.ArrayDeque<String> playQueue = new java.util.ArrayDeque<>();
    PowerManager.WakeLock wakeLock;
    // Screenshot (v2.0.2, battery): consent granted from MainActivity and
    // ONLY the MediaProjection is held. No VirtualDisplay/ImageReader is
    // kept open between captures, so no frames flow and Android does not
    // show a constant "sharing screen" session. Each /screenshot creates
    // the display, grabs one frame, and releases it immediately.
    static volatile MediaProjection projection;
    public static boolean hasProjection() { return projection != null; }
    // v4.16 rich persistent notification (KatServiceNotification):
    // live battery/Tailscale/Salah/weather + Speak/Torch/Stop actions.
    static volatile BridgeService instance;
    volatile long startedAtMs = 0;
    Notification serviceNotification() {
        return KatServiceNotification.build(this, startedAtMs);
    }
    public static void refreshNotification(Context c) {
        BridgeService svc = instance;
        if (svc == null || !running) return;
        try {
            NotificationManager nm = (NotificationManager)
                c.getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.notify(1, svc.serviceNotification());
        } catch (Throwable ignored) {}
    }
    final Runnable notifRefresher = new Runnable() {
        public void run() {
            refreshNotification(BridgeService.this);
            main.postDelayed(this, 5 * 60 * 1000L);
        }
    };
    int lastNotifPct = -2; boolean lastNotifCharging = false;
    boolean lowBatteryFired = false;
    final BroadcastReceiver routineReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            String a = i.getAction();
            if (Intent.ACTION_POWER_CONNECTED.equals(a)) {
                lowBatteryFired = false;
                Autonomy.onEvent(c, "charging");
            } else if (Intent.ACTION_BATTERY_LOW.equals(a)) {
                Autonomy.onEvent(c, "low_battery");
            }
        }
    };
    final BroadcastReceiver batteryReceiver = new BroadcastReceiver() {
        public void onReceive(Context c, Intent i) {
            int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            int pct = (level >= 0 && scale > 0) ? level * 100 / scale : -1;
            boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                || status == BatteryManager.BATTERY_STATUS_FULL;
            if (pct != lastNotifPct || charging != lastNotifCharging) {
                lastNotifPct = pct; lastNotifCharging = charging;
                refreshNotification(c);
            }
            // Low-battery routine trigger on the <=20% crossing.
            if (pct >= 0 && pct <= 20 && !charging && !lowBatteryFired) {
                lowBatteryFired = true;
                Autonomy.onEvent(c, "low_battery");
            } else if (pct > 25 || charging) {
                lowBatteryFired = false;
            }
        }
    };
    // Switch the running FGS type. Normal state is dataSync ONLY (the
    // 2.0.1 launch-crash fix); mediaProjection is added only while a
    // screenshot capture is actually in progress, then removed again.
    void setFgsType(boolean withProjection) {
        if (Build.VERSION.SDK_INT < 29) return;
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
        if (withProjection) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
        try { startForeground(1, serviceNotification(), type); }
        catch (Exception e) { audit("fgs_type_change_failed projection=" + withProjection + " " + e); }
    }
    // v3 camera: same promote/demote pattern as screenshot. Android 14+
    // requires the camera FGS type for background camera access; the
    // type is held only for the capture, then removed again.
    void setFgsTypeCamera(boolean withCamera) {
        if (Build.VERSION.SDK_INT < 29) return;
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
        if (withCamera && Build.VERSION.SDK_INT >= 30)
            type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        try { startForeground(1, serviceNotification(), type); }
        catch (Exception e) { audit("fgs_camera_type_failed camera=" + withCamera + " " + e); }
    }
    // v3 geofence: best-effort 60s poll of last-known location (no Play
    // services). Only does work when a home point is configured.
    // v4.2: widgets refresh every 15 min while the service runs
    // (Android clamps the system widget period to 30 min).
    final Runnable widgetRefresher = new Runnable() {
        public void run() {
            KatWidgets.refreshAll(BridgeService.this);
            // v5.6: proactive check-ins / follow-ups / Salah DND tick.
            new Thread(() -> {
                try { V9.periodicCheck(BridgeService.this); }
                catch (Throwable ignored) {}
            }).start();
            main.postDelayed(this, 15 * 60 * 1000L);
        }
    };
    void startWidgetRefresh() {
        main.removeCallbacks(widgetRefresher);
        main.postDelayed(widgetRefresher, 15 * 60 * 1000L);
    }
    Thread geofenceThread;
    void startGeofencePoll() {
        if (geofenceThread != null && geofenceThread.isAlive()) return;
        geofenceThread = new Thread(() -> {
            while (running) {
                try {
                    V5.locationLogPoll(this);
                    String event = V3.geofencePoll(this);
                    if (event != null) {
                        audit("geofence_" + event);
                        notifyUser("entered".equals(event)
                                ? "Welcome home" : "Left home",
                            "KatBridge geofence: " + event + " home area");
                    }
                    Thread.sleep(60000);
                } catch (InterruptedException e) {
                    return;
                } catch (Exception ignored) {}
            }
        });
        geofenceThread.setDaemon(true);
        geofenceThread.start();
    }

    public IBinder onBind(Intent i) { return null; }

    public void onCreate() {
        super.onCreate();
        CrashLog.install(this);
        NotificationChannel ch = new NotificationChannel("katbridge", "KatBridge", NotificationManager.IMPORTANCE_LOW);
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        instance = this;
        startedAtMs = System.currentTimeMillis();
        Notification n = serviceNotification();
        // Explicit dataSync ONLY. The manifest also declares mediaProjection
        // (needed for the later screenshot promotion), but the 2-arg
        // startForeground() makes Android 14+ start the FGS with ALL
        // manifest types — mediaProjection without user consent throws
        // SecurityException and kills the app on launch (the 2.0 crash).
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(1, n);
            }
        } catch (Exception e) {
            audit("start_foreground_failed " + e);
            try { startForeground(1, n); } catch (Exception ignored) {}
        }
        startServer();
        // v4.3 OTA: if a pushed update has landed, delete its APK from
        // Download and show "Updated to vX" once.
        UpdateManager.checkAfterUpdate(this);
        startGeofencePoll();
        // v4.11: battery alerts + call alerts (both opt-in toggles).
        V5.registerBatteryAlerts(getApplicationContext());
        V5.registerCallAlerts(getApplicationContext());
        // v4.12 Life pack: charging reaction + reminder alarms.
        V6.registerCharging(getApplicationContext());
        V6.scheduleAll(getApplicationContext());
        try { V8.scheduleRoutines(getApplicationContext()); } catch (Throwable ignored) {}
        // v4.2: Catherine's floating avatar survives app close via this
        // foreground service; restore her if she was switched on.
        // v4.13: keep the Tailscale auto-start monitor armed.
        try { AutoStart.ensureMonitor(getApplicationContext()); } catch (Throwable ignored) {}
        FloatingAvatar.restoreIfEnabled(this);
        // v5.7: offer Read aloud after a copy inside Muse. The
        // listener only notices the change; clipboard text is read
        // later by the focused capture activity after Shoaib taps.
        ClipboardReadAloud.register(getApplicationContext());
        startWidgetRefresh();
        // v4.16: keep the persistent notification's status live.
        main.postDelayed(notifRefresher, 5 * 60 * 1000L);
        try { registerReceiver(batteryReceiver,
            new IntentFilter(Intent.ACTION_BATTERY_CHANGED)); }
        catch (Throwable ignored) {}
        // v5.1 routine event listeners: charging + low battery fire
        // Autonomy.onEvent, which applies level/quiet-hours/cap gates.
        try {
            IntentFilter rf = new IntentFilter();
            rf.addAction(Intent.ACTION_POWER_CONNECTED);
            rf.addAction(Intent.ACTION_POWER_DISCONNECTED);
            rf.addAction(Intent.ACTION_BATTERY_LOW);
            registerReceiver(routineReceiver, rf);
        } catch (Throwable ignored) {}
        BridgeToken.getOrCreate(this);
    }
    public int onStartCommand(Intent i, int flags, int startId) {
        if (!running) startServer();
        // Screenshot consent arrived from MainActivity. Promote the FGS to
        // include mediaProjection BEFORE obtaining the projection (Android
        // 14 requirement), store ONLY the projection, then demote straight
        // back to dataSync. No VirtualDisplay is created here, so no
        // frames flow and no constant screen-sharing session is held.
        if (i != null && i.hasExtra("projection_result_code")) {
            try {
                int code = i.getIntExtra("projection_result_code", Activity.RESULT_CANCELED);
                Intent data = i.getParcelableExtra("projection_data");
                setFgsType(true);
                MediaProjectionManager mpm =
                    (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
                MediaProjection mp = mpm.getMediaProjection(code, data);
                mp.registerCallback(new MediaProjection.Callback() {
                    public void onStop() {
                        projection = null;
                        audit("projection_stopped");
                    }
                }, main);
                projection = mp;
                audit("projection_granted");
            } catch (Exception e) {
                projection = null;
                audit("projection_failed " + e.getMessage());
            } finally {
                setFgsType(false);
            }
        }
        return START_STICKY;
    }
    // Recents swipe: stopWithTask=false should keep us alive, but some OEM
    // skins (Vivo/Funtouch) kill the process anyway. Schedule our own
    // restart ~1s later as belt and braces.
    public void onTaskRemoved(Intent rootIntent) {
        audit("task_removed_restart_scheduled");
        try {
            Intent restart = new Intent(getApplicationContext(), BridgeService.class);
            PendingIntent pi = PendingIntent.getForegroundService(
                getApplicationContext(), 8789, restart,
                PendingIntent.FLAG_ONE_SHOT | PendingIntent.FLAG_IMMUTABLE);
            AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
            if (am != null) am.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 1000, pi);
        } catch (Exception e) {
            audit("task_removed_restart_failed " + e.getMessage());
        }
        super.onTaskRemoved(rootIntent);
    }
    public void onDestroy() {
        running = false; listening = false;
        if (instance == this) instance = null;
        ClipboardReadAloud.unregister();
        FloatingAvatar.onServiceDestroy();
        main.removeCallbacks(widgetRefresher);
        main.removeCallbacks(notifRefresher);
        try { unregisterReceiver(batteryReceiver); } catch (Throwable ignored) {}
        try { unregisterReceiver(routineReceiver); } catch (Throwable ignored) {}
        KatWidgets.refreshAll(this);
        releasePlayer();
        try { if (loopbackSocket != null) loopbackSocket.close(); } catch (Exception ignored) {}
        try { if (tailscaleSocket != null) tailscaleSocket.close(); } catch (Exception ignored) {}
        boundTailscaleIp = null; remoteListening = false;
        pool.shutdownNow();
        super.onDestroy();
    }
    synchronized void startServer() {
        if (running) return;
        running = true;
        KatWidgets.refreshAll(this);
        acceptThread = new Thread(() -> {
            try {
                loopbackSocket = new ServerSocket(PORT, 50,
                    InetAddress.getByName("127.0.0.1"));
                listening = true;
                audit("listening loopback 127.0.0.1:" + PORT
                    + " (token required)");
                while (running) {
                    Socket s = loopbackSocket.accept();
                    pool.execute(() -> handle(s));
                }
            } catch (Exception e) {
                if (running) audit("loopback_server_error " + e.getMessage());
            }
        });
        acceptThread.setDaemon(true);
        acceptThread.start();
        // Monitor: bind/unbind the Tailscale socket as the verified
        // Tailscale address appears, changes, or disappears.
        monitorThread = new Thread(() -> {
            while (running) {
                try {
                    syncTailscaleSocket();
                    Thread.sleep(5000);
                } catch (InterruptedException e) {
                    return;
                } catch (Exception ignored) {}
            }
        });
        monitorThread.setDaemon(true);
        monitorThread.start();
    }
    synchronized void syncTailscaleSocket() {
        String ip = TailscaleHelper.tailscaleIp(this);
        if (ip != null && ip.equals(boundTailscaleIp)
                && tailscaleSocket != null && !tailscaleSocket.isClosed())
            return;
        // Address gone or changed: close the old socket first.
        if (tailscaleSocket != null) {
            try { tailscaleSocket.close(); } catch (Exception ignored) {}
            tailscaleSocket = null;
            if (boundTailscaleIp != null)
                audit("tailscale_unbound " + boundTailscaleIp
                    + " (Tailscale off or replaced by another VPN)");
            boundTailscaleIp = null;
            remoteListening = false;
            refreshNotification(this);
            KatWidgets.refreshAll(this);
        }
        if (ip == null) return;
        try {
            ServerSocket ss = new ServerSocket(PORT, 50,
                InetAddress.getByName(ip));
            tailscaleSocket = ss;
            boundTailscaleIp = ip;
            remoteListening = true;
            audit("listening tailscale " + ip + ":" + PORT);
            refreshNotification(this);
            KatWidgets.refreshAll(this);
            Thread t = new Thread(() -> {
                try {
                    while (running && !ss.isClosed()) {
                        Socket s = ss.accept();
                        pool.execute(() -> handle(s));
                    }
                } catch (Exception ignored) {
                    // socket closed by monitor when Tailscale goes away
                }
            });
            t.setDaemon(true);
            t.start();
        } catch (Exception e) {
            audit("tailscale_bind_failed " + ip + " " + e.getMessage());
            boundTailscaleIp = null;
            remoteListening = false;
        }
    }
    // v5.1: Tailscale range only. Loopback is handled separately in
    // handle() and requires the local token (any on-device app or web
    // page can reach 127.0.0.1, so it is not trusted by itself).
    static boolean isTailscale(InetAddress a) {
        byte[] x = a.getAddress();
        if (x.length != 4) return false;
        int first = x[0] & 0xff, second = x[1] & 0xff;
        return first == 100 && second >= 64 && second <= 127;
    }
    synchronized void audit(String line) {
        try {
            File f = new File(getFilesDir(), "audit.log");
            String ts = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(new Date());
            try (FileWriter w = new FileWriter(f, true)) { w.write(ts + " " + line + "\n"); }
        } catch (Exception ignored) {}
    }
    void handle(Socket s) {
        try {
            s.setSoTimeout(120000);
            InputStream in = s.getInputStream();
            String head = readUntil(in, "\r\n\r\n");
            if (head.isEmpty()) return;
            String[] lines = head.split("\r\n");
            String[] req = lines[0].split(" ");
            String method = req[0];
            URI uri = new URI(req[1]);
            String path = uri.getPath();
            int len = 0;
            String tokenHeader = null; boolean confirmedHeader = false;
            for (String l : lines) {
                String low = l.toLowerCase();
                if (low.startsWith("content-length:"))
                    len = Integer.parseInt(l.substring(15).trim());
                else if (low.startsWith("x-kat-token:"))
                    tokenHeader = l.substring(12).trim();
                else if (low.startsWith("authorization: bearer "))
                    tokenHeader = l.substring(22).trim();
                else if (low.startsWith("x-kat-confirmed:"))
                    confirmedHeader = l.substring(16).trim().equals("1");
            }
            // v5.1 access control: Tailscale range = trusted tailnet.
            // Loopback = only with the local token. Everything else 403.
            InetAddress remote = s.getInetAddress();
            boolean loopback = remote.isLoopbackAddress();
            // Defence in depth: a CGNAT peer is only accepted on the
            // socket bound to the verified Tailscale address. Packets
            // arriving there came through the WireGuard tunnel, so the
            // peer is an authenticated tailnet device.
            boolean onTailscaleSocket = boundTailscaleIp != null
                && boundTailscaleIp.equals(
                    s.getLocalAddress().getHostAddress());
            if (!(onTailscaleSocket && isTailscale(remote))
                    && !(loopback && BridgeToken.matches(this, tokenHeader))) {
                audit("REJECTED " + remote.getHostAddress() + " " + method + " " + path
                    + (loopback ? " loopback_without_token" : ""));
                respond(s, 403, new JSONObject().put("ok", false)
                    .put("error", loopback
                        ? "local token required (X-Kat-Token header)"
                        : "only Tailscale 100.64.0.0/10 allowed"));
                return;
            }
            byte[] bodyBytes = len > 0 ? readN(in, len) : new byte[0];
            String body = new String(bodyBytes, StandardCharsets.UTF_8);
            JSONObject json = body.trim().isEmpty() ? new JSONObject() : new JSONObject(body);
            audit(method + " " + path + " from=" + s.getInetAddress().getHostAddress()
                + (json.has("command") ? " command=" + json.optString("command") : "")
                + (json.has("path") ? " path=" + json.optString("path") : "")
                + (json.has("number") ? " number=" + json.optString("number") : "")
                + (json.has("package") ? " package=" + json.optString("package") : ""));
            JSONObject out;
            int code = 200;
            // v4.19 Privacy Pause: remote access suspended. Minimal
            // /health only, so "paused" is distinguishable from offline.
            if (PrivacyPause.isPaused(this)) {
                if (path.equals("/health")) {
                    respond(s, 200, new JSONObject().put("ok", true)
                        .put("privacyPaused", true)
                        .put("pausedUntilMs", PrivacyPause.isIndefinite(this)
                            ? JSONObject.NULL : PrivacyPause.until(this))
                        .put("version", "5.8.1"));
                } else {
                    audit("PRIVACY_PAUSED " + method + " " + path);
                    respond(s, 403, new JSONObject().put("ok", false)
                        .put("error", "privacy_paused")
                        .put("pausedUntilMs", PrivacyPause.isIndefinite(this)
                            ? JSONObject.NULL : PrivacyPause.until(this)));
                }
                return;
            }
            lastRemoteAtMs = System.currentTimeMillis();
            if (method.equals("OPTIONS")) {
                respond(s, 200, ok());
                return;
            }
            // v5.1.1 tiered gate: Tier A runs at Proactive+, Tier B confirms.
            // autonomy level in code, not just drawn in the UI.
            // Loopback-with-token is the user in the app itself.
            if (!loopback) {
                boolean confirmed = confirmedHeader
                    || json.optBoolean("confirmed", false);
                String gateReason = Autonomy.sensitiveGate(this, path, json.optString("action", null), confirmed);
                if (gateReason != null) {
                    audit("ASK_FIRST_BLOCKED " + method + " " + path
                        + " reason=" + gateReason);
                    Autonomy.record(this, "ask_first:" + path, gateReason);
                    respond(s, 403, new JSONObject().put("ok", false)
                        .put("error", gateReason)
                        .put("hint", "Tier B destructive/external action. Ask the user, then "
                            + "retry with confirmed:true or X-Kat-Confirmed: 1 "
                            + "if the autonomy level allows it."));
                    return;
                }
            }
            try {
                switch (path) {
                    case "/health": out = health(); break;
                    case "/info": out = info(); break;
                    case "/apps": out = apps(); break;
                    case "/run": out = run(json.optString("command")); break;
                    case "/open": out = open(json); break;
                    case "/toast": {
                        String how = KatToast.showOverlay(this, json.optString("text"));
                        out = ok().put("shownAs", how)
                            .put("overlayGranted", KatToast.overlayGranted(this));
                        break;
                    }
                    case "/vibrate": vibrate(json.optLong("ms", 200)); out = ok(); break;
                    case "/notify": notifyUser(json.optString("title", "KatBridge"), json.optString("text")); out = ok(); break;
                    case "/play": out = play(json.optString("path"), json.optBoolean("queue", false)); break;
                    case "/pause": out = pausePlayer(); break;
                    case "/resume": out = resumePlayer(); break;
                    case "/stop": out = stopPlayer(); break;
                    case "/playing": out = playing(); break;
                    case "/files": out = files(query(uri, "path", "/sdcard/Download")); break;
                    case "/audit": out = auditTail(); break;
                    // ---- v2.0 full control ----
                    case "/tap": out = acc() == null ? accOff()
                        : acc().tap(json.optDouble("x"), json.optDouble("y")); break;
                    case "/swipe": out = acc() == null ? accOff()
                        : acc().swipe(json.optDouble("x1"), json.optDouble("y1"),
                            json.optDouble("x2"), json.optDouble("y2"), json.optLong("ms", 300)); break;
                    case "/text": out = acc() == null ? accOff() : acc().setText(json.optString("text")); break;
                    case "/key": out = acc() == null ? accOff() : acc().key(json.optString("action")); break;
                    case "/screen": out = acc() == null ? accOff() : acc().screen(); break;
                    case "/lock": out = acc() == null ? accOff() : acc().key("lock"); break;
                    case "/notifications": out = KatNotificationListener.list(); break;
                    case "/notifications/clear": out = KatNotificationListener.clear(); break;
                    case "/volume": out = method.equals("GET") ? Controls.volumeGet(this)
                        : Controls.volumeSet(this, json); break;
                    case "/brightness": out = method.equals("GET") ? V4.brightnessGet(this)
                        : Controls.brightness(this, json); break;
                    case "/flashlight": out = Controls.flashlight(this, json); break;
                    case "/clipboard": out = method.equals("GET") ? Controls.clipboardGet(this)
                        : Controls.clipboardSet(this, json.optString("text")); break;
                    case "/clipboard/read-aloud": out = method.equals("GET")
                        ? ClipboardReadAloud.status(this)
                        : ClipboardReadAloud.settings(this, json); break;
                    case "/apk/install": out = apkInstall(json); break;
                    case "/sms": out = Controls.smsList(this,
                        Integer.parseInt(query(uri, "limit", "20"))); break;
                    case "/sms/send": out = Controls.smsSend(this,
                        json.optString("number"), json.optString("text")); break;
                    case "/contacts": out = Controls.contacts(this,
                        Integer.parseInt(query(uri, "limit", "50"))); break;
                    case "/calls": out = Controls.calls(this,
                        Integer.parseInt(query(uri, "limit", "20"))); break;
                    case "/call": out = Controls.call(this, json.optString("number")); break;
                    case "/location": out = Controls.location(this); break;
                    case "/screenshot": out = screenshot(); break;
                    case "/wifi": out = Controls.wifi(this, json); break;
                    case "/bluetooth": out = Controls.bluetooth(this, json); break;
                    case "/wake": out = Controls.wake(this); break;
                    case "/uninstall": out = uninstall(json.optString("package")); break;
                    // ---- v3.0 ----
                    case "/battery": out = V3.battery(this); break;
                    case "/alarm": out = V3.alarm(this, json); break;
                    case "/alarm/exact": out = V3.alarmExact(this, json); break;
                    case "/timer": out = V3.timer(this, json); break;
                    case "/dnd": out = method.equals("GET") ? V3.dndGet(this)
                        : V3.dndSet(this, json); break;
                    case "/mediascan": out = V3.mediaScan(this, json); break;
                    case "/file/download": out = V3.fileDownload(this,
                        query(uri, "path", json.optString("path"))); break;
                    case "/file/upload": out = V3.fileUpload(this, json); break;
                    case "/storage": out = V3.storage(this,
                        query(uri, "path", ""),
                        Integer.parseInt(query(uri, "limit", "30"))); break;
                    case "/usage": out = V3.usage(this,
                        Integer.parseInt(query(uri, "hours", "24"))); break;
                    case "/ring": out = V3.ring(this, json); break;
                    case "/ring/stop": out = V3.ringStop(this); break;
                    case "/speak": out = V3.speak(this, json); break;
                    case "/voices": out = V3.voices(this); break;
                    case "/play/stop": out = stopPlayer(); break;
                    case "/camera": out = V3.camera(this, json,
                        () -> setFgsTypeCamera(true),
                        () -> setFgsTypeCamera(false)); break;
                    case "/notifications/reply": out = KatNotificationListener.reply(json); break;
                    case "/geofence": out = method.equals("GET") ? V3.geofenceGet(this)
                        : V3.geofenceSet(this, json); break;
                    case "/geofence/clear": out = V3.geofenceClear(this); break;
                    // ---- v4.0 ----
                    case "/device": out = V4.device(this); break;
                    case "/network": out = V4.network(this); break;
                    case "/brightness/get": out = V4.brightnessGet(this); break;
                    case "/torch/pattern": out = V4.torchPattern(this, json); break;
                    case "/sensors": out = V4.sensors(this); break;
                    case "/steps": out = V4.steps(this); break;
                    case "/screen/state": out = V4.screenState(this); break;
                    case "/screen/on": out = Controls.wake(this); break;
                    case "/processes": out = V4.processes(this); break;
                    case "/calendar": out = V4.calendar(this,
                        Integer.parseInt(query(uri, "days", "7")),
                        Integer.parseInt(query(uri, "limit", "50"))); break;
                    case "/vibrate/pattern": out = V4.vibratePattern(this, json); break;
                    // ---- v4.2 floating animated avatar ----
                    case "/avatar": out = method.equals("GET")
                        ? FloatingAvatar.status(this)
                        : FloatingAvatar.handle(this, json); break;
                    // ---- v4.8 floating composer message queue ----
                    // GET ?peek=1 returns without clearing (hook polls,
                    // then acks); plain GET drains. POST enqueues
                    // (testing). POST /messages/ack {ids} clears acked.
                    case "/messages/pending": out = MessageQueue.pending(
                        this, "1".equals(query(uri, "peek", "0"))); break;
                    case "/messages": out = method.equals("GET")
                        ? MessageQueue.pending(this, true)
                        : MessageQueue.enqueue(this, json.optString("text"),
                            json.optJSONObject("context"),
                            json.optString("source", "api")); break;
                    case "/messages/ack": out = MessageQueue.ack(
                        this, json.optJSONArray("ids")); break;
                    case "/messages/compose": FloatingMessage.show(this);
                        out = ok().put("composer", "shown"); break;
                    // ---- v4.3 OTA self-update ----
                    case "/update/push": out = UpdateManager.push(this, json); break;
                    case "/update/install": out = UpdateManager.install(this); break;
                    case "/update/status": out = UpdateManager.status(this); break;
                    // ---- v4.11 feature pack ----
                    case "/pc/status": out = V5.pcStatus(this); break;
                    case "/pc/action": out = V5.pcAction(this, json); break;
                    case "/pc/run": out = V5.pcRunSafe(this, json.optString("command")); break;
                    case "/pc/wake": out = V5.wakeOnLan(this, json); break;
                    case "/pc/settings": out = V5.settings(this, json); break;
                    case "/clipboard/to-pc": out = V5.clipboardToPc(this); break;
                    case "/clipboard/from-pc": out = V5.clipboardFromPc(this); break;
                    case "/file/to-pc": out = V5.fileToPc(this,
                        new File(json.optString("path"))); break;
                    case "/battery/alerts": out = V5.batteryAlerts(this, json); break;
                    case "/mirror": out = V5.mirrorSettings(this, json); break;
                    case "/cleaner/scan": out = V5.cleanerScan(this); break;
                    case "/cleaner/delete": out = V5.cleanerDelete(this, json); break;
                    case "/wifi/info": out = V5.wifiInfo(this); break;
                    case "/steps/today": out = V5.stepsToday(this); break;
                    case "/location/history": out = V5.locationHistory(this, json); break;
                    case "/focus": out = V5.focusMode(this, json); break;
                    case "/media": out = V5.mediaKey(this, json); break;
                    case "/media/now": out = V5.mediaNow(this); break;
                    case "/screenshot/to-chat": out = V5.screenshotToChat(this, screenshot()); break;
                    case "/mic/record": out = V5.micRecord(this, json); break;
                    case "/webcam": out = V5.webcamNote(this); break;
                    case "/screentime": out = V5.screenTime(this); break;
                    case "/alarm/sync": out = V5.alarmSync(this, json); break;
                    case "/voice": out = V5.voiceCommand(this, json.optString("text")); break;
                    // ---- v4.12 Life pack ----
                    case "/life/status": out = V6.status(this); break;
                    case "/life/settings": out = V6.settings(this, json); break;
                    case "/usage/limits": out = method.equals("GET")
                        ? V6.checkUsageLimits(this) : V6.settings(this, json); break;
                    case "/salah": out = V6.salahTimes(this, new Date())
                        .put("ok", true); break;
                    case "/weather": out = V6.weather(this,
                        "1".equals(query(uri, "force", "0"))); break;
                    case "/notes": out = method.equals("GET")
                        ? V6.listNotes(this)
                        : V6.addNote(this, json.optString("text")); break;
                    case "/notes/delete": out = V6.deleteNote(this,
                        json.optString("id")); break;
                    case "/expenses": out = method.equals("GET")
                        ? V6.monthSummary(this)
                        : V6.addExpense(this, json.optDouble("amount"),
                            json.optString("note")); break;
                    case "/expenses/delete": out = V6.deleteExpense(this,
                        json.optString("id")); break;
                    case "/habits": out = method.equals("GET")
                        ? V6.habits(this)
                        : V6.tickHabit(this, json.optString("habit"),
                            json.optBoolean("done", true)); break;
                    // v4.15 (no music player — separate app)
                    case "/clipboard/history": out = V7.clipboardHistory(this); break;
                    case "/clipboard/history/clear": out = V7.clipboardClear(this); break;
                    case "/battery/history": out = V7.batteryHistory(this); break;
                    case "/usage/chart": out = V7.usageChart(this); break;
                    case "/files/browser": out = V7.fileBrowser(this,
                        query(uri, "path", "")); break;
                    case "/salah/countdown": out = V7.salahCountdown(this); break;
                    case "/autonomy": out = method.equals("GET")
                        ? Autonomy.get(this) : Autonomy.set(this, json); break;
                    case "/routines": out = method.equals("GET")
                        ? Autonomy.routines(this) : Autonomy.setRoutine(this, json); break;
                    case "/routines/evaluate":
                        out = Autonomy.evaluate(this, json.optString("trigger")); break;
                    case "/tasks": out = method.equals("GET")
                        ? Autonomy.tasks(this) : Autonomy.addTask(this, json); break;
                    case "/tasks/update": out = Autonomy.updateTask(this, json); break;
                    case "/tasks/delete": out = Autonomy.deleteTask(this, json); break;
                    case "/briefing": out = V8.briefing(this); break;
                    case "/outbox": out = V8.outbox(this); break;
                    case "/outbox/action": out = V8.outboxAction(this, json); break;
                    case "/digest": out = V8.digest(this); break;
                    case "/digest/settings": out = method.equals("GET")
                        ? V8.digestSettings(this, null)
                        : V8.digestSettings(this, json); break;
                    case "/focus/session": out = method.equals("GET")
                        ? V8.focusStatus(this) : V8.focusStart(this, json); break;
                    case "/focus/stop": out = V8.focusStop(this); break;
                    case "/insights": out = V8.insights(this); break;
                    case "/clipboard/share": out = method.equals("GET")
                        ? V8.clipboardShareStatus(this)
                        : V8.clipboardShare(this, json); break;
                    case "/timeline": out = V8.timeline(this,
                        query(uri, "q", "")); break;
                    case "/dashboard": out = method.equals("GET")
                        ? V8.dashboard(this, null)
                        : V8.dashboard(this, json); break;
                    case "/widget/config": out = method.equals("GET")
                        ? V8.widgetConfig(this, null)
                        : V8.widgetConfig(this, json); break;
                    case "/search": out = V8.search(this,
                        query(uri, "q", "")); break;
                    case "/vault/status": out = Vault.status(this); break;
                    case "/v9/settings": out = method.equals("GET")
                        ? V9.settings(this, null)
                        : V9.settings(this, json); break;
                    case "/checkins": out = V9.checkinsStatus(this); break;
                    case "/checkins/run": out = V9.periodicCheck(this); break;
                    case "/followups": out = method.equals("GET")
                        ? V9.followups(this)
                        : V9.addFollowup(this, json); break;
                    case "/followups/action":
                        out = V9.followupAction(this, json); break;
                    case "/voicenotes": out = V9.voiceNotes(this); break;
                    case "/voicenotes/queue":
                        out = V9.voiceNoteQueue(this, json); break;
                    case "/clipboard/universal":
                        out = V9.universalClipboard(this,
                            method.equals("GET") ? null : json); break;
                    case "/shelf": out = V9.shelfList(this); break;
                    case "/shelf/upload":
                        out = V9.shelfUpload(this, json); break;
                    case "/shelf/download":
                        out = V9.shelfDownload(this, json); break;
                    case "/pc/thumbnail": out = V9.pcThumbnail(this); break;
                    case "/handoff": out = V9.handoff(this, json); break;
                    case "/salah/dnd": out = V9.salahDndStatus(this); break;
                    case "/medicine/report":
                        out = V9.medicineReport(this); break;
                    case "/expenses/pending":
                        out = V9.expensePending(this); break;
                    case "/expenses/candidate":
                        out = V9.expenseCandidateAction(this, json); break;
                    case "/expenses/scan-sms":
                        out = V9.expenseScanSms(this); break;
                    case "/privacy": out = method.equals("GET")
                        ? ok().put("paused", PrivacyPause.isPaused(this))
                            .put("label", PrivacyPause.label(this))
                        : privacySet(json); break;
                    default: code = 404; out = new JSONObject().put("ok", false).put("error", "unknown endpoint " + path);
                }
            } catch (Exception e) {
                code = 500;
                out = new JSONObject().put("ok", false).put("error", String.valueOf(e.getMessage()));
            }
            // v3/v3.1 actions get an explicit audit line (no payloads/secrets).
            if (path.startsWith("/battery") || path.startsWith("/alarm")
                    || path.startsWith("/timer") || path.startsWith("/dnd")
                    || path.startsWith("/mediascan") || path.startsWith("/file/")
                    || path.startsWith("/storage") || path.startsWith("/usage")
                    || path.startsWith("/ring") || path.startsWith("/speak")
                    || path.startsWith("/voices") || path.startsWith("/play")
                    || path.startsWith("/camera") || path.startsWith("/geofence")
                    || path.equals("/notifications/reply")
                    || path.startsWith("/device") || path.startsWith("/network")
                    || path.startsWith("/torch") || path.startsWith("/sensors")
                    || path.startsWith("/steps") || path.startsWith("/screen/")
                    || path.startsWith("/processes") || path.startsWith("/calendar")
                    || path.startsWith("/vibrate/") || path.startsWith("/avatar")
                    || path.startsWith("/messages")
                    || path.startsWith("/update/")
                    || path.startsWith("/pc/") || path.startsWith("/clipboard/")
                    || path.startsWith("/file/to-pc") || path.startsWith("/battery/")
                    || path.startsWith("/mirror") || path.startsWith("/cleaner/")
                    || path.startsWith("/wifi/") || path.startsWith("/steps/")
                    || path.startsWith("/location/") || path.startsWith("/focus")
                    || path.startsWith("/media") || path.startsWith("/screenshot/")
                    || path.startsWith("/mic/") || path.startsWith("/webcam")
                    || path.startsWith("/screentime") || path.startsWith("/alarm/sync")
                    || path.startsWith("/voice") || path.startsWith("/life/")
                    || path.startsWith("/usage/") || path.equals("/salah")
                    || path.equals("/weather") || path.startsWith("/notes")
                    || path.startsWith("/expenses") || path.equals("/habits")) {
                audit("v3 " + method + " " + path + " ok=" + out.optBoolean("ok")
                    + (out.has("path") ? " file=" + out.optString("path") : "")
                    + (out.has("error") ? " error=" + out.optString("error") : ""));
            }
            respond(s, code, out);
        } catch (Exception ignored) {
        } finally { try { s.close(); } catch (Exception ignored) {} }
    }
    JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }
    JSONObject privacySet(JSONObject json) throws Exception {
        if (json.has("minutes")) PrivacyPause.pauseMinutes(this, json.optLong("minutes"));
        else if (json.optBoolean("resume")) PrivacyPause.resume(this);
        refreshNotification(this);
        return ok().put("paused", PrivacyPause.isPaused(this))
            .put("label", PrivacyPause.label(this));
    }
    String query(URI uri, String key, String def) throws Exception {
        String q = uri.getRawQuery();
        if (q == null) return def;
        for (String p : q.split("&")) {
            String[] kv = p.split("=", 2);
            if (kv[0].equals(key) && kv.length == 2) return URLDecoder.decode(kv[1], "UTF-8");
        }
        return def;
    }
    JSONObject health() throws Exception {
        V7.recordBattery(this);
        return ok().put("device", Build.DEVICE).put("model", Build.MANUFACTURER + " " + Build.MODEL)
            .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
            .put("time", System.currentTimeMillis()).put("port", PORT)
            .put("version", "5.8.1")
            .put("privacyPaused", false)
            .put("loopbackTokenRequired", true)
            .put("boundTailscaleIp", boundTailscaleIp != null
                ? boundTailscaleIp : JSONObject.NULL)
            .put("remoteListening", remoteListening)
            .put("unverifiedVpnIp", TailscaleHelper.unverifiedVpnIp(this) != null
                ? TailscaleHelper.unverifiedVpnIp(this) : JSONObject.NULL)
            .put("autonomyLevel", Autonomy.level(this))
            .put("listening", listening)
            .put("lastRemoteAtMs", lastRemoteAtMs)
            .put("pendingMessages", MessageQueue.count(this))
            .put("composerShowing", FloatingMessage.isShowing())
            .put("clipboardReadAloud", ClipboardReadAloud.status(this))
            .put("updatePending", UpdateManager.hasPending(this))
            .put("uptimeMs", SystemClock.elapsedRealtime())
            .put("accessibility", KatAccessibilityService.instance != null)
            .put("notificationAccess", KatNotificationListener.instance != null)
            .put("screenshotReady", projection != null)
            .put("avatarShowing", FloatingAvatar.isShowing())
            .put("avatarEnabled", FloatingAvatar.isEnabled(this))
            .put("battery", V3.battery(this));
    }
    JSONObject info() throws Exception {
        JSONObject o = ok();
        Intent bat = registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (bat != null) {
            int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
            int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            o.put("batteryPercent", scale > 0 ? level * 100 / scale : -1);
            o.put("charging", status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL);
        }
        StatFs fs = new StatFs(Environment.getExternalStorageDirectory().getPath());
        o.put("storageFreeBytes", fs.getAvailableBytes()).put("storageTotalBytes", fs.getTotalBytes());
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        o.put("ramAvailableBytes", mi.availMem).put("ramTotalBytes", mi.totalMem);
        try {
            WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
            if (wm != null && wm.getConnectionInfo() != null) o.put("wifiSsid", wm.getConnectionInfo().getSSID());
        } catch (Exception ignored) {}
        String ip = TailscaleHelper.tailscaleIp(this);
        o.put("tailscaleIp", ip != null ? ip : JSONObject.NULL);
        return o;
    }
    JSONObject apps() throws Exception {
        JSONArray arr = new JSONArray();
        PackageManager pm = getPackageManager();
        List<ApplicationInfo> list = pm.getInstalledApplications(0);
        Collections.sort(list, (a, b) -> {
            boolean as = (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            boolean bs = (b.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            return as == bs ? 0 : (as ? 1 : -1);
        });
        for (ApplicationInfo ai : list) {
            arr.put(new JSONObject().put("name", String.valueOf(pm.getApplicationLabel(ai)))
                .put("package", ai.packageName)
                .put("system", (ai.flags & ApplicationInfo.FLAG_SYSTEM) != 0));
        }
        return ok().put("count", arr.length()).put("apps", arr);
    }
    JSONObject run(String command) throws Exception {
        long t0 = System.currentTimeMillis();
        java.lang.Process p = new ProcessBuilder("sh", "-c", command).redirectErrorStream(false).start();
        StringBuilder outSb = new StringBuilder(), errSb = new StringBuilder();
        Thread t1 = pump(p.getInputStream(), outSb), t2 = pump(p.getErrorStream(), errSb);
        boolean done = p.waitFor(30, TimeUnit.SECONDS);
        if (!done) p.destroyForcibly();
        t1.join(2000); t2.join(2000);
        return ok().put("exitCode", done ? p.exitValue() : -1).put("timedOut", !done)
            .put("stdout", trunc(outSb.toString())).put("stderr", trunc(errSb.toString()))
            .put("ms", System.currentTimeMillis() - t0);
    }
    Thread pump(InputStream in, StringBuilder sb) {
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                char[] buf = new char[4096]; int n;
                while ((n = r.read(buf)) > 0) { synchronized (sb) { if (sb.length() < 200000) sb.append(buf, 0, n); } }
            } catch (Exception ignored) {}
        });
        t.setDaemon(true); t.start(); return t;
    }
    String trunc(String s) { return s.length() > 100000 ? s.substring(0, 100000) : s; }
    JSONObject open(JSONObject json) throws Exception {
        Intent i;
        if (json.has("package") && !json.optString("package").isEmpty()) {
            i = getPackageManager().getLaunchIntentForPackage(json.optString("package"));
            if (i == null) return new JSONObject().put("ok", false).put("error", "no launch intent for package");
        } else {
            i = new Intent(Intent.ACTION_VIEW, Uri.parse(json.optString("url")));
        }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        main.post(() -> { try { startActivity(i); } catch (Exception ignored) {} });
        return ok();
    }
    // v5.7.5: launch the system package installer for an APK already
    // in shared storage (e.g. the Sherpa-ONNX Cori TTS engine Shoaib
    // approved). Android still shows its own Install confirmation;
    // nothing installs silently. Path must be a real .apk under
    // shared storage, served read-only via KatFileProvider.
    JSONObject apkInstall(JSONObject json) throws Exception {
        String path = json.optString("path", "");
        java.io.File f = new java.io.File(path);
        String canon = f.getCanonicalPath();
        String root = android.os.Environment
            .getExternalStorageDirectory().getCanonicalPath();
        if (!canon.startsWith(root + java.io.File.separator)
                || !f.exists() || f.isDirectory()
                || !f.getName().toLowerCase().endsWith(".apk"))
            return new JSONObject().put("ok", false)
                .put("error", "apk not found in shared storage: " + path);
        audit("apk_install_launch path=" + canon);
        final android.net.Uri uri = KatFileProvider.uriForFile(this, f);
        main.post(() -> {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri,
                    "application/vnd.android.package-archive");
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(i);
            } catch (Exception e) {
                audit("apk_install_failed error=" + e.getMessage());
            }
        });
        return ok().put("path", canon).put("size", f.length())
            .put("installerLaunched", true)
            .put("note", "Confirm Install in the system installer.");
    }
    // v2.0.3: standard Android uninstall confirmation dialog (removes
    // app + data once confirmed on screen). No silent removal.
    JSONObject uninstall(String pkg) throws Exception {
        if (pkg == null || pkg.trim().isEmpty())
            return new JSONObject().put("ok", false).put("error", "missing package");
        pkg = pkg.trim();
        if (!pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+"))
            return new JSONObject().put("ok", false).put("error", "invalid package name: " + pkg);
        try { getPackageManager().getPackageInfo(pkg, 0); }
        catch (PackageManager.NameNotFoundException e) {
            return new JSONObject().put("ok", false).put("error", "package not installed: " + pkg);
        }
        audit("uninstall_dialog package=" + pkg);
        final String target = pkg;
        Intent i = new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + target));
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        main.post(() -> { try { startActivity(i); } catch (Exception e) {
            audit("uninstall_failed package=" + target + " error=" + e.getMessage());
        } });
        return ok().put("package", pkg);
    }
    void vibrate(long ms) {
        Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
        if (v != null) v.vibrate(VibrationEffect.createOneShot(Math.min(ms, 5000), VibrationEffect.DEFAULT_AMPLITUDE));
    }
    void notifyUser(String title, String text) {
        Notification n = new Notification.Builder(this, "katbridge")
            .setContentTitle(title).setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setAutoCancel(true).build();
        ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
            .notify((int) (System.currentTimeMillis() % 100000), n);
    }
    // v5.8.1: read-aloud voice files hide the loader when they
    // start (or error). Scoped to the voice filenames so unrelated
    // playback does not dismiss a waiting loader.
    static boolean isReadAloudVoicePath(String path) {
        if (path == null) return false;
        String n = new File(path).getName();
        return n.startsWith("kat-ishita-") || n.startsWith("kat-sarvam")
            || n.equals("kat-dynamic-voice.mp3");
    }
    // ---- audio playback ----
    synchronized JSONObject play(String path) throws Exception {
        return play(path, false);
    }
    synchronized JSONObject play(String path, boolean queue) throws Exception {
        if (path == null || path.isEmpty())
            return new JSONObject().put("ok", false).put("error", "path required");
        File f = new File(path);
        if (!f.exists())
            return new JSONObject().put("ok", false).put("error", "file not found: " + path);
        if (queue && player != null) {
            playQueue.add(path);
            audit("play_queued " + path + " depth=" + playQueue.size());
            return ok().put("queued", true).put("path", path)
                .put("queueDepth", playQueue.size());
        }
        if (!queue) playQueue.clear();
        return startPlay(path);
    }
    synchronized JSONObject startPlay(String path) throws Exception {
        releasePlayer();
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            player.setWakeMode(getApplicationContext(), PowerManager.PARTIAL_WAKE_LOCK);
            player.setDataSource(path);
            player.setOnCompletionListener(mp -> { audit("play_completed " + playingPath); playNextQueued(); });
            player.setOnErrorListener((mp, what, extra) -> {
                audit("play_error what=" + what + " extra=" + extra + " " + playingPath);
                if (isReadAloudVoicePath(playingPath)
                        && playQueue.isEmpty())
                    ClipboardReadAloud.onVoiceError("play_error");
                playNextQueued(); return true;
            });
            player.prepare();
            int duration = player.getDuration();
            acquireWakeLock();
            player.start();
            playingPath = path;
            if (isReadAloudVoicePath(path))
                ClipboardReadAloud.onVoicePlaying();
            FloatingAvatar.clearSpeakingState(); // her fresh line arrived
            audit("play_started " + path);
            return ok().put("playing", true).put("path", path).put("durationMs", duration);
        } catch (Exception e) {
            releasePlayer();
            if (isReadAloudVoicePath(path) && playQueue.isEmpty())
                ClipboardReadAloud.onVoiceError("play_failed");
            return new JSONObject().put("ok", false).put("error", String.valueOf(e.getMessage()));
        }
    }
    synchronized void playNextQueued() {
        releasePlayer();
        String next;
        while ((next = playQueue.poll()) != null) {
            try {
                JSONObject r = startPlay(next);
                if (r.optBoolean("playing")) return;
            } catch (Exception ignored) {}
        }
    }
    synchronized JSONObject pausePlayer() throws Exception {
        if (player == null) return new JSONObject().put("ok", false).put("error", "nothing playing");
        if (player.isPlaying()) player.pause();
        return playing();
    }
    synchronized JSONObject resumePlayer() throws Exception {
        if (player == null) return new JSONObject().put("ok", false).put("error", "nothing to resume");
        if (!player.isPlaying()) { acquireWakeLock(); player.start(); }
        return playing();
    }
    synchronized JSONObject stopPlayer() throws Exception {
        String was = playingPath;
        playQueue.clear();
        releasePlayer();
        JSONObject o = ok().put("wasPlaying", was != null)
            .put("stopped", was != null ? was : JSONObject.NULL);
        if (was != null) o.put("path", was);
        return o;
    }
    synchronized JSONObject playing() throws Exception {
        JSONObject o = ok();
        if (player == null) {
            return o.put("playing", false).put("path", JSONObject.NULL)
                .put("positionMs", 0).put("durationMs", 0);
        }
        return o.put("playing", player.isPlaying())
            .put("path", playingPath != null ? playingPath : JSONObject.NULL)
            .put("positionMs", player.getCurrentPosition())
            .put("durationMs", player.getDuration())
            .put("queueDepth", playQueue.size());
    }
    synchronized void releasePlayer() {
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) {}
            try { player.release(); } catch (Exception ignored) {}
            player = null;
        }
        playingPath = null;
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
        }
    }
    void acquireWakeLock() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KatBridge:playback");
                wakeLock.setReferenceCounted(false);
            }
            if (!wakeLock.isHeld()) wakeLock.acquire(4 * 60 * 60 * 1000L);
        } catch (Exception ignored) {}
    }
    KatAccessibilityService acc() { return KatAccessibilityService.instance; }
    JSONObject accOff() throws Exception {
        return new JSONObject().put("ok", false)
            .put("error", "accessibility off — enable it from the Accessibility control row in the KatBridge app");
    }
    // On-demand capture (v2.0.2): create VirtualDisplay+ImageReader only
    // for this shot, wait up to ~3s for a frame, then release both and
    // demote the FGS back to dataSync. The MediaProjection itself is kept
    // for reuse; projection.stop() is never called here. If Android has
    // invalidated it (14+ can require fresh consent), clear it so
    // screenshotReady goes false and tell him to re-grant in the app.
    synchronized JSONObject screenshot() throws Exception {
        MediaProjection mp = projection;
        if (mp == null)
            return new JSONObject().put("ok", false).put("error",
                "no screenshot consent — tap the Screenshot permission row in the KatBridge app");
        VirtualDisplay vd = null;
        ImageReader reader = null;
        HandlerThread thread = null;
        Image img = null;
        try {
            setFgsType(true);
            DisplayMetrics dm = new DisplayMetrics();
            ((WindowManager) getSystemService(WINDOW_SERVICE))
                .getDefaultDisplay().getRealMetrics(dm);
            int w = dm.widthPixels, h = dm.heightPixels;
            thread = new HandlerThread("kat-image");
            thread.start();
            reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
            vd = mp.createVirtualDisplay("KatBridge", w, h, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.getSurface(), null, new Handler(thread.getLooper()));
            long deadline = System.currentTimeMillis() + 3000;
            while (img == null && System.currentTimeMillis() < deadline) {
                img = reader.acquireLatestImage();
                if (img == null) Thread.sleep(100);
            }
            if (img == null) {
                audit("screenshot_failed no_frame");
                return new JSONObject().put("ok", false).put("error", "no frame received, try again");
            }
            Image.Plane plane = img.getPlanes()[0];
            int rowStride = plane.getRowStride(), pixelStride = plane.getPixelStride();
            int iw = img.getWidth(), ih = img.getHeight();
            Bitmap bmp = Bitmap.createBitmap(rowStride / pixelStride, ih, Bitmap.Config.ARGB_8888);
            bmp.copyPixelsFromBuffer(plane.getBuffer());
            Bitmap cropped = Bitmap.createBitmap(bmp, 0, 0, iw, ih);
            Bitmap scaled = cropped;
            if (iw > 720) scaled = Bitmap.createScaledBitmap(
                cropped, 720, Math.max(1, ih * 720 / iw), true);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            scaled.compress(Bitmap.CompressFormat.JPEG, 70, baos);
            audit("screenshot_captured " + scaled.getWidth() + "x" + scaled.getHeight()
                + " bytes=" + baos.size());
            return ok().put("format", "jpeg")
                .put("width", scaled.getWidth()).put("height", scaled.getHeight())
                .put("base64", Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP));
        } catch (SecurityException | IllegalStateException e) {
            // Projection no longer valid (stopped / consent expired /
            // single-use token consumed): force a fresh grant.
            projection = null;
            audit("screenshot_projection_invalid " + e);
            return new JSONObject().put("ok", false).put("error",
                "screenshot consent expired — tap the Screenshot permission row in the KatBridge app to grant it again");
        } finally {
            try { if (img != null) img.close(); } catch (Exception ignored) {}
            try { if (vd != null) vd.release(); } catch (Exception ignored) {}
            try { if (reader != null) reader.close(); } catch (Exception ignored) {}
            try { if (thread != null) thread.quitSafely(); } catch (Exception ignored) {}
            setFgsType(false);
        }
    }
    JSONObject files(String path) throws Exception {
        File dir = new File(path);
        JSONArray arr = new JSONArray();
        File[] kids = dir.listFiles();
        if (kids != null) {
            Arrays.sort(kids, (a, b) -> a.isDirectory() == b.isDirectory()
                ? a.getName().compareToIgnoreCase(b.getName()) : (a.isDirectory() ? -1 : 1));
            for (File f : kids) arr.put(new JSONObject().put("name", f.getName())
                .put("isDir", f.isDirectory()).put("size", f.isDirectory() ? 0 : f.length())
                .put("modified", f.lastModified()));
        }
        return ok().put("path", path).put("exists", dir.exists()).put("entries", arr);
    }
    JSONObject auditTail() throws Exception {
        JSONArray arr = new JSONArray();
        File f = new File(getFilesDir(), "audit.log");
        if (f.exists()) {
            List<String> lines = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(new FileReader(f))) {
                String l; while ((l = r.readLine()) != null) lines.add(l);
            }
            for (int i = Math.max(0, lines.size() - 100); i < lines.size(); i++) arr.put(lines.get(i));
        }
        return ok().put("lines", arr);
    }
    String readUntil(InputStream in, String marker) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int matched = 0, c;
        while ((c = in.read()) != -1) {
            bos.write(c);
            if (c == marker.charAt(matched)) { matched++; if (matched == marker.length()) break; }
            else matched = (c == marker.charAt(0)) ? 1 : 0;
            if (bos.size() > 65536) break;
        }
        return bos.toString("UTF-8");
    }
    byte[] readN(InputStream in, int n) throws Exception {
        byte[] buf = new byte[n]; int off = 0;
        while (off < n) { int r = in.read(buf, off, n - off); if (r < 0) break; off += r; }
        return buf;
    }
    void respond(Socket s, int code, JSONObject json) {
        try {
            byte[] body = json.toString().getBytes(StandardCharsets.UTF_8);
            OutputStream out = s.getOutputStream();
            String head = "HTTP/1.1 " + code + " OK\r\nContent-Type: application/json\r\n"
                + "Access-Control-Allow-Origin: *\r\n"
                + "Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n"
                + "Access-Control-Allow-Headers: Content-Type\r\nContent-Length: "
                + body.length + "\r\nConnection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.UTF_8));
            out.write(body); out.flush();
        } catch (Exception ignored) {}
    }
}
