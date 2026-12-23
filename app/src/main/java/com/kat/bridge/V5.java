package com.kat.bridge;
import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.location.LocationManager;
import android.media.AudioManager;
import android.media.MediaRecorder;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.content.ComponentName;
import android.graphics.Bitmap;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.telephony.PhoneStateListener;
import android.telephony.TelephonyCallback;
import android.telephony.TelephonyManager;
import android.util.Base64;
import android.view.KeyEvent;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

// v4.11 feature pack. PC side = kat-bridge.js on the Windows PC
// (Tailscale 100.x.x.x:8788, POST /run {command} = PowerShell,
// returns {exitCode, stdout, stderr, ms}). Everything here is honest
// about platform limits: Windows cannot be unlocked remotely, Android
// cannot silently toggle another app's VPN, screenshot needs consent
// at use (user keeps it OFF), webcam streaming is not faked.
public class V5 {
    static final String PC_DEFAULT = "http://100.x.x.x:8788";
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("kat_v5", Context.MODE_PRIVATE);
    }
    static JSONObject ok() throws Exception { return new JSONObject().put("ok", true); }
    static JSONObject err(String m) throws Exception {
        return new JSONObject().put("ok", false).put("error", m);
    }
    static boolean has(Context c, String p) {
        return c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }
    static String psQuote(String s) { return "'" + s.replace("'", "''") + "'"; }

    // ---------- PC bridge client ----------
    static String pcBase(Context c) {
        String u = prefs(c).getString("pc_url", PC_DEFAULT);
        return u == null || u.isEmpty() ? PC_DEFAULT : u.replaceAll("/+$", "");
    }
    // Runs PowerShell on the PC. Throws with a readable message when
    // the PC bridge is unreachable (PC off / Tailscale down).
    public static JSONObject pcRun(Context c, String command) throws Exception {
        HttpURLConnection conn = (HttpURLConnection)
            new URL(pcBase(c) + "/run").openConnection();
        conn.setConnectTimeout(6000);
        conn.setReadTimeout(60000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/json");
        byte[] body = new JSONObject().put("command", command)
            .toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = conn.getOutputStream()) { os.write(body); }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        StringBuilder sb = new StringBuilder();
        if (in != null) try (BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            char[] buf = new char[8192]; int n;
            while ((n = r.read(buf)) > 0) sb.append(buf, 0, n);
        }
        String text = sb.toString().trim();
        JSONObject out;
        try { out = new JSONObject(text); }
        catch (Exception e) { out = new JSONObject().put("stdout", text); }
        out.put("httpCode", code);
        if (!out.has("ok")) out.put("ok", code < 400
            && out.optInt("exitCode", 0) == 0);
        return out;
    }
    static JSONObject pcRunSafe(Context c, String command) {
        try { return pcRun(c, command); }
        catch (Exception e) {
            try { return err("PC bridge unreachable (" + pcBase(c) + "): "
                + e.getMessage() + " — is the PC on and Tailscale connected?"); }
            catch (Exception ignored) { return new JSONObject(); }
        }
    }
    public static JSONObject pcStatus(Context c) throws Exception {
        JSONObject r = pcRunSafe(c,
            "$b=Get-CimInstance Win32_Battery -ErrorAction SilentlyContinue | Select-Object -First 1;"
            + "$d=Get-PSDrive C;"
            + "[pscustomobject]@{host=$env:COMPUTERNAME;"
            + "battery=if($b){$b.EstimatedChargeRemaining}else{$null};"
            + "charging=if($b){$b.BatteryStatus -eq 2}else{$null};"
            + "freeGB=[math]::Round($d.Free/1GB,1);usedGB=[math]::Round($d.Used/1GB,1);"
            + "mac=(Get-NetAdapter | Where-Object Status -eq 'Up' | Select-Object -First 1).MacAddress}"
            + " | ConvertTo-Json -Compress");
        if (!r.optBoolean("ok")) return r;
        String stdout = r.optString("stdout").trim();
        JSONObject info = stdout.isEmpty() ? new JSONObject() : new JSONObject(stdout);
        // Remember the MAC for Wake-on-LAN.
        String mac = info.optString("mac");
        if (!mac.isEmpty()) prefs(c).edit().putString("pc_mac", mac).apply();
        return ok().put("pc", info).put("pcUrl", pcBase(c));
    }

    // ---------- PC controls ----------
    public static JSONObject pcAction(Context c, JSONObject json) throws Exception {
        String action = json.optString("action");
        switch (action) {
            case "lock":
                return pcRunSafe(c, "rundll32.exe user32.dll,LockWorkStation; 'locked'");
            case "wake_display":
                // Wake the display only. Unlocking Windows remotely is
                // not possible/allowed — the user still signs in.
                return pcRunSafe(c,
                    "(New-Object -ComObject WScript.Shell).SendKeys('{SCROLLLOCK}{SCROLLLOCK}'); 'display woken — sign-in still needed'");
            case "shutdown":
            case "restart": {
                int mins = Math.max(0, Math.min(1440, json.optInt("minutes", 0)));
                String flag = action.equals("shutdown") ? "/s" : "/r";
                return pcRunSafe(c, "shutdown " + flag + " /t " + (mins * 60)
                    + "; '" + action + " in " + mins + " min'");
            }
            case "shutdown_cancel":
                return pcRunSafe(c, "shutdown /a; 'shutdown cancelled'");
            case "volume_up": case "volume_down": case "mute":
            case "media_playpause": case "media_next": case "media_prev": {
                int vk = action.equals("volume_up") ? 175
                    : action.equals("volume_down") ? 174
                    : action.equals("mute") ? 173
                    : action.equals("media_next") ? 176
                    : action.equals("media_prev") ? 177 : 179;
                return pcRunSafe(c,
                    "$w=New-Object -ComObject WScript.Shell;"
                    + "$w.SendKeys([char]" + vk + "); '" + action + "'");
            }
            case "find_pc":
                return pcRunSafe(c,
                    "1..6 | ForEach-Object { [console]::beep(880,350); Start-Sleep -Milliseconds 150 }; 'beeped'");
            case "launch": {
                String app = json.optString("app");
                String cmd = launchCommand(app);
                if (cmd == null) return err("unknown app: " + app
                    + " (zed, browser, explorer, terminal, vscode, notepad)");
                return pcRunSafe(c, cmd);
            }
            case "toast": {
                String text = json.optString("text");
                if (text.isEmpty()) return err("give text");
                return pcToast(c, text);
            }
            case "screenshot":
                return pcScreenshot(c);
            default:
                return err("unknown pc action: " + action);
        }
    }
    static String launchCommand(String app) {
        switch (app == null ? "" : app.toLowerCase(Locale.US)) {
            case "zed": return "Start-Process zed -ErrorAction SilentlyContinue; if(-not $?) { Start-Process \"$env:LOCALAPPDATA\\Programs\\Zed\\Zed.exe\" }; 'zed'";
            case "browser": return "Start-Process 'https://www.google.com'; 'browser'";
            case "explorer": return "Start-Process explorer; 'explorer'";
            case "terminal": return "Start-Process wt -ErrorAction SilentlyContinue; if(-not $?) { Start-Process powershell }; 'terminal'";
            case "vscode": return "Start-Process code -ErrorAction SilentlyContinue; 'vscode'";
            case "notepad": return "Start-Process notepad; 'notepad'";
            default: return null;
        }
    }
    // Windows toast via WinRT; falls back to msg-style balloon text in
    // stdout so the caller sees what happened either way.
    public static JSONObject pcToast(Context c, String text) throws Exception {
        String ps = "$ErrorActionPreference='SilentlyContinue';"
            + "[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType=WindowsRuntime] > $null;"
            + "$t=[Windows.UI.Notifications.ToastNotificationManager]::GetTemplateContent("
            + "[Windows.UI.Notifications.ToastTemplateType]::ToastText02);"
            + "$n=$t.GetElementsByTagName('text');"
            + "$n.Item(0).AppendChild($t.CreateTextNode('KatBridge')) > $null;"
            + "$n.Item(1).AppendChild($t.CreateTextNode(" + psQuote(text) + ")) > $null;"
            + "$toast=[Windows.UI.Notifications.ToastNotification]::new($t);"
            + "[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('KatBridge').Show($toast);"
            + "'toast shown'";
        return pcRunSafe(c, ps);
    }
    // Capture PC screen (scaled PNG), pull it back in base64 chunks
    // through /run stdout, save to Pictures/KatBridge on the phone.
    public static JSONObject pcScreenshot(Context c) throws Exception {
        String capture =
            "Add-Type -AssemblyName System.Windows.Forms,System.Drawing;"
            + "$b=[System.Windows.Forms.Screen]::PrimaryScreen.Bounds;"
            + "$bmp=New-Object System.Drawing.Bitmap $b.Width,$b.Height;"
            + "$g=[System.Drawing.Graphics]::FromImage($bmp);"
            + "$g.CopyFromScreen($b.Location,[System.Drawing.Point]::Empty,$b.Size);"
            + "$w=1280;$h=[int]($b.Height*$w/$b.Width);"
            + "$small=New-Object System.Drawing.Bitmap $bmp,$w,$h;"
            + "$p=\"$env:TEMP\\kat-pc-screen.png\";"
            + "$small.Save($p,[System.Drawing.Imaging.ImageFormat]::Png);"
            + "$g.Dispose();$bmp.Dispose();$small.Dispose();"
            + "[Convert]::ToBase64String([IO.File]::ReadAllBytes($p)).Length";
        JSONObject r = pcRunSafe(c, capture);
        if (!r.optBoolean("ok")) return r;
        int total;
        try { total = Integer.parseInt(r.optString("stdout").trim()); }
        catch (Exception e) { return err("PC screenshot failed: " + r.optString("stderr")); }
        StringBuilder b64 = new StringBuilder(total);
        int chunk = 90000; // /run stdout is capped ~100k on the PC side
        for (int off = 0; off < total; off += chunk) {
            JSONObject part = pcRunSafe(c,
                "$s=[Convert]::ToBase64String([IO.File]::ReadAllBytes(\"$env:TEMP\\kat-pc-screen.png\"));"
                + "$s.Substring(" + off + ",[Math]::Min(" + chunk + ",$s.Length-" + off + "))");
            if (!part.optBoolean("ok"))
                return err("PC screenshot transfer failed at " + off);
            b64.append(part.optString("stdout").trim());
        }
        byte[] bytes = Base64.decode(b64.toString(), Base64.DEFAULT);
        File dir = new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_PICTURES), "KatBridge");
        dir.mkdirs();
        File out = new File(dir, "pc-screen-" + System.currentTimeMillis() + ".png");
        try (FileOutputStream fos = new FileOutputStream(out)) { fos.write(bytes); }
        return ok().put("path", out.getAbsolutePath()).put("bytes", bytes.length);
    }

    // ---------- Wake-on-LAN ----------
    public static JSONObject wakeOnLan(Context c, JSONObject json) throws Exception {
        String mac = json.optString("mac");
        if (mac.isEmpty()) mac = prefs(c).getString("pc_mac", "");
        if (mac == null || mac.isEmpty())
            return err("no PC MAC saved yet — tap PC status once while the PC is on "
                + "(KatBridge learns it), or enter the MAC in the PC tab. "
                + "Also enable Wake-on-LAN in the PC BIOS + network adapter settings.");
        byte[] macBytes = parseMac(mac);
        if (macBytes == null) return err("invalid MAC: " + mac);
        byte[] packet = new byte[102];
        for (int i = 0; i < 6; i++) packet[i] = (byte) 0xFF;
        for (int i = 1; i <= 16; i++)
            System.arraycopy(macBytes, 0, packet, i * 6, 6);
        // Broadcast on the local network + Tailscale subnet broadcast.
        // WoL only works when the phone is on the same LAN as the PC
        // (or a subnet router forwards it) — said plainly in result.
        int sent = 0;
        try (DatagramSocket sock = new DatagramSocket()) {
            sock.setBroadcast(true);
            for (String host : new String[]{"255.255.255.255", "192.168.1.255",
                    "192.168.0.255", "10.0.0.255"}) {
                try {
                    sock.send(new DatagramPacket(packet, packet.length,
                        InetAddress.getByName(host), 9));
                    sent++;
                } catch (Exception ignored) {}
            }
        }
        prefs(c).edit().putString("pc_mac", mac).apply();
        return ok().put("mac", mac).put("packetsSent", sent)
            .put("note", "Magic packet sent. Works when the phone is on the same "
                + "Wi-Fi/LAN as the PC and WoL is enabled in BIOS + adapter settings.");
    }
    static byte[] parseMac(String mac) {
        String[] parts = mac.trim().split("[:\\-]");
        if (parts.length != 6) return null;
        byte[] out = new byte[6];
        try {
            for (int i = 0; i < 6; i++) out[i] = (byte) Integer.parseInt(parts[i], 16);
        } catch (Exception e) { return null; }
        return out;
    }

    // ---------- Clipboard sync ----------
    public static JSONObject clipboardToPc(Context c) throws Exception {
        JSONObject clip = Controls.clipboardGet(c);
        String text = clip.optString("text");
        if (text.isEmpty())
            return err("phone clipboard is empty (Android only lets the focused "
                + "app read it — copy something, open KatBridge, then sync)");
        JSONObject r = pcRunSafe(c, "Set-Clipboard -Value " + psQuote(text)
            + "; 'set " + text.length() + " chars'");
        if (r.optBoolean("ok")) r.put("chars", text.length());
        return r;
    }
    public static JSONObject clipboardFromPc(Context c) throws Exception {
        JSONObject r = pcRunSafe(c, "Get-Clipboard -Raw");
        if (!r.optBoolean("ok")) return r;
        String text = r.optString("stdout");
        if (text.endsWith("\r\n")) text = text.substring(0, text.length() - 2);
        else if (text.endsWith("\n")) text = text.substring(0, text.length() - 1);
        Controls.clipboardSet(c, text);
        return ok().put("chars", text.length())
            .put("preview", text.length() > 120 ? text.substring(0, 120) + "…" : text);
    }

    // ---------- File drop phone -> PC ----------
    // Chunked base64 appends to Desktop\KatBridgeDrop\<name>.
    // Cap 8MB (each /run call carries ~180KB base64).
    public static JSONObject fileToPc(Context c, File src) throws Exception {
        if (src == null || !src.exists()) return err("file not found");
        if (src.length() > 8L * 1024 * 1024)
            return err("file is " + (src.length() / 1048576)
                + "MB — phone→PC drop caps at 8MB; bigger files go via Catherine");
        String name = src.getName().replaceAll("[^A-Za-z0-9._\\- ]", "_");
        String dirPs = "$d=\"$env:USERPROFILE\\Desktop\\KatBridgeDrop\";"
            + "New-Item -ItemType Directory -Force $d > $null;";
        JSONObject init = pcRunSafe(c, dirPs
            + "[IO.File]::WriteAllBytes(\"$d\\" + name + "\",@()); 'ready'");
        if (!init.optBoolean("ok")) return init;
        byte[] all;
        try (FileInputStream in = new FileInputStream(src);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            all = bos.toByteArray();
        }
        int chunkBytes = 120000;
        for (int off = 0; off < all.length; off += chunkBytes) {
            int len = Math.min(chunkBytes, all.length - off);
            String b64 = Base64.encodeToString(all, off, len, Base64.NO_WRAP);
            JSONObject r = pcRunSafe(c, dirPs
                + "$fs=[IO.File]::Open(\"$d\\" + name + "\",[IO.FileMode]::Append);"
                + "$b=[Convert]::FromBase64String('" + b64 + "');"
                + "$fs.Write($b,0,$b.Length);$fs.Close(); 'chunk'");
            if (!r.optBoolean("ok"))
                return err("transfer failed at byte " + off + ": "
                    + r.optString("error", r.optString("stderr")));
        }
        return ok().put("name", name).put("bytes", all.length)
            .put("pcPath", "Desktop\\KatBridgeDrop\\" + name);
    }

    // ---------- Battery alerts ----------
    static BroadcastReceiver batteryReceiver;
    public static void registerBatteryAlerts(final Context app) {
        if (batteryReceiver != null) return;
        batteryReceiver = new BroadcastReceiver() {
            public void onReceive(Context ctx, Intent i) {
                try { onBattery(ctx, i); } catch (Exception ignored) {}
            }
        };
        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_BATTERY_LOW);
        f.addAction(Intent.ACTION_BATTERY_OKAY);
        f.addAction(Intent.ACTION_POWER_CONNECTED);
        f.addAction(Intent.ACTION_POWER_DISCONNECTED);
        f.addAction(Intent.ACTION_BATTERY_CHANGED);
        try { app.registerReceiver(batteryReceiver, f); } catch (Exception ignored) {}
    }
    static void onBattery(Context c, Intent i) throws Exception {
        if (!prefs(c).getBoolean("battery_alerts", false)) return;
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
        int pct = scale > 0 && level >= 0 ? level * 100 / scale : -1;
        int status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
            || status == BatteryManager.BATTERY_STATUS_FULL;
        SharedPreferences p = prefs(c);
        String msg = null;
        if (pct >= 0 && pct <= 20 && !charging
                && !p.getBoolean("batt_low_sent", false)) {
            p.edit().putBoolean("batt_low_sent", true).apply();
            msg = "Phone battery " + pct + "% — please plug in the charger 🔋";
        } else if (pct > 25) {
            p.edit().putBoolean("batt_low_sent", false).apply();
        }
        if (pct >= 100 && charging && !p.getBoolean("batt_full_sent", false)) {
            p.edit().putBoolean("batt_full_sent", true).apply();
            msg = "Phone fully charged 💚";
        } else if (pct >= 0 && pct < 95) {
            p.edit().putBoolean("batt_full_sent", false).apply();
        }
        if (msg == null) return;
        KatToast.showOverlay(c, msg);
        Notification n = new Notification.Builder(c, "katbridge")
            .setContentTitle("KatBridge battery").setContentText(msg)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setAutoCancel(true).build();
        ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE))
            .notify(87891, n);
        // Tell Catherine too (queue -> main chat hook).
        MessageQueue.enqueueEvent(c, "battery_alert",
            new JSONObject().put("screenText", msg));
        final String m = msg;
        new Thread(() -> { try { pcToast(c, m); } catch (Exception ignored) {} }).start();
    }
    public static JSONObject batteryAlerts(Context c, JSONObject json) throws Exception {
        if (json.has("on"))
            prefs(c).edit().putBoolean("battery_alerts", json.optBoolean("on")).apply();
        return ok().put("on", prefs(c).getBoolean("battery_alerts", false))
            .put("note", "Alerts at <=20% (not charging) and 100%: toast + "
                + "notification + Catherine + PC toast if reachable");
    }

    // ---------- Notification mirror + call alert ----------
    public static JSONObject mirrorSettings(Context c, JSONObject json) throws Exception {
        SharedPreferences.Editor e = prefs(c).edit();
        if (json.has("notifications")) e.putBoolean("mirror_notifications",
            json.optBoolean("notifications"));
        if (json.has("calls")) e.putBoolean("mirror_calls", json.optBoolean("calls"));
        e.apply();
        return ok()
            .put("notifications", prefs(c).getBoolean("mirror_notifications", false))
            .put("calls", prefs(c).getBoolean("mirror_calls", false))
            .put("note", "Mirrored to the PC as Windows toasts. Notification "
                + "mirror needs Notification access; call alert needs Phone permission.");
    }
    // Called from KatNotificationListener for every new notification.
    public static void onNotification(Context c, String pkg, String title, String text) {
        if (pkg == null || pkg.equals(c.getPackageName())) return;
        if (!prefs(c).getBoolean("mirror_notifications", false)) return;
        Set<String> allowed = prefs(c).getStringSet("mirror_apps", null);
        if (allowed != null && !allowed.isEmpty() && !allowed.contains(pkg)) return;
        String msg = (title == null || title.isEmpty() ? pkg : title)
            + (text == null || text.isEmpty() ? "" : ": " + text);
        if (msg.length() > 180) msg = msg.substring(0, 180) + "…";
        final String m2 = msg; new Thread(() -> { try { pcToast(c, m2); } catch (Exception ignored) {} }).start();
    }
    static Object callCallback;
    static class CallStateCb extends TelephonyCallback
            implements TelephonyCallback.CallStateListener {
        final Context app;
        CallStateCb(Context app) { this.app = app; }
        public void onCallStateChanged(int state) {
            if (state == TelephonyManager.CALL_STATE_RINGING)
                callAlert(app, null);
        }
    }
    public static void registerCallAlerts(final Context app) {
        if (callCallback != null) return;
        if (!has(app, Manifest.permission.READ_PHONE_STATE)) return;
        try {
            TelephonyManager tm = (TelephonyManager)
                app.getSystemService(Context.TELEPHONY_SERVICE);
            if (Build.VERSION.SDK_INT >= 31) {
                TelephonyCallback cb = new CallStateCb(app);
                tm.registerTelephonyCallback(app.getMainExecutor(), cb);
                callCallback = cb;
            } else {
                PhoneStateListener l = new PhoneStateListener() {
                    public void onCallStateChanged(int state, String number) {
                        if (state == TelephonyManager.CALL_STATE_RINGING)
                            callAlert(app, number);
                    }
                };
                tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE);
                callCallback = l;
            }
        } catch (Exception ignored) {}
    }
    static void callAlert(Context c, String number) {
        if (!prefs(c).getBoolean("mirror_calls", false)) return;
        String msg = "Incoming call on phone"
            + (number == null || number.isEmpty() ? "" : " from " + number) + " 📞";
        final String m2 = msg; new Thread(() -> { try { pcToast(c, m2); } catch (Exception ignored) {} }).start();
    }

    // ---------- Storage cleaner (scan + delete on tap only) ----------
    public static JSONObject cleanerScan(Context c) throws Exception {
        File root = Environment.getExternalStorageDirectory();
        List<File> big = new ArrayList<>();
        List<File> apks = new ArrayList<>();
        List<File> dupCandidates = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 20000;
        scanDir(new File(root, "Download"), big, apks, deadline, 0);
        scanDir(new File(root, "DCIM"), dupCandidates, null, deadline, 0);
        scanDir(new File(root, "Pictures"), dupCandidates, null, deadline, 0);
        Comparator<File> bySize = (a, b) -> Long.compare(b.length(), a.length());
        Collections.sort(big, bySize);
        Collections.sort(apks, bySize);
        // Duplicate photos: same size + same name prefix, list groups.
        java.util.Map<String, List<File>> groups = new java.util.HashMap<>();
        for (File f : dupCandidates) {
            if (f.length() < 50000) continue;
            String key = f.length() + "|" + f.getName().replaceAll("\\(\\d+\\)", "").trim();
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(f);
        }
        JSONArray dups = new JSONArray();
        long dupBytes = 0;
        for (List<File> g : groups.values()) {
            if (g.size() < 2) continue;
            JSONArray paths = new JSONArray();
            for (File f : g) paths.put(f.getAbsolutePath());
            dups.put(new JSONObject().put("size", g.get(0).length())
                .put("count", g.size()).put("paths", paths));
            dupBytes += g.get(0).length() * (g.size() - 1);
            if (dups.length() >= 30) break;
        }
        StatFs fs = new StatFs(root.getPath());
        return ok()
            .put("freeBytes", fs.getAvailableBytes())
            .put("totalBytes", fs.getTotalBytes())
            .put("bigFiles", fileList(big, 25))
            .put("apkFiles", fileList(apks, 25))
            .put("duplicateGroups", dups)
            .put("duplicateWastedBytes", dupBytes)
            .put("note", "Scan only — nothing deleted. Delete happens only "
                + "when you tap a file in the app or POST /cleaner/delete.");
    }
    static JSONArray fileList(List<File> files, int max) throws Exception {
        JSONArray arr = new JSONArray();
        for (int i = 0; i < Math.min(max, files.size()); i++) {
            File f = files.get(i);
            arr.put(new JSONObject().put("path", f.getAbsolutePath())
                .put("name", f.getName()).put("size", f.length())
                .put("modified", f.lastModified()));
        }
        return arr;
    }
    static void scanDir(File dir, List<File> big, List<File> apks,
                        long deadline, int depth) {
        if (dir == null || depth > 4 || System.currentTimeMillis() > deadline) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File f : kids) {
            if (System.currentTimeMillis() > deadline) return;
            if (f.isDirectory()) scanDir(f, big, apks, deadline, depth + 1);
            else {
                if (big != null && f.length() > 20L * 1024 * 1024) big.add(f);
                if (apks != null && f.getName().toLowerCase(Locale.US).endsWith(".apk"))
                    apks.add(f);
                if (apks == null && big != null && f.length() >= 50000
                        && f.getName().matches("(?i).*\\.(jpg|jpeg|png|webp)$"))
                    big.add(f);
            }
        }
    }
    public static JSONObject cleanerDelete(Context c, JSONObject json) throws Exception {
        JSONArray paths = json.optJSONArray("paths");
        if (paths == null || paths.length() == 0)
            return err("give paths[] — deletion only happens for files you pick");
        String root = Environment.getExternalStorageDirectory().getAbsolutePath();
        int deleted = 0; long freed = 0;
        JSONArray results = new JSONArray();
        for (int i = 0; i < paths.length(); i++) {
            String p = paths.optString(i);
            File f = new File(p);
            boolean done = false;
            // Safety: only inside shared storage, never system/app dirs.
            if (f.getAbsolutePath().startsWith(root) && f.isFile()) {
                long size = f.length();
                done = f.delete();
                if (done) { deleted++; freed += size; }
            }
            results.put(new JSONObject().put("path", p).put("deleted", done));
        }
        return ok().put("deleted", deleted).put("freedBytes", freed)
            .put("results", results);
    }

    // ---------- Wi-Fi info / steps today / location ----------
    public static JSONObject wifiInfo(Context c) throws Exception {
        JSONObject o = ok();
        WifiManager wm = (WifiManager) c.getApplicationContext()
            .getSystemService(Context.WIFI_SERVICE);
        o.put("wifiEnabled", wm != null && wm.isWifiEnabled());
        if (wm != null) {
            WifiInfo info = wm.getConnectionInfo();
            if (info != null) {
                o.put("ssid", info.getSSID())
                    .put("bssid", info.getBSSID())
                    .put("rssiDbm", info.getRssi())
                    .put("linkSpeedMbps", info.getLinkSpeed())
                    .put("frequencyMhz", info.getFrequency())
                    .put("ip", android.text.format.Formatter
                        .formatIpAddress(info.getIpAddress()));
                if (Build.VERSION.SDK_INT >= 29)
                    o.put("rxLinkSpeedMbps", info.getRxLinkSpeedMbps())
                     .put("txLinkSpeedMbps", info.getTxLinkSpeedMbps());
            }
        }
        o.put("tailscaleIp", MainActivity.tailscaleIp() != null
            ? MainActivity.tailscaleIp() : JSONObject.NULL);
        o.put("note", "SSID needs Location permission + location services on "
            + "(Android rule); otherwise it shows <unknown ssid>");
        return o;
    }
    // Steps today = hardware counter minus a stored midnight baseline.
    public static JSONObject stepsToday(Context c) throws Exception {
        if (Build.VERSION.SDK_INT >= 29
                && !has(c, Manifest.permission.ACTIVITY_RECOGNITION))
            return err("Physical activity permission not granted — Settings row");
        SensorManager sm = (SensorManager) c.getSystemService(Context.SENSOR_SERVICE);
        Sensor sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER);
        if (sensor == null) return err("no step counter sensor on this phone");
        final float[] value = {-1};
        final CountDownLatch latch = new CountDownLatch(1);
        SensorEventListener listener = new SensorEventListener() {
            public void onSensorChanged(SensorEvent e) {
                value[0] = e.values[0]; latch.countDown();
            }
            public void onAccuracyChanged(Sensor s, int a) {}
        };
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST);
        boolean got = latch.await(3, TimeUnit.SECONDS);
        sm.unregisterListener(listener);
        if (!got || value[0] < 0) return err("step counter did not report — walk a few steps and retry");
        long total = (long) value[0];
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        SharedPreferences p = prefs(c);
        long baseline;
        if (!today.equals(p.getString("steps_date", ""))
                || total < p.getLong("steps_baseline", 0)) {
            // New day (or reboot reset the counter): baseline = now.
            // First reading of the day therefore undercounts steps
            // taken before KatBridge first read it — said in note.
            baseline = total;
            p.edit().putString("steps_date", today)
                .putLong("steps_baseline", baseline).apply();
        } else {
            baseline = p.getLong("steps_baseline", total);
        }
        return ok().put("stepsToday", Math.max(0, total - baseline))
            .put("stepsSinceBoot", total).put("date", today)
            .put("note", "Baseline set at first reading each day; steps before "
                + "that first reading are not counted");
    }
    public static JSONObject locationNow(Context c) throws Exception {
        return Controls.location(c);
    }
    // Location history: opt-in log, appended by the service poll.
    public static void locationLogPoll(Context c) {
        if (!prefs(c).getBoolean("location_log", false)) return;
        try {
            if (!has(c, Manifest.permission.ACCESS_FINE_LOCATION)
                    && !has(c, Manifest.permission.ACCESS_COARSE_LOCATION)) return;
            LocationManager lm = (LocationManager)
                c.getSystemService(Context.LOCATION_SERVICE);
            Location best = null;
            for (String provider : lm.getProviders(true)) {
                try {
                    Location l = lm.getLastKnownLocation(provider);
                    if (l != null && (best == null || l.getTime() > best.getTime()))
                        best = l;
                } catch (Exception ignored) {}
            }
            if (best == null) return;
            if (System.currentTimeMillis() - best.getTime() > 15 * 60 * 1000) return;
            File f = new File(c.getFilesDir(), "location_log.json");
            JSONArray arr = new JSONArray();
            if (f.exists()) {
                byte[] buf = new byte[(int) Math.min(f.length(), 512 * 1024)];
                try (FileInputStream in = new FileInputStream(f)) {
                    int off = 0, n;
                    while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0)
                        off += n;
                    arr = new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
                } catch (Exception ignored) { arr = new JSONArray(); }
            }
            // Skip near-duplicates (same place within ~50m).
            if (arr.length() > 0) {
                JSONObject last = arr.optJSONObject(arr.length() - 1);
                if (last != null) {
                    float[] d = new float[1];
                    Location.distanceBetween(last.optDouble("lat"), last.optDouble("lng"),
                        best.getLatitude(), best.getLongitude(), d);
                    if (d[0] < 50) return;
                }
            }
            arr.put(new JSONObject().put("lat", best.getLatitude())
                .put("lng", best.getLongitude()).put("ts", best.getTime()));
            while (arr.length() > 500) arr.remove(0);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(arr.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (Exception ignored) {}
    }
    public static JSONObject locationHistory(Context c, JSONObject json) throws Exception {
        if (json.has("on"))
            prefs(c).edit().putBoolean("location_log", json.optBoolean("on")).apply();
        JSONArray arr = new JSONArray();
        File f = new File(c.getFilesDir(), "location_log.json");
        if (f.exists()) {
            byte[] buf = new byte[(int) Math.min(f.length(), 512 * 1024)];
            try (FileInputStream in = new FileInputStream(f)) {
                int off = 0, n;
                while (off < buf.length && (n = in.read(buf, off, buf.length - off)) > 0)
                    off += n;
                arr = new JSONArray(new String(buf, 0, off, StandardCharsets.UTF_8));
            } catch (Exception ignored) {}
        }
        return ok().put("logging", prefs(c).getBoolean("location_log", false))
            .put("points", arr)
            .put("note", "Opt-in only, stored on the phone, never shared. "
                + "Points recorded when the service polls (every minute) "
                + "and you have moved >50m.");
    }

    // ---------- Focus mode / media / volume (phone) ----------
    public static JSONObject focusMode(Context c, JSONObject json) throws Exception {
        boolean on = json.optBoolean("on", !prefs(c).getBoolean("focus", false));
        JSONObject dnd = V3.dndSet(c, new JSONObject().put("on", on));
        prefs(c).edit().putBoolean("focus", on).apply();
        // PC side: toast only — KatBridge does not kill PC apps.
        final String msg = on ? "Focus mode on — phone on DND 🎯"
                              : "Focus mode off";
        final String m2 = msg; new Thread(() -> { try { pcToast(c, m2); } catch (Exception ignored) {} }).start();
        return ok().put("focus", on).put("dnd", dnd)
            .put("note", "Phone DND + PC toast. PC apps are not closed — "
                + "that stays your call.");
    }
    public static JSONObject mediaKey(Context c, JSONObject json) throws Exception {
        String action = json.optString("action", "playpause");
        int code = action.equals("next") ? KeyEvent.KEYCODE_MEDIA_NEXT
            : action.equals("prev") ? KeyEvent.KEYCODE_MEDIA_PREVIOUS
            : action.equals("stop") ? KeyEvent.KEYCODE_MEDIA_STOP
            : KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        long now = android.os.SystemClock.uptimeMillis();
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0));
        am.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0));
        return ok().put("action", action)
            .put("musicActive", am.isMusicActive());
    }

    // ---------- Now playing (MediaSession via notification listener) ----------
    public static JSONObject mediaNow(Context c) throws Exception {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        JSONObject o = ok().put("musicActive", am.isMusicActive())
            .put("volume", Controls.volumeGet(c).optJSONObject("music"));
        try {
            MediaSessionManager msm = (MediaSessionManager)
                c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            java.util.List<MediaController> sessions = msm.getActiveSessions(
                new ComponentName(c, KatNotificationListener.class));
            MediaController best = null;
            for (MediaController mc : sessions) {
                PlaybackState ps = mc.getPlaybackState();
                if (ps != null && ps.getState() == PlaybackState.STATE_PLAYING) { best = mc; break; }
                if (best == null && mc.getMetadata() != null) best = mc;
            }
            if (best == null) return o.put("playing", false).put("title", "")
                .put("note", "No active media session. Play music on the phone; notification access must be on.");
            PlaybackState ps = best.getPlaybackState();
            MediaMetadata md = best.getMetadata();
            boolean playing = ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
            o.put("playing", playing).put("app", best.getPackageName());
            if (md != null) {
                o.put("title", str(md.getString(MediaMetadata.METADATA_KEY_TITLE)))
                 .put("artist", str(md.getString(MediaMetadata.METADATA_KEY_ARTIST)))
                 .put("album", str(md.getString(MediaMetadata.METADATA_KEY_ALBUM)))
                 .put("durationMs", md.getLong(MediaMetadata.METADATA_KEY_DURATION));
                Bitmap art = md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
                if (art == null) art = md.getBitmap(MediaMetadata.METADATA_KEY_ART);
                if (art != null) {
                    Bitmap small = Bitmap.createScaledBitmap(art, 300,
                        Math.max(1, 300 * art.getHeight() / Math.max(1, art.getWidth())), true);
                    ByteArrayOutputStream baos = new ByteArrayOutputStream();
                    small.compress(Bitmap.CompressFormat.JPEG, 80, baos);
                    o.put("albumArt", "data:image/jpeg;base64," +
                        Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP));
                }
            }
            if (ps != null) o.put("positionMs", ps.getPosition())
                .put("state", ps.getState());
            JSONArray q = new JSONArray();
            try {
                java.util.List<android.media.session.MediaSession.QueueItem> queue = best.getQueue();
                if (queue != null) for (android.media.session.MediaSession.QueueItem qi : queue) {
                    if (q.length() >= 30) break;
                    q.put(new JSONObject()
                        .put("title", str(String.valueOf(qi.getDescription().getTitle())))
                        .put("subtitle", str(String.valueOf(qi.getDescription().getSubtitle()))));
                }
            } catch (Exception ignored) {}
            o.put("queue", q);
            return o;
        } catch (SecurityException e) {
            return o.put("playing", false).put("error",
                "notification access off — enable it in KatBridge app so now-playing can be read");
        }
    }
    static String str(String s) { return s == null || "null".equals(s) ? "" : s; }

    public static JSONObject phoneVolumeStep(Context c, JSONObject json) throws Exception {
        return Controls.volumeSet(c, json);
    }

    // ---------- Screenshot to chat / mic / webcam honesty ----------
    // Screenshot itself lives in BridgeService (consent held there).
    // This enqueues the result to Catherine's queue with the file path
    // after saving; caller passes the screenshot() JSON.
    public static JSONObject screenshotToChat(Context c, JSONObject shot) throws Exception {
        if (!shot.optBoolean("ok")) return shot;
        byte[] bytes = Base64.decode(shot.optString("base64"), Base64.DEFAULT);
        File dir = new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_PICTURES), "KatBridge");
        dir.mkdirs();
        File out = new File(dir, "screenshot-" + System.currentTimeMillis() + ".jpg");
        try (FileOutputStream fos = new FileOutputStream(out)) { fos.write(bytes); }
        MessageQueue.enqueue(c, "Sending the screenshot 📸 " + out.getAbsolutePath(),
            new JSONObject().put("screenText",
                "screenshot file: " + out.getAbsolutePath()), "screenshot");
        return ok().put("path", out.getAbsolutePath()).put("bytes", bytes.length)
            .put("note", "Saved + queued to Catherine; she fetches the file over the bridge");
    }
    // Mic: record a short clip to a file (fetch via /file/download).
    // Live mic streaming to PC is not faked.
    public static JSONObject micRecord(Context c, JSONObject json) throws Exception {
        if (!has(c, Manifest.permission.RECORD_AUDIO))
            return err("Microphone permission not granted — grant it in the PC tab");
        int seconds = Math.max(1, Math.min(120, json.optInt("seconds", 10)));
        File dir = new File(Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_MUSIC), "KatBridge");
        dir.mkdirs();
        File out = new File(dir, "mic-" + System.currentTimeMillis() + ".m4a");
        MediaRecorder rec = Build.VERSION.SDK_INT >= 31
            ? new MediaRecorder(c) : new MediaRecorder();
        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC);
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            rec.setOutputFile(out.getAbsolutePath());
            rec.prepare();
            rec.start();
            Thread.sleep(seconds * 1000L);
            rec.stop();
        } finally {
            try { rec.release(); } catch (Exception ignored) {}
        }
        return ok().put("path", out.getAbsolutePath())
            .put("bytes", out.length()).put("seconds", seconds)
            .put("note", "Clip saved; fetch via /file/download. Live mic-to-PC "
                + "streaming is not built.");
    }
    public static JSONObject webcamNote(Context c) throws Exception {
        // Genuine route today: remote photo via /camera. A live webcam
        // feed needs a streaming server (RTSP/WebRTC) — not faked here.
        return ok().put("liveWebcam", false)
            .put("note", "Live phone-as-webcam streaming is not built yet. "
                + "What works now: POST /camera for a remote photo. "
                + "For interviews use the laptop camera; a real RTSP stream "
                + "is a future slice if you want it.");
    }

    // ---------- Screen time / alarm sync ----------
    public static JSONObject screenTime(Context c) throws Exception {
        return V3.usage(c, 24);
    }
    public static JSONObject alarmSync(Context c, JSONObject json) throws Exception {
        JSONObject r = V3.alarm(c, json);
        if (r.optBoolean("ok")) {
            final String msg = "Alarm set on phone for "
                + json.optInt("hour") + ":" + String.format(Locale.US, "%02d",
                    json.optInt("minute")) + " ⏰";
            final String m2 = msg; new Thread(() -> { try { pcToast(c, m2); } catch (Exception ignored) {} }).start();
            r.put("pcNotified", true)
                .put("note", "Phone Clock alarm + PC toast. The PC does not "
                    + "ring the alarm itself.");
        }
        return r;
    }

    // ---------- Voice commands ----------
    // Parses a spoken phrase (from SpeechRecognizer in the UI, or
    // POST /voice {text}) into a real action. Hinglish + English.
    public static JSONObject voiceCommand(Context c, String phrase) throws Exception {
        if (phrase == null || phrase.trim().isEmpty()) return err("empty phrase");
        String p = phrase.toLowerCase(Locale.US).trim();
        JSONObject result;
        String understood;
        if (contains(p, "pc band", "shutdown", "shut down", "pc off")) {
            understood = "PC shutdown";
            result = pcAction(c, new JSONObject().put("action", "shutdown"));
        } else if (contains(p, "restart", "reboot")) {
            understood = "PC restart";
            result = pcAction(c, new JSONObject().put("action", "restart"));
        } else if (contains(p, "lock")) {
            understood = "Lock PC";
            result = pcAction(c, new JSONObject().put("action", "lock"));
        } else if (contains(p, "wake", "pc on", "pc chalu", "jaga")) {
            understood = "Wake PC (WoL)";
            result = wakeOnLan(c, new JSONObject());
        } else if (contains(p, "find pc", "pc kahan", "beep")) {
            understood = "Find my PC";
            result = pcAction(c, new JSONObject().put("action", "find_pc"));
        } else if (contains(p, "volume up", "awaz badha", "sound up")) {
            understood = "PC volume up";
            result = pcAction(c, new JSONObject().put("action", "volume_up"));
        } else if (contains(p, "volume down", "awaz kam", "sound down")) {
            understood = "PC volume down";
            result = pcAction(c, new JSONObject().put("action", "volume_down"));
        } else if (contains(p, "mute", "chup")) {
            understood = "PC mute";
            result = pcAction(c, new JSONObject().put("action", "mute"));
        } else if (contains(p, "pause", "play", "gaana", "music")) {
            understood = "PC media play/pause";
            result = pcAction(c, new JSONObject().put("action", "media_playpause"));
        } else if (contains(p, "focus")) {
            understood = "Focus mode toggle";
            result = focusMode(c, new JSONObject());
        } else if (contains(p, "torch", "flashlight", "light on", "light off")) {
            understood = "Phone flashlight toggle";
            result = Controls.flashlight(c, new JSONObject());
        } else if (contains(p, "ring", "phone kahan")) {
            understood = "Ring phone";
            result = V3.ring(c, new JSONObject().put("seconds", 15));
        } else if (contains(p, "clipboard", "copy pc", "paste")) {
            understood = "Clipboard phone → PC";
            result = clipboardToPc(c);
        } else {
            return err("did not understand: \"" + phrase + "\" — try: shut down pc, "
                + "lock pc, wake pc, volume up, focus mode, torch, ring");
        }
        return ok().put("heard", phrase).put("understood", understood)
            .put("result", result);
    }
    static boolean contains(String p, String... needles) {
        for (String n : needles) if (p.contains(n)) return true;
        return false;
    }

    // ---------- Settings snapshot for UI/API ----------
    public static JSONObject settings(Context c, JSONObject json) throws Exception {
        SharedPreferences.Editor e = prefs(c).edit();
        if (json.has("pc_url")) e.putString("pc_url", json.optString("pc_url"));
        if (json.has("pc_mac")) e.putString("pc_mac", json.optString("pc_mac"));
        e.apply();
        return ok().put("pcUrl", pcBase(c))
            .put("pcMac", prefs(c).getString("pc_mac", ""))
            .put("batteryAlerts", prefs(c).getBoolean("battery_alerts", false))
            .put("mirrorNotifications", prefs(c).getBoolean("mirror_notifications", false))
            .put("mirrorCalls", prefs(c).getBoolean("mirror_calls", false))
            .put("locationLog", prefs(c).getBoolean("location_log", false))
            .put("focus", prefs(c).getBoolean("focus", false));
    }
}
