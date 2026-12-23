package com.kat.bridge;
import android.Manifest;
import android.app.ActivityManager;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.PowerManager;
import android.os.StatFs;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.CalendarContract;
import android.provider.Settings;
import android.telephony.TelephonyManager;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// KatBridge v4.0 features: device/network/sensors/calendar/steps/torch
// patterns/vibrate patterns/screen state/processes. No Play services.
// Permission problems return {ok:false,error:"..."} naming the grant.
public class V4 {
    static JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }
    static JSONObject err(String m) throws Exception {
        return new JSONObject().put("ok", false).put("error", m);
    }
    static boolean has(Context c, String perm) {
        return c.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED;
    }

    // ---------- device ----------
    public static JSONObject device(Context c) throws Exception {
        JSONObject o = ok();
        o.put("manufacturer", Build.MANUFACTURER).put("brand", Build.BRAND)
            .put("model", Build.MODEL).put("device", Build.DEVICE)
            .put("product", Build.PRODUCT).put("hardware", Build.HARDWARE)
            .put("android", Build.VERSION.RELEASE).put("sdk", Build.VERSION.SDK_INT)
            .put("securityPatch", Build.VERSION.SECURITY_PATCH)
            .put("buildId", Build.DISPLAY)
            .put("uptimeMs", SystemClock.elapsedRealtime())
            .put("bootTimeMs", System.currentTimeMillis() - SystemClock.elapsedRealtime())
            .put("time", System.currentTimeMillis())
            .put("timezone", java.util.TimeZone.getDefault().getID())
            .put("locale", java.util.Locale.getDefault().toLanguageTag());
        try {
            String ver = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            o.put("bridgeVersion", ver).put("bridgePort", BridgeService.PORT)
                .put("bridgeRunning", BridgeService.running);
        } catch (Exception ignored) {}
        StatFs fs = new StatFs(Environment.getExternalStorageDirectory().getPath());
        o.put("storage", new JSONObject()
            .put("totalBytes", fs.getTotalBytes())
            .put("freeBytes", fs.getAvailableBytes())
            .put("usedBytes", fs.getTotalBytes() - fs.getAvailableBytes()));
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        o.put("ram", new JSONObject().put("totalBytes", mi.totalMem)
            .put("availableBytes", mi.availMem).put("lowMemory", mi.lowMemory));
        try { o.put("battery", V3.battery(c)); } catch (Exception ignored) {}
        try { o.put("network", network(c)); } catch (Exception ignored) {}
        try {
            DisplayMetrics dm = new DisplayMetrics();
            ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE))
                .getDefaultDisplay().getRealMetrics(dm);
            o.put("display", new JSONObject().put("widthPx", dm.widthPixels)
                .put("heightPx", dm.heightPixels).put("densityDpi", dm.densityDpi));
        } catch (Exception ignored) {}
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        o.put("screenInteractive", pm.isInteractive())
            .put("powerSaveMode", pm.isPowerSaveMode())
            .put("ignoringBatteryOptimizations",
                pm.isIgnoringBatteryOptimizations(c.getPackageName()));
        String ip = MainActivity.tailscaleIp();
        o.put("tailscaleIp", ip != null ? ip : JSONObject.NULL);
        return o;
    }

    // ---------- network ----------
    public static JSONObject network(Context c) throws Exception {
        JSONObject o = ok();
        ConnectivityManager cm = (ConnectivityManager)
            c.getSystemService(Context.CONNECTIVITY_SERVICE);
        Network active = cm.getActiveNetwork();
        NetworkCapabilities caps = active != null ? cm.getNetworkCapabilities(active) : null;
        o.put("connected", caps != null);
        if (caps != null) {
            o.put("transport", caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ? "wifi"
                : caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ? "cellular"
                : caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ? "vpn"
                : caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ? "ethernet" : "other");
            o.put("internet", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET));
            o.put("validated", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED));
            o.put("metered", !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
            o.put("downKbps", caps.getLinkDownstreamBandwidthKbps());
            o.put("upKbps", caps.getLinkUpstreamBandwidthKbps());
            if (Build.VERSION.SDK_INT >= 29)
                o.put("signalStrengthDbm", caps.getSignalStrength());
        }
        // Wi-Fi details (SSID needs location permission on Android 10+,
        // else Android returns "<unknown ssid>" — reported as-is).
        try {
            WifiManager wm = (WifiManager) c.getApplicationContext()
                .getSystemService(Context.WIFI_SERVICE);
            o.put("wifiEnabled", wm.isWifiEnabled());
            WifiInfo wi = wm.getConnectionInfo();
            if (wi != null && wi.getNetworkId() != -1) {
                int ipInt = wi.getIpAddress();
                String ipStr = (ipInt & 0xff) + "." + ((ipInt >> 8) & 0xff) + "."
                    + ((ipInt >> 16) & 0xff) + "." + ((ipInt >> 24) & 0xff);
                o.put("wifi", new JSONObject()
                    .put("ssid", wi.getSSID())
                    .put("bssid", wi.getBSSID() != null ? wi.getBSSID() : JSONObject.NULL)
                    .put("ip", ipStr)
                    .put("rssiDbm", wi.getRssi())
                    .put("linkSpeedMbps", wi.getLinkSpeed())
                    .put("frequencyMhz", wi.getFrequency()));
            }
        } catch (Exception ignored) {}
        // Mobile / SIM state (no phone-number or IMEI reads).
        try {
            TelephonyManager tm = (TelephonyManager)
                c.getSystemService(Context.TELEPHONY_SERVICE);
            JSONObject mob = new JSONObject()
                .put("simState", tm.getSimState())
                .put("networkOperatorName", tm.getNetworkOperatorName())
                .put("simOperatorName", tm.getSimOperatorName())
                .put("networkCountryIso", tm.getNetworkCountryIso())
                .put("roaming", tm.isNetworkRoaming());
            if (Build.VERSION.SDK_INT >= 29)
                mob.put("dataEnabled", tm.isDataEnabled());
            o.put("mobile", mob);
        } catch (Exception ignored) {}
        // All local IPv4 addresses, tailscale flagged.
        JSONArray addrs = new JSONArray();
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> en = ni.getInetAddresses();
                while (en.hasMoreElements()) {
                    InetAddress a = en.nextElement();
                    if (a instanceof Inet4Address) {
                        byte[] x = a.getAddress();
                        int f = x[0] & 0xff, s = x[1] & 0xff;
                        addrs.put(new JSONObject().put("interface", ni.getName())
                            .put("ip", a.getHostAddress())
                            .put("tailscale", f == 100 && s >= 64 && s <= 127));
                    }
                }
            }
        } catch (Exception ignored) {}
        o.put("addresses", addrs);
        String ts = MainActivity.tailscaleIp();
        o.put("tailscaleIp", ts != null ? ts : JSONObject.NULL);
        o.put("tailscaleReachable", ts != null);
        try {
            BluetoothAdapter bt = BluetoothAdapter.getDefaultAdapter();
            o.put("bluetoothOn", bt != null && bt.isEnabled());
        } catch (Exception ignored) { o.put("bluetoothOn", false); }
        o.put("airplaneMode", Settings.Global.getInt(c.getContentResolver(),
            Settings.Global.AIRPLANE_MODE_ON, 0) == 1);
        return o;
    }

    // ---------- brightness / volume GET helpers ----------
    public static JSONObject brightnessGet(Context c) throws Exception {
        int level = Settings.System.getInt(c.getContentResolver(),
            Settings.System.SCREEN_BRIGHTNESS, -1);
        int mode = Settings.System.getInt(c.getContentResolver(),
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
        return ok().put("level", level)
            .put("percent", level >= 0 ? Math.round(level * 100f / 255f) : -1)
            .put("mode", mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
                ? "automatic" : "manual")
            .put("canWrite", Settings.System.canWrite(c));
    }

    // ---------- torch patterns ----------
    static volatile boolean torchPatternRunning = false;
    public static JSONObject torchPattern(Context c, JSONObject json) throws Exception {
        String pattern = json.optString("pattern", "sos").toLowerCase();
        if (pattern.equals("stop")) {
            torchPatternRunning = false;
            return Controls.flashlight(c, new JSONObject().put("on", false))
                .put("pattern", "stop");
        }
        // dot/dash timings in ms.
        long[][] seq;
        switch (pattern) {
            case "sos": seq = new long[][]{{200,200},{200,200},{200,600},
                {600,200},{600,200},{600,600},{200,200},{200,200},{200,0}}; break;
            case "blink": seq = new long[][]{{300,300},{300,300},{300,0}}; break;
            case "strobe": {
                int n = Math.max(1, Math.min(50, json.optInt("count", 10)));
                seq = new long[n][2];
                for (int i = 0; i < n; i++) { seq[i][0] = 100; seq[i][1] = 100; }
                break;
            }
            default: return err("pattern must be sos, blink, strobe or stop");
        }
        if (torchPatternRunning) return err("a torch pattern is already running — POST pattern stop first");
        torchPatternRunning = true;
        final long[][] run = seq;
        Thread t = new Thread(() -> {
            try {
                for (long[] step : run) {
                    if (!torchPatternRunning) break;
                    Controls.flashlight(c, new JSONObject().put("on", true));
                    Thread.sleep(step[0]);
                    Controls.flashlight(c, new JSONObject().put("on", false));
                    if (step[1] > 0) Thread.sleep(step[1]);
                }
            } catch (Exception ignored) {
            } finally {
                torchPatternRunning = false;
                try { Controls.flashlight(c, new JSONObject().put("on", false)); }
                catch (Exception ignored) {}
            }
        });
        t.setDaemon(true); t.start();
        return ok().put("pattern", pattern).put("started", true);
    }

    // ---------- sensors snapshot ----------
    public static JSONObject sensors(Context c) throws Exception {
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        Map<String, float[]> values = Collections.synchronizedMap(new HashMap<>());
        List<Sensor> wanted = new ArrayList<>();
        int[] types = {Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GYROSCOPE,
            Sensor.TYPE_MAGNETIC_FIELD, Sensor.TYPE_LIGHT, Sensor.TYPE_PROXIMITY,
            Sensor.TYPE_PRESSURE, Sensor.TYPE_RELATIVE_HUMIDITY,
            Sensor.TYPE_AMBIENT_TEMPERATURE, Sensor.TYPE_STEP_COUNTER,
            Sensor.TYPE_ROTATION_VECTOR};
        String[] names = {"accelerometer", "gyroscope", "magneticField", "light",
            "proximity", "pressure", "humidity", "ambientTemperature",
            "stepCounter", "rotationVector"};
        Map<Integer, String> byType = new HashMap<>();
        for (int i = 0; i < types.length; i++) {
            Sensor s = sm.getDefaultSensor(types[i]);
            if (s != null) { wanted.add(s); byType.put(types[i], names[i]); }
        }
        if (wanted.isEmpty()) return err("no sensors available");
        HandlerThread ht = new HandlerThread("kat-sensors");
        ht.start();
        CountDownLatch latch = new CountDownLatch(wanted.size());
        SensorEventListener listener = new SensorEventListener() {
            public void onSensorChanged(SensorEvent e) {
                String name = byType.get(e.sensor.getType());
                if (name != null && !values.containsKey(name)) {
                    values.put(name, e.values.clone());
                    latch.countDown();
                }
            }
            public void onAccuracyChanged(Sensor s, int a) {}
        };
        Handler h = new Handler(ht.getLooper());
        for (Sensor s : wanted)
            sm.registerListener(listener, s, SensorManager.SENSOR_DELAY_NORMAL, h);
        latch.await(2500, TimeUnit.MILLISECONDS);
        sm.unregisterListener(listener);
        ht.quitSafely();
        JSONObject o = ok();
        JSONObject readings = new JSONObject();
        for (Map.Entry<String, float[]> e : values.entrySet()) {
            JSONArray arr = new JSONArray();
            for (float v : e.getValue()) arr.put(Math.round(v * 1000.0) / 1000.0);
            readings.put(e.getKey(), arr);
        }
        o.put("readings", readings);
        JSONArray avail = new JSONArray();
        for (Sensor s : sm.getSensorList(Sensor.TYPE_ALL))
            avail.put(new JSONObject().put("name", s.getName())
                .put("type", s.getType()).put("vendor", s.getVendor()));
        o.put("availableCount", avail.length()).put("available", avail);
        if (values.containsKey("light"))
            o.put("lightLux", Math.round(values.get("light")[0] * 10.0) / 10.0);
        if (values.containsKey("proximity"))
            o.put("proximityCm", values.get("proximity")[0]);
        if (values.containsKey("stepCounter"))
            o.put("stepsSinceBoot", (long) values.get("stepCounter")[0]);
        return o;
    }

    // ---------- steps ----------
    public static JSONObject steps(Context c) throws Exception {
        if (Build.VERSION.SDK_INT >= 29
                && !has(c, Manifest.permission.ACTIVITY_RECOGNITION))
            return err("missing permission: ACTIVITY_RECOGNITION — grant Physical activity in the KatBridge app Settings");
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        Sensor step = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        if (step == null) return err("no step counter sensor on this device");
        final float[] val = {-1};
        CountDownLatch latch = new CountDownLatch(1);
        HandlerThread ht = new HandlerThread("kat-steps");
        ht.start();
        SensorEventListener listener = new SensorEventListener() {
            public void onSensorChanged(SensorEvent e) {
                val[0] = e.values[0]; latch.countDown();
            }
            public void onAccuracyChanged(Sensor s, int a) {}
        };
        sm.registerListener(listener, step, SensorManager.SENSOR_DELAY_NORMAL,
            new Handler(ht.getLooper()));
        boolean got = latch.await(3000, TimeUnit.MILLISECONDS);
        sm.unregisterListener(listener);
        ht.quitSafely();
        if (!got) return err("step counter gave no reading within 3s");
        return ok().put("stepsSinceBoot", (long) val[0])
            .put("note", "hardware counter since last reboot; daily totals need a baseline stored by the caller");
    }

    // ---------- screen state / on ----------
    public static JSONObject screenState(Context c) throws Exception {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        android.app.KeyguardManager km = (android.app.KeyguardManager)
            c.getSystemService(Context.KEYGUARD_SERVICE);
        return ok().put("interactive", pm.isInteractive())
            .put("screenOn", pm.isInteractive())
            .put("keyguardLocked", km.isKeyguardLocked())
            .put("keyguardSecure", km.isKeyguardSecure())
            .put("powerSaveMode", pm.isPowerSaveMode());
    }

    // ---------- running processes (best effort) ----------
    public static JSONObject processes(Context c) throws Exception {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        JSONArray arr = new JSONArray();
        List<ActivityManager.RunningAppProcessInfo> list = am.getRunningAppProcesses();
        if (list != null) {
            for (ActivityManager.RunningAppProcessInfo p : list) {
                JSONObject o = new JSONObject().put("process", p.processName)
                    .put("pid", p.pid).put("importance", p.importance);
                JSONArray pkgs = new JSONArray();
                if (p.pkgList != null) for (String s : p.pkgList) pkgs.put(s);
                o.put("packages", pkgs);
                arr.put(o);
            }
        }
        // Android restricts this to own processes for normal apps; say so.
        return ok().put("count", arr.length()).put("processes", arr)
            .put("note", "Android limits apps to their own processes here; use /usage for per-app foreground time");
    }

    // ---------- calendar ----------
    public static JSONObject calendar(Context c, int days, int limit) throws Exception {
        if (!has(c, Manifest.permission.READ_CALENDAR))
            return err("missing permission: READ_CALENDAR — grant Calendar in the KatBridge app Settings");
        long now = System.currentTimeMillis();
        long until = now + Math.max(1, Math.min(90, days)) * 86400000L;
        JSONArray arr = new JSONArray();
        String[] proj = {CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART, CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.CALENDAR_DISPLAY_NAME,
            CalendarContract.Events.DESCRIPTION};
        try (Cursor cur = c.getContentResolver().query(
                CalendarContract.Events.CONTENT_URI, proj,
                CalendarContract.Events.DTSTART + " >= ? AND "
                    + CalendarContract.Events.DTSTART + " <= ?",
                new String[]{String.valueOf(now), String.valueOf(until)},
                CalendarContract.Events.DTSTART + " ASC")) {
            while (cur != null && cur.moveToNext() && arr.length() < limit) {
                arr.put(new JSONObject()
                    .put("title", cur.getString(0))
                    .put("startMs", cur.getLong(1))
                    .put("endMs", cur.getLong(2))
                    .put("location", cur.getString(3) != null ? cur.getString(3) : JSONObject.NULL)
                    .put("allDay", cur.getInt(4) == 1)
                    .put("calendar", cur.getString(5))
                    .put("description", cur.getString(6) != null ? cur.getString(6) : JSONObject.NULL));
            }
        }
        return ok().put("count", arr.length()).put("days", days).put("events", arr);
    }

    // ---------- vibrate patterns ----------
    public static JSONObject vibratePattern(Context c, JSONObject json) throws Exception {
        Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null || !v.hasVibrator()) return err("no vibrator on this device");
        String pattern = json.optString("pattern", "nudge").toLowerCase();
        long[] timings;
        int[] amps;
        switch (pattern) {
            case "heartbeat":
                timings = new long[]{0, 120, 120, 180, 500, 120, 120, 180};
                amps = new int[]{0, 200, 0, 255, 0, 200, 0, 255}; break;
            case "sos":
                timings = new long[]{0, 150, 100, 150, 100, 150, 300,
                    400, 100, 400, 100, 400, 300, 150, 100, 150, 100, 150};
                amps = new int[timings.length];
                for (int i = 0; i < amps.length; i++) amps[i] = i % 2 == 1 ? 255 : 0;
                break;
            case "nudge":
                timings = new long[]{0, 80, 80, 80};
                amps = new int[]{0, 180, 0, 180}; break;
            case "double":
                timings = new long[]{0, 200, 150, 200};
                amps = new int[]{0, 255, 0, 255}; break;
            case "long":
                timings = new long[]{0, 800};
                amps = new int[]{0, 255}; break;
            case "custom": {
                JSONArray t = json.optJSONArray("timings");
                if (t == null || t.length() == 0 || t.length() > 64)
                    return err("custom needs timings array (1-64 ms values, alternating wait/vibrate)");
                timings = new long[t.length()];
                amps = new int[t.length()];
                for (int i = 0; i < t.length(); i++) {
                    timings[i] = Math.max(0, Math.min(5000, t.optLong(i, 0)));
                    amps[i] = i % 2 == 1 ? 255 : 0;
                }
                break;
            }
            case "stop":
                v.cancel();
                return ok().put("pattern", "stop");
            default:
                return err("pattern must be heartbeat, sos, nudge, double, long, custom or stop");
        }
        v.vibrate(VibrationEffect.createWaveform(timings, amps, -1));
        return ok().put("pattern", pattern);
    }
}
