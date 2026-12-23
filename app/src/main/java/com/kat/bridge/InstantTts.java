package com.kat.bridge;

import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioManager;
import java.io.File;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import java.util.Locale;

// v5.7.5 instant read-aloud voice, v5.7.6 Hindi: Sherpa-ONNX Piper
// "Priyamvada" (hi_IN female, fully offline) installed as a system
// TTS engine, replacing Cori (en_GB) which could not read Hinglish.
// Roman Hinglish is transliterated to Devanagari (Hinglish.java)
// before speaking. Selectable, never a replacement: Catherine's
// fresh-voice queue path remains available.
public final class InstantTts {
    private InstantTts() {}

    public static final String ENGINE_PACKAGE =
        "com.k2fsa.sherpa.onnx.tts.engine";
    public static final String ENGINE_LABEL = "Priyamvada Hindi (Piper, offline)";

    private static TextToSpeech tts;
    private static boolean ready;
    private static boolean initFailed;
    private static long lastSpeakAtMs;
    private static long lastStartLatencyMs = -1;
    private static String lastError = "";
    private static String lastSpokenPreview = "";
    private static long lastDoneMs = -1;
    private static String lastUtteranceState = "";
    private static long lastSynthBytes = -1;
    private static String lastSynthState = "";

    public static boolean engineInstalled(Context c) {
        try {
            c.getPackageManager().getPackageInfo(ENGINE_PACKAGE, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        } catch (Throwable e) {
            return false;
        }
    }

    // Speak now. Returns false when the engine is missing/not ready
    // yet so the caller can fall back to Catherine's queue. First
    // call also warms the engine up for the next one.
    public static synchronized boolean speak(Context context, String text) {
        final Context c = context.getApplicationContext();
        if (text == null || text.trim().isEmpty()) return false;
        if (!engineInstalled(c)) {
            lastError = "engine_not_installed";
            return false;
        }
        ensureInit(c);
        if (!ready || tts == null) {
            // Engine still loading its model; caller falls back this
            // once, next tap should be instant.
            lastError = initFailed ? "engine_init_failed" : "engine_warming_up";
            return false;
        }
        try {
            tts.setLanguage(new Locale("hi", "IN"));
            Bundle params = new Bundle();
            params.putInt(TextToSpeech.Engine.KEY_PARAM_STREAM,
                AudioManager.STREAM_MUSIC);
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
            try {
                tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build());
            } catch (Throwable ignored) {}
            // Hindi model reads Devanagari: transliterate roman
            // Hinglish first (already-Devanagari passes through).
            String spoken = Hinglish.toDevanagari(text.trim());
            lastSpokenPreview = spoken.length() > 120
                ? spoken.substring(0, 120) : spoken;
            lastSpeakAtMs = System.currentTimeMillis();
            lastStartLatencyMs = -1;
            lastDoneMs = -1;
            lastUtteranceState = "queued";
            boolean first = true;
            for (String chunk : chunks(spoken)) {
                int r = tts.speak(chunk,
                    first ? TextToSpeech.QUEUE_FLUSH
                          : TextToSpeech.QUEUE_ADD,
                    params, "kat-instant-" + lastSpeakAtMs);
                if (r != TextToSpeech.SUCCESS) {
                    lastError = "speak_error_" + r;
                    // Engine package replaced under us (Cori ->
                    // Priyamvada): stale client. Rebind for next tap.
                    resetLocked(c);
                    return false;
                }
                first = false;
            }
            lastError = "";
            return true;
        } catch (Throwable e) {
            lastError = String.valueOf(e.getMessage());
            return false;
        }
    }

    // v5.7.7 diagnostic: synthesize to a WAV in Download so the
    // actual samples can be inspected (silent model vs routing).
    public static synchronized boolean synthToFile(Context context,
            String text) {
        final Context c = context.getApplicationContext();
        if (text == null || text.trim().isEmpty()) return false;
        if (!engineInstalled(c)) { lastError = "engine_not_installed"; return false; }
        ensureInit(c);
        if (!ready || tts == null) {
            lastError = initFailed ? "engine_init_failed" : "engine_warming_up";
            return false;
        }
        try {
            tts.setLanguage(new Locale("hi", "IN"));
            String spoken = Hinglish.toDevanagari(text.trim());
            lastSpokenPreview = spoken.length() > 120
                ? spoken.substring(0, 120) : spoken;
            File f = new File("/sdcard/Download/kat-priyamvada-test.wav");
            if (f.exists()) f.delete();
            lastSynthBytes = -1;
            lastSynthState = "queued";
            lastSpeakAtMs = System.currentTimeMillis();
            int r = tts.synthesizeToFile(spoken, null, f,
                "kat-synth-" + lastSpeakAtMs);
            lastSynthState = r == TextToSpeech.SUCCESS ? "queued" : "error_" + r;
            return r == TextToSpeech.SUCCESS;
        } catch (Throwable e) {
            lastError = String.valueOf(e.getMessage());
            lastSynthState = "exception";
            return false;
        }
    }

    public static synchronized void reset(Context context) {
        resetLocked(context.getApplicationContext());
    }

    private static void resetLocked(Context c) {
        try { if (tts != null) tts.shutdown(); } catch (Throwable ignored) {}
        tts = null; ready = false; initFailed = false;
        ensureInit(c);
    }

    public static synchronized void warmUp(Context context) {
        Context c = context.getApplicationContext();
        if (engineInstalled(c)) ensureInit(c);
    }

    private static void ensureInit(final Context c) {
        if (tts != null) return;
        initFailed = false;
        try {
            tts = new TextToSpeech(c, status -> {
                synchronized (InstantTts.class) {
                    ready = status == TextToSpeech.SUCCESS;
                    initFailed = !ready;
                    if (ready && tts != null) {
                        try { tts.setLanguage(new Locale("hi", "IN")); }
                        catch (Throwable ignored) {}
                    }
                }
            }, ENGINE_PACKAGE);
            tts.setOnUtteranceProgressListener(
                new UtteranceProgressListener() {
                    @Override public void onStart(String id) {
                        lastUtteranceState = "started";
                        if (id != null && id.startsWith("kat-instant-"))
                            ClipboardReadAloud.onVoicePlaying();
                        if (lastSpeakAtMs > 0 && lastStartLatencyMs < 0)
                            lastStartLatencyMs =
                                System.currentTimeMillis() - lastSpeakAtMs;
                    }
                    @Override public void onDone(String id) {
                        lastUtteranceState = "done";
                        if (lastSpeakAtMs > 0)
                            lastDoneMs =
                                System.currentTimeMillis() - lastSpeakAtMs;
                        File f = new File(
                            "/sdcard/Download/kat-priyamvada-test.wav");
                        if (id != null && id.startsWith("kat-synth-")
                                && f.exists())
                            lastSynthBytes = f.length();
                    }
                    @Override public void onError(String id) {
                        lastUtteranceState = "error";
                        lastError = "utterance_error";
                        if (id != null && id.startsWith("kat-instant-"))
                            ClipboardReadAloud.onVoiceError("instant_tts");
                    }
                });
        } catch (Throwable e) {
            tts = null;
            ready = false;
            initFailed = true;
            lastError = String.valueOf(e.getMessage());
        }
    }

    // Android TTS caps one utterance (~4000 chars); split on sentence
    // boundaries so long messages read through without truncation.
    static java.util.List<String> chunks(String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        String rest = text;
        while (rest.length() > 3500) {
            int cut = Math.max(rest.lastIndexOf(". ", 3500),
                        Math.max(rest.lastIndexOf("! ", 3500),
                                 rest.lastIndexOf("? ", 3500)));
            if (cut < 1000) cut = rest.lastIndexOf(' ', 3500);
            if (cut < 1000) cut = 3500;
            else cut += 1;
            out.add(rest.substring(0, cut).trim());
            rest = rest.substring(cut).trim();
        }
        if (!rest.isEmpty()) out.add(rest);
        return out;
    }

    public static org.json.JSONObject status(Context c) throws Exception {
        String engineVersion = "";
        try {
            android.content.pm.PackageInfo pi =
                c.getPackageManager().getPackageInfo(ENGINE_PACKAGE, 0);
            engineVersion = pi.versionName + " (" + pi.versionCode + ")";
        } catch (Throwable ignored) {}
        return new org.json.JSONObject()
            .put("engineVersion", engineVersion)
            .put("enginePackage", ENGINE_PACKAGE)
            .put("engineLabel", ENGINE_LABEL)
            .put("engineInstalled", engineInstalled(c))
            .put("engineReady", ready)
            .put("lastStartLatencyMs", lastStartLatencyMs)
            .put("lastError", lastError)
            .put("lastSpokenPreview", lastSpokenPreview)
            .put("speaking", tts != null && ready && tts.isSpeaking())
            .put("lastDoneMs", lastDoneMs)
            .put("lastUtteranceState", lastUtteranceState)
            .put("lastSynthBytes", lastSynthBytes)
            .put("lastSynthState", lastSynthState)
            .put("language", "hi-IN");
    }
}
