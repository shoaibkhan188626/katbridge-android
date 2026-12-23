package com.kat.bridge;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.Enumeration;

// v4.10: Tailscale state detection + launch.
//
// Honest Android limit: no normal app can silently start or stop
// another app's VPN. That needs the user's tap inside the VPN app
// (or device-owner / always-on VPN policy, which KatBridge is not).
// So KatBridge does the best legitimate thing: detect whether
// Tailscale is actually connected, and when the bridge is started /
// stopped and Tailscale needs the opposite state, open the Tailscale
// app for the user with a toast explaining the one tap left to do.
public class TailscaleHelper {
    public static final String PACKAGE = "com.tailscale.ipn";

    public static boolean isInstalled(Context c) {
        try {
            c.getPackageManager().getPackageInfo(PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Exception e) {
            return false;
        }
    }

    // v5.1 verified Tailscale detection. A 100.64.0.0/10 (CGNAT)
    // address alone proves nothing: other VPNs (e.g. Windscribe)
    // also assign tunnel addresses in that range, and Android allows
    // only one VPN at a time, so the address present may belong to a
    // different VPN entirely. Tailscale interfaces also carry an
    // IPv6 address in fd7a:115c:a1e0::/48, which other VPNs do not
    // use; an interface with both is verified Tailscale. As a
    // fallback (tailnets with IPv6 disabled), the user can trust the
    // current address once in Settings; it is then remembered and
    // matched exactly.
    static boolean isCgnat(InetAddress a) {
        if (!(a instanceof Inet4Address)) return false;
        byte[] x = a.getAddress();
        int first = x[0] & 0xff, second = x[1] & 0xff;
        return first == 100 && second >= 64 && second <= 127;
    }
    static boolean isTailscaleV6(InetAddress a) {
        byte[] x = a.getAddress();
        return x.length == 16
            && (x[0] & 0xff) == 0xfd && (x[1] & 0xff) == 0x7a
            && (x[2] & 0xff) == 0x11 && (x[3] & 0xff) == 0x5c
            && (x[4] & 0xff) == 0xa1 && (x[5] & 0xff) == 0xe0;
    }
    // Returns {verifiedIp, anyCgnatIp} (either may be null).
    static String[] scan() {
        String verified = null, any = null;
        try {
            Enumeration<NetworkInterface> ifs =
                NetworkInterface.getNetworkInterfaces();
            while (ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                String v4 = null; boolean tsV6 = false;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (isCgnat(a)) v4 = a.getHostAddress();
                    if (isTailscaleV6(a)) tsV6 = true;
                }
                if (v4 != null) {
                    if (any == null) any = v4;
                    if (tsV6) verified = v4;
                }
            }
        } catch (Exception ignored) {}
        return new String[]{verified, any};
    }
    public static String knownIp(Context c) {
        return c.getSharedPreferences("kat_security", Context.MODE_PRIVATE)
            .getString("known_tailscale_ip", null);
    }
    // Verified Tailscale IPv4, or null. Remembers verified addresses.
    public static String tailscaleIp(Context c) {
        String[] s = scan();
        if (s[0] != null) {
            if (c != null && !s[0].equals(knownIp(c)))
                c.getSharedPreferences("kat_security",
                        Context.MODE_PRIVATE).edit()
                    .putString("known_tailscale_ip", s[0]).apply();
            return s[0];
        }
        String known = c != null ? knownIp(c) : null;
        if (known != null && known.equals(s[1])) return known;
        return null;
    }
    // No-context variant: verified-by-interface only.
    public static String tailscaleIp() { return scan()[0]; }
    // A CGNAT address that is NOT verified Tailscale: almost
    // certainly another VPN. Never trusted for binding.
    public static String unverifiedVpnIp(Context c) {
        String[] s = scan();
        if (s[1] == null) return null;
        if (s[1].equals(s[0])) return null;
        if (s[1].equals(knownIp(c))) return null;
        return s[1];
    }
    // User explicitly trusts the current VPN address as Tailscale
    // (Settings). Returns the trusted address or null.
    public static String trustCurrentAddress(Context c) {
        String ip = unverifiedVpnIp(c);
        if (ip == null) ip = scan()[1];
        if (ip != null)
            c.getSharedPreferences("kat_security", Context.MODE_PRIVATE)
                .edit().putString("known_tailscale_ip", ip).apply();
        return ip;
    }

    // Any VPN transport currently up (could be a different VPN app —
    // diagnostic only; tailscaleIp() is the Tailscale-specific check).
    public static boolean isAnyVpnActive(Context c) {
        try {
            ConnectivityManager cm = (ConnectivityManager)
                c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities caps = cm.getNetworkCapabilities(n);
                if (caps != null
                        && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
                    return true;
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static boolean isConnected() {
        return tailscaleIp() != null;
    }
    public static boolean isConnected(Context c) {
        return tailscaleIp(c) != null;
    }

    // Open the Tailscale app so the user can connect/disconnect with
    // one tap. Returns false if it is not installed / cannot launch.
    public static boolean launch(Context c) {
        try {
            Intent i = c.getPackageManager().getLaunchIntentForPackage(PACKAGE);
            if (i == null) return false;
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
