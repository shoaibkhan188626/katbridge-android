package com.kat.bridge;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.PersistableBundle;
import android.os.Handler;
import android.os.Looper;
import android.animation.ValueAnimator;
import android.graphics.Color;
import android.graphics.Rect;
import android.view.animation.DecelerateInterpolator;
import android.view.accessibility.AccessibilityWindowInfo;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import org.json.JSONObject;

// v5.7 clipboard read-aloud.
//
// Muse does not expose message bubbles to accessibility, so the
// supported path is explicit: Shoaib copies a Catherine message in
// Muse, KatBridge notices the clipboard change while Muse is the
// foreground app, and a floating English "Read aloud" offer appears.
// Android 10+ does not let a background service read clipboard text,
// so this listener deliberately does NOT read the clip. Tapping the
// offer opens ClipboardReadAloudActivity; once that activity has
// window focus it may read the copied text and queue it for Catherine
// to speak in her fresh real voice. No robot TTS and no canned clip.
public final class ClipboardReadAloud {
    private ClipboardReadAloud() {}

    static final String PREFS = "kat_clipboard_read_aloud";
    static final String KEY_ENABLED = "enabled";
    // v5.8.0: selectable voice, Sarvam Ishita is the default
    // (Shoaib chose it 2026-12-23 after hearing the test).
    // "ishita" (default, Sarvam Bulbul online via queue),
    // "catherine" (fresh generated voice via queue), or "instant"
    // (on-device Piper Priyamvada Hindi, near-zero latency).
    static final String KEY_VOICE_MODE = "voice_mode";
    public static final String VOICE_ISHITA = "ishita";
    public static final String VOICE_CATHERINE = "catherine";
    public static final String VOICE_INSTANT = "instant";
    public static final String DEFAULT_VOICE = VOICE_ISHITA;

    static String normalizeVoice(String m) {
        if (VOICE_CATHERINE.equals(m)) return VOICE_CATHERINE;
        if (VOICE_INSTANT.equals(m)) return VOICE_INSTANT;
        return VOICE_ISHITA;
    }

    public static String voiceMode(Context c) {
        String m = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_VOICE_MODE, DEFAULT_VOICE);
        return normalizeVoice(m);
    }

    public static void setVoiceMode(Context c, String mode) {
        String m = normalizeVoice(mode);
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_VOICE_MODE, m).apply();
        if (VOICE_INSTANT.equals(m)) InstantTts.warmUp(c);
    }
    static final String MUSE_PACKAGE = "com.facebook.aura";
    static final String EXTRA_SOURCE_PACKAGE = "source_package";
    static final String EXTRA_OFFERED_AT = "offered_at_ms";

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static ClipboardManager clipboard;
    private static ClipboardManager.OnPrimaryClipChangedListener listener;
    private static Runnable pendingOffer;
    private static long lastOfferAtMs;
    private static String lastOfferPackage = "";
    private static View pill;
    private static Context pillContext;
    private static WindowManager.LayoutParams pillLp;
    private static int pillBaseY;
    private static int pillImeBottom;
    private static int pillTargetY;
    private static int pillCandidateImeBottom = -1;
    private static long pillCandidateSinceMs;
    private static ValueAnimator pillAnimator;
    private static Runnable keyboardPoll;
    private static long lastKeyboardCheckMs;
    private static Runnable pendingHide;
    private static Runnable pillAutoHide;
    private static Runnable clipboardPoll;
    private static String clipboardBaseline;
    private static boolean clipboardDescriptionAvailable;
    private static long clipboardPollCount;
    private static long lastCopyDetectedAtMs;
    private static String lastCopySource = "";
    static final long PILL_AUTO_HIDE_MS = 12000;
    // v5.8.1 loader: after the Read aloud tap the pill becomes a
    // spinner ("Preparing voice…") so Shoaib can see something is
    // happening during the ~4s (Ishita) / ~7s (Catherine) generation
    // wait. It hides the moment the voice actually starts playing,
    // on any error, on dismiss, or after this timeout if the voice
    // never arrives (hook down, generation failed twice, ...).
    static final long LOADER_TIMEOUT_MS = 45000;
    private static boolean loaderActive;
    private static long loaderShownAtMs;
    private static String lastLoaderEvent = "";
    private static Runnable loaderTimeout;
    private static final long CLIPBOARD_POLL_MS = 500;
    // Copy menus, the keyboard and other transient windows can emit
    // window-state events while Muse is still the app underneath.
    // Never yank the pill away instantly: a real departure still hides
    // it after this grace period, a transient window does not.
    private static final long HIDE_DEBOUNCE_MS = 3000;

    public static boolean isEnabled(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context c, boolean enabled) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_ENABLED, enabled).apply();
        if (!enabled) { cancelPendingOffer(); cancelPendingHide(); stopClipboardPoll(); hidePill(); }
    }

    public static synchronized void register(Context context) {
        final Context c = context.getApplicationContext();
        if (listener != null) return;
        try {
            clipboard = (ClipboardManager)
                c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard == null) return;
            listener = () -> onPrimaryClipChanged(c);
            clipboard.addPrimaryClipChangedListener(listener);
        } catch (Throwable ignored) {
            clipboard = null;
            listener = null;
        }
    }

    public static synchronized void unregister() {
        cancelPendingOffer();
        try {
            if (clipboard != null && listener != null)
                clipboard.removePrimaryClipChangedListener(listener);
        } catch (Throwable ignored) {}
        clipboard = null;
        listener = null;
    }

    private static synchronized void cancelPendingOffer() {
        if (pendingOffer != null) MAIN.removeCallbacks(pendingOffer);
        pendingOffer = null;
    }

    private static void onPrimaryClipChanged(final Context c) {
        MAIN.post(() -> {
            if (!isEnabled(c) || PrivacyPause.isPaused(c)) return;
            if (!MUSE_PACKAGE.equals(KatAccessibilityService.lastForegroundPackage)) return;
            // Refresh baseline so metadata polling does not report the
            // same copy a second time.
            clipboardBaseline = clipboardSignature(c);
            onCopyDetected(c, "clipboard_callback");
        });
    }

    // v5.7.9: the pill is copy-only. Shoaib asked for it to appear
    // when he copies a message, read it, then go away — never sit on
    // screen for the whole Muse session. Detection is layered
    // because Android 10+ withholds clipboard callbacks from
    // background services: (1) clipboard callback if delivered,
    // (2) clipboard *metadata* polling while Muse is foreground
    // (timestamp/label/mime only, never the text), and
    // (3) accessibility Copy/Copied signals from Muse's copy menu.
    static void onCopyDetected(final Context c, final String source) {
        MAIN.post(() -> {
            if (!isEnabled(c) || PrivacyPause.isPaused(c)) return;
            if (!MUSE_PACKAGE.equals(KatAccessibilityService.lastForegroundPackage)) return;
            long now = System.currentTimeMillis();
            if (now - lastCopyDetectedAtMs < 1200) return;
            lastCopyDetectedAtMs = now;
            lastCopySource = source == null ? "" : source;
            // A fresh copy replaces a waiting loader with a new pill:
            // the newest copy is what he wants read now.
            if (loaderActive) hideLoaderNow("replaced_by_copy");
            showPill(c);
            schedulePillAutoHide();
            if (VOICE_INSTANT.equals(voiceMode(c))) InstantTts.warmUp(c);
        });
    }

    public static void onAccessibilityCopySignal(Context c, String source) {
        onCopyDetected(c.getApplicationContext(), source);
    }

    private static void schedulePillAutoHide() {
        if (pillAutoHide != null) MAIN.removeCallbacks(pillAutoHide);
        pillAutoHide = () -> { pillAutoHide = null; hidePill(); };
        MAIN.postDelayed(pillAutoHide, PILL_AUTO_HIDE_MS);
    }

    private static String clipboardSignature(Context c) {
        try {
            ClipboardManager cm = (ClipboardManager)
                c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) { clipboardDescriptionAvailable = false; return null; }
            ClipDescription d = cm.getPrimaryClipDescription();
            if (d == null) { clipboardDescriptionAvailable = false; return "none"; }
            clipboardDescriptionAvailable = true;
            long ts = Build.VERSION.SDK_INT >= 31 ? d.getTimestamp() : 0;
            CharSequence label = d.getLabel();
            String mime = d.getMimeTypeCount() > 0 ? d.getMimeType(0) : "";
            return ts + "|" + (label == null ? "" : label.toString())
                + "|" + mime + "|" + d.getMimeTypeCount();
        } catch (Throwable ignored) {
            clipboardDescriptionAvailable = false;
            return null;
        }
    }

    private static void startClipboardPoll(final Context c) {
        stopClipboardPoll();
        clipboardBaseline = clipboardSignature(c);
        clipboardPoll = new Runnable() {
            public void run() {
                if (!MUSE_PACKAGE.equals(KatAccessibilityService.lastForegroundPackage)
                        || !isEnabled(c) || PrivacyPause.isPaused(c)) {
                    clipboardPoll = null;
                    return;
                }
                clipboardPollCount++;
                String sig = clipboardSignature(c);
                if (sig != null && clipboardBaseline != null
                        && !sig.equals(clipboardBaseline)
                        && !"none".equals(sig)
                        && !sig.contains("|katbridge")) {
                    clipboardBaseline = sig;
                    onCopyDetected(c, "clipboard_metadata");
                } else if (sig != null && clipboardBaseline == null) {
                    clipboardBaseline = sig;
                }
                if (clipboardPoll != null)
                    MAIN.postDelayed(this, CLIPBOARD_POLL_MS);
            }
        };
        MAIN.postDelayed(clipboardPoll, CLIPBOARD_POLL_MS);
    }

    private static void stopClipboardPoll() {
        if (clipboardPoll != null) MAIN.removeCallbacks(clipboardPoll);
        clipboardPoll = null;
    }

    // v5.7.1: Android 10+ does not deliver clipboard-change callbacks
    // to a background service, so the copy listener alone never fired
    // (Shoaib copied in Muse and no button appeared). Reliable path:
    // a small floating "Read aloud" pill shown only while Muse is the
    // foreground app (accessibility window events drive it). He copies
    // a message, taps the pill, the focused capture activity reads it.
    public static void onForegroundChanged(final Context c, final String pkg) {
        MAIN.post(() -> {
            if (MUSE_PACKAGE.equals(pkg) && isEnabled(c)
                    && !PrivacyPause.isPaused(c)) {
                cancelPendingHide();
                // Copy-only pill: entering Muse never shows it. Start
                // metadata polling with a fresh baseline so an old
                // clip does not trigger it.
                if (pill == null) startClipboardPoll(c);
                if (VOICE_INSTANT.equals(voiceMode(c)))
                    InstantTts.warmUp(c);
            } else if (!isEnabled(c) || PrivacyPause.isPaused(c)) {
                cancelPendingHide();
                stopClipboardPoll();
                hidePill();
            } else {
                cancelPendingHide();
                pendingHide = () -> {
                    pendingHide = null;
                    if (!MUSE_PACKAGE.equals(
                            KatAccessibilityService.lastForegroundPackage)) {
                        stopClipboardPoll();
                        // Loader survives leaving Muse: the voice is
                        // still coming and will hide it when it plays
                        // (or the loader timeout will).
                        if (!loaderActive) hidePill();
                    }
                };
                MAIN.postDelayed(pendingHide, HIDE_DEBOUNCE_MS);
            }
        });
    }

    private static void cancelPendingHide() {
        if (pendingHide != null) MAIN.removeCallbacks(pendingHide);
        pendingHide = null;
    }

    private static void showPill(final Context c) {
        if (pill != null) { checkKeyboard(c); schedulePillAutoHide(); return; }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(c)) return;
        try {
            float d = c.getResources().getDisplayMetrics().density;
            LinearLayout box = new LinearLayout(c);
            box.setOrientation(LinearLayout.HORIZONTAL);
            box.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(999 * d);
            bg.setColor(Color.parseColor("#0E7A5F"));
            box.setBackground(bg);
            box.setElevation(10 * d);
            box.setPadding((int)(18*d), (int)(10*d), (int)(8*d), (int)(10*d));

            TextView t = new TextView(c);
            t.setText("Read aloud");
            t.setTextColor(Color.WHITE);
            t.setTextSize(14);
            t.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
            t.setOnClickListener(v -> {
                // Pill becomes the loader in place (same overlay
                // window, position and keyboard lift carry over)
                // until the voice plays / errors / times out.
                showLoader(c);
                openCapture(c, MUSE_PACKAGE, System.currentTimeMillis());
            });
            box.addView(t);

            TextView x = new TextView(c);
            x.setText("  \u00d7");
            x.setTextColor(Color.WHITE);
            x.setTextSize(16);
            x.setPadding((int)(10*d), 0, (int)(10*d), 0);
            x.setContentDescription("Dismiss read aloud");
            x.setOnClickListener(v -> hidePill());
            box.addView(x);

            WindowManager wm = (WindowManager)
                c.getSystemService(Context.WINDOW_SERVICE);
            int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.BOTTOM | Gravity.END;
            pillBaseY = (int)(110*d);
            pillImeBottom = 0;
            pillTargetY = pillBaseY;
            pillCandidateImeBottom = -1;
            pillCandidateSinceMs = 0;
            lp.x = (int)(16*d); lp.y = pillBaseY;
            pillLp = lp;
            wm.addView(box, lp);
            pill = box; pillContext = c;
            startKeyboardPoll(c);
            checkKeyboard(c);
        } catch (Throwable ignored) { pill = null; pillLp = null; }
    }

    // v5.7.3 made the pill keyboard-aware, but v5.7.4 fixes the
    // back-and-forth jitter Shoaib saw: v5.7.3 listened to BOTH IME
    // window insets and accessibility input-method bounds, and the
    // two sources report different heights (insets exclude parts of
    // the keyboard window the bounds include), so each kept
    // overriding the other's lift every poll/animation frame.
    // Now there is exactly ONE source of truth: the accessibility
    // input-method window bounds. A candidate height must also stay
    // stable for KEYBOARD_STABLE_MS before the pill moves (keyboard
    // open/close animations report a stream of intermediate heights),
    // and small changes while the keyboard is open are ignored
    // (suggestion-strip/toolbar height wobble), so once lifted the
    // pill stays put until the keyboard really closes.
    private static final long KEYBOARD_STABLE_MS = 200;
    private static final long KEYBOARD_POLL_MS = 100;

    private static void startKeyboardPoll(final Context c) {
        stopKeyboardPoll();
        keyboardPoll = new Runnable() {
            public void run() {
                if (pill == null) { keyboardPoll = null; return; }
                checkKeyboard(c);
                if (pill != null) MAIN.postDelayed(this, KEYBOARD_POLL_MS);
            }
        };
        MAIN.postDelayed(keyboardPoll, KEYBOARD_POLL_MS);
    }

    private static void stopKeyboardPoll() {
        if (keyboardPoll != null) MAIN.removeCallbacks(keyboardPoll);
        keyboardPoll = null;
    }

    // Called by the accessibility service on window events too, so
    // the lift starts with the keyboard, not up to a poll later.
    public static void onWindowEvent(final Context c) {
        MAIN.post(() -> {
            long now = System.currentTimeMillis();
            if (now - lastKeyboardCheckMs < 100) return;
            lastKeyboardCheckMs = now;
            if (pill != null) checkKeyboard(c);
        });
    }

    private static void checkKeyboard(final Context c) {
        if (pill == null) return;
        int ime = imeBottomFromAccessibility(c);
        // Accessibility cannot answer: keep the last stable position
        // rather than guessing from a second source.
        if (ime < 0) return;
        float d = c.getResources().getDisplayMetrics().density;
        int deadband = (int)(28 * d);
        // Hysteresis: while the keyboard is open, ignore small height
        // changes (suggestion strip appearing/disappearing etc.).
        // Only a real close (0) or a large resize moves the pill.
        if (pillImeBottom > 0 && ime > 0
                && Math.abs(ime - pillImeBottom) < deadband) {
            pillCandidateImeBottom = -1;
            return;
        }
        if (ime == pillImeBottom) {
            pillCandidateImeBottom = -1;
            return;
        }
        long now = System.currentTimeMillis();
        int tolerance = (int)(6 * d);
        if (pillCandidateImeBottom < 0
                || Math.abs(ime - pillCandidateImeBottom) > tolerance) {
            // New candidate (or still animating): start the clock.
            pillCandidateImeBottom = ime;
            pillCandidateSinceMs = now;
            return;
        }
        // Same candidate as last check; move only once it has been
        // stable long enough that it is the settled keyboard height,
        // not a frame of the open/close animation.
        if (now - pillCandidateSinceMs >= KEYBOARD_STABLE_MS) {
            int settled = pillCandidateImeBottom;
            pillCandidateImeBottom = -1;
            setPillImeBottom(settled);
        }
    }

    // Keyboard height above the display bottom, or -1 when the
    // accessibility service cannot answer (insets remain in charge).
    private static int imeBottomFromAccessibility(Context c) {
        try {
            KatAccessibilityService acc = KatAccessibilityService.instance;
            if (acc == null) return -1;
            int screenH = FloatingMessage.screenHeight(c);
            int best = 0;
            for (AccessibilityWindowInfo w : acc.getWindows()) {
                if (w.getType()
                        != AccessibilityWindowInfo.TYPE_INPUT_METHOD)
                    continue;
                Rect r = new Rect();
                w.getBoundsInScreen(r);
                // A real keyboard: tall, and reaching the bottom edge
                // (gesture/nav strip below it is part of its height).
                if (r.height() > screenH * 0.15f
                        && r.bottom > screenH * 0.85f)
                    best = Math.max(best, screenH - r.top);
            }
            return best;
        } catch (Throwable ignored) { return -1; }
    }

    private static void setPillImeBottom(int imeBottom) {
        if (pill == null || pillLp == null || pillContext == null) return;
        imeBottom = Math.max(0, imeBottom);
        // Lift by the full keyboard height so the pill keeps the
        // same clearance above the composer it has with no keyboard,
        // instead of landing on the composer/send button.
        int targetY = pillBaseY + imeBottom;
        pillImeBottom = imeBottom;
        // Never restart an animation that is already heading to (or
        // sitting at) this target: restarting is what made the pill
        // visibly hunt back and forth in v5.7.3.
        if (targetY == pillTargetY) return;
        pillTargetY = targetY;
        if (pillAnimator != null) { pillAnimator.cancel(); pillAnimator = null; }
        if (targetY == pillLp.y) return;
        pillAnimator = ValueAnimator.ofInt(pillLp.y, targetY);
        pillAnimator.setDuration(260);
        pillAnimator.setInterpolator(new DecelerateInterpolator());
        pillAnimator.addUpdateListener(a ->
            applyPillY((Integer) a.getAnimatedValue()));
        pillAnimator.start();
    }

    private static void applyPillY(int y) {
        if (pill == null || pillLp == null || pillContext == null) return;
        pillLp.y = y;
        try {
            WindowManager wm = (WindowManager) pillContext
                .getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) wm.updateViewLayout(pill, pillLp);
        } catch (Throwable ignored) {}
    }

    // ---- v5.8.1 loader ----
    static void showLoader(final Context c) {
        MAIN.post(() -> {
            if (pill == null) showPill(c);
            if (pill == null) { lastLoaderEvent = "no_overlay"; return; }
            if (pillAutoHide != null) {
                MAIN.removeCallbacks(pillAutoHide); pillAutoHide = null;
            }
            if (loaderTimeout != null) MAIN.removeCallbacks(loaderTimeout);
            loaderActive = true;
            loaderShownAtMs = System.currentTimeMillis();
            lastLoaderEvent = "shown";
            try {
                float d = c.getResources().getDisplayMetrics().density;
                LinearLayout box = (LinearLayout) pill;
                box.removeAllViews();
                box.setPadding((int)(16*d), (int)(10*d),
                    (int)(8*d), (int)(10*d));

                ProgressBar spinner = new ProgressBar(c);
                spinner.setIndeterminate(true);
                spinner.setIndeterminateTintList(
                    android.content.res.ColorStateList.valueOf(Color.WHITE));
                int s = (int)(18*d);
                LinearLayout.LayoutParams slp =
                    new LinearLayout.LayoutParams(s, s);
                slp.rightMargin = (int)(10*d);
                box.addView(spinner, slp);

                TextView t = new TextView(c);
                t.setText("Preparing voice…");
                t.setTextColor(Color.WHITE);
                t.setTextSize(14);
                t.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.NORMAL));
                t.setContentDescription("Preparing voice");
                box.addView(t);

                TextView x = new TextView(c);
                x.setText("  \u00d7");
                x.setTextColor(Color.WHITE);
                x.setTextSize(16);
                x.setPadding((int)(10*d), 0, (int)(10*d), 0);
                x.setContentDescription("Dismiss loader");
                x.setOnClickListener(v -> hideLoader("dismissed"));
                box.addView(x);
            } catch (Throwable ignored) {}
            loaderTimeout = () -> {
                loaderTimeout = null;
                if (loaderActive) {
                    hideLoader("timeout");
                    KatToast.showOverlay(c,
                        "Voice is taking longer than usual.");
                }
            };
            MAIN.postDelayed(loaderTimeout, LOADER_TIMEOUT_MS);
        });
    }

    static void hideLoader(String reason) {
        MAIN.post(() -> hideLoaderNow(reason));
    }

    // Main-thread only (callers already on MAIN use this directly so
    // a following showPill does not race the posted hide).
    private static void hideLoaderNow(String reason) {
        if (!loaderActive) return;
        loaderActive = false;
        lastLoaderEvent = reason == null ? "hidden" : reason;
        if (loaderTimeout != null) {
            MAIN.removeCallbacks(loaderTimeout); loaderTimeout = null;
        }
        hidePill();
    }

    // Voice actually started (MediaPlayer /play or instant TTS):
    // the loader has done its job.
    public static void onVoicePlaying() { hideLoader("playing"); }

    public static void onVoiceError(String reason) {
        hideLoader("error:" + (reason == null ? "" : reason));
    }

    private static void hidePill() {
        loaderActive = false;
        if (loaderTimeout != null) {
            MAIN.removeCallbacks(loaderTimeout); loaderTimeout = null;
        }
        if (pillAutoHide != null) { MAIN.removeCallbacks(pillAutoHide); pillAutoHide = null; }
        stopKeyboardPoll();
        if (pillAnimator != null) { pillAnimator.cancel(); pillAnimator = null; }
        pillImeBottom = 0;
        pillTargetY = 0;
        pillCandidateImeBottom = -1;
        pillCandidateSinceMs = 0;
        if (pill == null) { pillLp = null; return; }
        try {
            WindowManager wm = (WindowManager) pillContext
                .getSystemService(Context.WINDOW_SERVICE);
            if (wm != null) wm.removeView(pill);
        } catch (Throwable ignored) {}
        pill = null;
        pillLp = null;
    }

    static void openCapture(Context c, String sourcePackage, long offeredAt) {
        try {
            Intent i = new Intent(c, ClipboardReadAloudActivity.class);
            i.putExtra(EXTRA_SOURCE_PACKAGE, sourcePackage);
            i.putExtra(EXTRA_OFFERED_AT, offeredAt);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            c.startActivity(i);
        } catch (Throwable e) {
            onVoiceError("open_capture");
            KatToast.showOverlay(c,
                "Could not open read aloud. Open KatBridge and try again.");
        }
    }

    // Called only by ClipboardReadAloudActivity after it has focus.
    // Returns null when there is no usable plain text. Sensitive clips
    // are refused even if the user somehow reaches this path.
    static String readCopiedText(Context c) {
        try {
            ClipboardManager cm = (ClipboardManager)
                c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) return null;
            ClipData clip = cm.getPrimaryClip();
            if (clip == null || clip.getItemCount() == 0) return null;

            ClipDescription desc = clip.getDescription();
            if (desc != null) {
                CharSequence label = desc.getLabel();
                if (label != null) {
                    String l = label.toString();
                    if (l.startsWith("katbridge")) return null;
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    PersistableBundle extras = desc.getExtras();
                    if (extras != null && extras.getBoolean(
                            "android.content.extra.IS_SENSITIVE", false))
                        return null;
                }
                boolean plainText = desc.hasMimeType(
                        ClipDescription.MIMETYPE_TEXT_PLAIN)
                    || desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_HTML);
                if (!plainText) return null;
            }

            CharSequence text = clip.getItemAt(0).coerceToText(c);
            if (text == null) return null;
            String out = text.toString().trim();
            return out.isEmpty() ? null : out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static JSONObject queue(Context c, String text, String sourcePackage)
            throws Exception {
        JSONObject ctx = new JSONObject()
            .put("foregroundPackage", sourcePackage)
            .put("foregroundLabel", "Muse")
            // Intentionally no screenText: the copied message itself is
            // the payload, and unrelated screen text is not collected.
            .put("screenText", "");
        JSONObject r = MessageQueue.enqueueReadAloud(c, text, ctx, voiceMode(c));
        if (r.optBoolean("ok")) {
            FloatingAvatar.showSpeakingState(c.getApplicationContext());
            if (FloatingAvatar.avatarView != null)
                FloatingAvatar.avatarView.wave();
        }
        return r;
    }

    public static JSONObject status(Context c) throws Exception {
        boolean overlay = Build.VERSION.SDK_INT < 23
            || Settings.canDrawOverlays(c);
        boolean accessibility = KatAccessibilityService.instance != null;
        return new JSONObject()
            .put("ok", true)
            .put("enabled", isEnabled(c))
            .put("privacyPaused", PrivacyPause.isPaused(c))
            .put("listenerRegistered", listener != null)
            .put("pillShowing", pill != null)
            .put("loaderShowing", loaderActive)
            .put("loaderTimeoutMs", LOADER_TIMEOUT_MS)
            .put("loaderShownAtMs", loaderShownAtMs)
            .put("loaderElapsedMs", loaderActive
                ? System.currentTimeMillis() - loaderShownAtMs : 0)
            .put("lastLoaderEvent", lastLoaderEvent)
            .put("pillMode", "copy_only")
            .put("pillAutoHideMs", PILL_AUTO_HIDE_MS)
            .put("lastCopyDetectedAtMs", lastCopyDetectedAtMs)
            .put("lastCopySource", lastCopySource)
            .put("clipboardPolling", clipboardPoll != null)
            .put("clipboardDescriptionAvailable", clipboardDescriptionAvailable)
            .put("clipboardPollCount", clipboardPollCount)
            .put("pillHideDebounceMs", HIDE_DEBOUNCE_MS)
            .put("pillKeyboardAware", true)
            .put("pillKeyboardSource", "accessibility")
            .put("pillKeyboardStableMs", KEYBOARD_STABLE_MS)
            .put("pillImeBottomPx", pillImeBottom)
            .put("pillImeCandidatePx", pillCandidateImeBottom)
            .put("pillBottomOffsetPx", pillLp != null ? pillLp.y : 0)
            .put("overlayGranted", overlay)
            .put("accessibility", accessibility)
            .put("sourcePackage", MUSE_PACKAGE)
            .put("voiceMode", voiceMode(c))
            .put("defaultVoice", DEFAULT_VOICE)
            .put("voiceOptions", "ishita|catherine|instant")
            .put("instantTts", InstantTts.status(c))
            .put("queueType", "read_aloud_request")
            .put("maxCharacters", MessageQueue.MAX_READ_ALOUD_TEXT)
            .put("needsPermission", !overlay
                ? "Display over other apps (KatBridge Settings)"
                : !accessibility
                    ? "Accessibility control (KatBridge Settings)"
                    : JSONObject.NULL)
            .put("note", "Copy-only pill: it appears after a copy in "
                + "Muse, hides on tap/dismiss or after 12s, and is "
                + "never shown just for opening Muse. Background "
                + "clipboard text is not read.");
    }

    public static JSONObject settings(Context c, JSONObject json)
            throws Exception {
        if (json != null && json.has("enabled"))
            setEnabled(c, json.optBoolean("enabled", true));
        if (json != null && json.has("voiceMode"))
            setVoiceMode(c, json.optString("voiceMode", DEFAULT_VOICE));
        // v5.7.6: {"testText":"..."} speaks a sample through the
        // instant Hindi engine so Catherine can verify Hinglish
        // pronunciation/latency without a copy-tap round trip.
        if (json != null && json.optBoolean("showPillTest", false)) {
            // Verification hook: same path as a detected copy.
            KatAccessibilityService.lastForegroundPackage = MUSE_PACKAGE;
            lastCopyDetectedAtMs = 0;
            onCopyDetected(c, "test");
            return status(c).put("pillTestQueued", true);
        }
        if (json != null && json.optBoolean("hidePill", false)) {
            MAIN.post(() -> hidePill());
            return status(c).put("pillHideQueued", true);
        }
        // v5.8.1 verification hooks for the loader.
        if (json != null && json.optBoolean("showLoaderTest", false)) {
            KatAccessibilityService.lastForegroundPackage = MUSE_PACKAGE;
            lastCopyDetectedAtMs = 0;
            onCopyDetected(c, "test");
            MAIN.postDelayed(() -> showLoader(c), 300);
            return status(c).put("loaderTestQueued", true);
        }
        if (json != null && json.optBoolean("hideLoader", false)) {
            hideLoader(json.optString("loaderReason", "test"));
            return status(c).put("loaderHideQueued", true);
        }
        if (json != null && json.optBoolean("resetInstantTts", false))
            InstantTts.reset(c);
        if (json != null && json.has("synthTestText")) {
            boolean queued = InstantTts.synthToFile(c,
                json.optString("synthTestText", ""));
            return status(c).put("synthQueued", queued);
        }
        if (json != null && json.has("testText")) {
            boolean spoke = InstantTts.speak(c,
                json.optString("testText", ""));
            return status(c).put("testSpoke", spoke);
        }
        return status(c);
    }
}
