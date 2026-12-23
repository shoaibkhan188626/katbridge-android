package com.kat.bridge;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import org.json.JSONObject;

// Widget tap actions. Speak (v4.8) enqueues a dynamic-voice request:
// Catherine composes a fresh line in her real voice — no canned clips,
// never the Google TTS robot voice.
public class KatWidgetActionReceiver extends BroadcastReceiver {
    public void onReceive(final Context c, Intent intent) {
        final String action = intent != null ? intent.getAction() : null;
        if (action == null) return;
        final PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                switch (action) {
                    case KatWidgets.ACTION_FLASHLIGHT:
                        Controls.flashlight(c, new JSONObject());
                        break;
                    case KatWidgets.ACTION_DND: {
                        boolean on = false;
                        try { on = V3.dndGet(c).optBoolean("dndOn"); }
                        catch (Exception ignored) {}
                        JSONObject r = V3.dndSet(c, new JSONObject().put("on", !on));
                        if (!r.optBoolean("ok", true))
                            KatToast.showOverlay(c,
                                "DND access not granted yet — open KatBridge Settings");
                        break;
                    }
                    case KatWidgets.ACTION_SPEAK:
                        DynamicVoice.request(c, "speak_request");
                        break;
                    case KatChatBubbleWidget.ACTION_CHAT: {
                        // Chat-bubble widget: floating chat head —
                        // avatar (drag-down-to-dismiss) + composer open.
                        try {
                            Intent s = new Intent(c, BridgeService.class);
                            if (android.os.Build.VERSION.SDK_INT >= 26)
                                c.startForegroundService(s);
                            else c.startService(s);
                        } catch (Exception ignored) {}
                        FloatingAvatar.show(c);
                        FloatingMessage.show(c);
                        break;
                    }
                    // v4.16 persistent-notification actions
                    case KatServiceNotification.ACTION_SPEAK:
                        DynamicVoice.request(c, "speak_request");
                        break;
                    case KatServiceNotification.ACTION_TORCH:
                        Controls.flashlight(c, new JSONObject());
                        BridgeService.refreshNotification(c);
                        break;
                    case KatServiceNotification.ACTION_STOP:
                        // Like Tailscale's Disconnect: stop, and stay
                        // stopped — suppress auto-start until Tailscale
                        // reconnects or the user starts it manually.
                        AutoStart.setManualStop(c, true);
                        c.stopService(new Intent(c, BridgeService.class));
                        KatToast.showOverlay(c,
                            "KatBridge stopped 💚 — start it from the app or reconnect Tailscale");
                        break;
                    case KatWidgets.ACTION_RING:
                        // Toggle: if a ring is active stop it, else ring 30s.
                        if (V3.ringActive()) V3.ringStop(c);
                        else V3.ring(c, new JSONObject().put("seconds", 30));
                        break;
                }
            } catch (Exception ignored) {
            } finally {
                KatWidgets.refreshAll(c);
                pending.finish();
            }
        }).start();
    }
}
