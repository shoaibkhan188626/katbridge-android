package com.kat.bridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

// v5.7.9: actions for the OTA system notification banner.
// Install tap launches the system package installer (Android still
// requires the user's confirm there); Later dismisses the banner
// while the pending update stays available in Settings.
public class UpdateReceiver extends BroadcastReceiver {
    static final String ACTION_INSTALL = "com.kat.bridge.UPDATE_INSTALL";
    static final String ACTION_DISMISS = "com.kat.bridge.UPDATE_DISMISS";

    @Override public void onReceive(Context c, Intent i) {
        if (i == null) return;
        String a = i.getAction();
        if (ACTION_INSTALL.equals(a)) {
            UpdateManager.cancelNotification(c);
            UpdateManager.launchInstaller(c);
        } else if (ACTION_DISMISS.equals(a)) {
            UpdateManager.dismissNotification(c);
        }
    }
}
