package com.kat.bridge;
import android.app.Application;

// v4.13: Application entry point so the Tailscale auto-start monitor
// (NetworkCallback + persisted jobs) is armed whenever our process
// starts for any reason — accessibility service, notification
// listener, widget, receiver — even if BridgeService is stopped.
// If the app is force-stopped, Android runs none of this until the
// user opens KatBridge once; that is an Android rule, not a bug.
public class KatApp extends Application {
    public void onCreate() {
        super.onCreate();
        try { Shadcn.load(this); } catch (Throwable ignored) {}
        try { CrashLog.install(this); } catch (Throwable ignored) {}
        try { AutoStart.ensureMonitor(this); } catch (Throwable ignored) {}
    }
}
