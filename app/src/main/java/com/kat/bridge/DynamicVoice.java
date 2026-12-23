package com.kat.bridge;
import android.content.Context;
import org.json.JSONObject;

// v4.8 dynamic voice: NO canned recordings on the phone (user called
// the embedded clips "beginner like" — he is right). Tapping Catherine
// or a Speak action enqueues a speak event with screen context; her
// VM hook wakes, she composes a fresh contextual line in her real
// voice (tts), uploads it and plays it via /play. While waiting the
// avatar shows a subtle "Catherine is speaking…" pill; if nothing
// comes back in ~20s (offline), she just waves silently — never a
// canned clip, never robot TTS.
public class DynamicVoice {
    public static JSONObject request(Context c, String type) {
        try {
            JSONObject ctx = FloatingMessage.captureContext(c);
            JSONObject r = MessageQueue.enqueueEvent(c, type, ctx);
            FloatingAvatar.showSpeakingState(c.getApplicationContext());
            if (FloatingAvatar.avatarView != null)
                FloatingAvatar.avatarView.wave();
            return r;
        } catch (Exception e) {
            try {
                return new JSONObject().put("ok", false)
                    .put("error", String.valueOf(e.getMessage()));
            } catch (Exception ignored) { return new JSONObject(); }
        }
    }
}
