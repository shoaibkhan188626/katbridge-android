package com.kat.bridge;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

// Focused capture surface for clipboard read-aloud. Android only
// allows clipboard reads from the focused app (or default IME), so
// the floating offer opens this small translucent activity. It reads
// the copied Muse message once, queues it for Catherine's fresh
// voice, and returns to Muse. It never uses robot TTS.
public class ClipboardReadAloudActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private boolean handled;
    private int attempts;
    private TextView status;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Shadcn.load(this);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        getWindow().setDimAmount(0.35f);
        setFinishOnTouchOutside(true);
        setContentView(buildUi());
    }

    private FrameLayout buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.TRANSPARENT);
        root.setOnClickListener(v -> finish());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(20), dp(18), dp(20), dp(18));
        card.setBackground(Shadcn.popover(this, Shadcn.RADIUS_2XL));
        card.setElevation(dp(16));
        card.setOnClickListener(v -> {});

        TextView eyebrow = new TextView(this);
        eyebrow.setText("CATHERINE");
        eyebrow.setTextSize(11);
        eyebrow.setLetterSpacing(0.16f);
        eyebrow.setTextColor(Shadcn.EMERALD);
        eyebrow.setTypeface(android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.NORMAL));
        eyebrow.setIncludeFontPadding(false);
        card.addView(eyebrow);

        TextView title = new TextView(this);
        title.setText("Read aloud");
        title.setTextSize(22);
        title.setTextColor(Shadcn.POPOVER_FOREGROUND);
        title.setTypeface(android.graphics.Typeface.create(
            "sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setIncludeFontPadding(false);
        title.setPadding(0, dp(8), 0, 0);
        card.addView(title);

        status = new TextView(this);
        status.setText("Sending the copied text to Catherine…");
        status.setTextSize(14);
        status.setTextColor(Shadcn.MUTED_FOREGROUND);
        status.setIncludeFontPadding(false);
        status.setPadding(0, dp(6), 0, 0);
        card.addView(status);

        GradientDrawable accent = new GradientDrawable();
        accent.setShape(GradientDrawable.RECTANGLE);
        accent.setCornerRadius(dp(999));
        accent.setColor(Shadcn.EMERALD);
        android.view.View line = new android.view.View(this);
        line.setBackground(accent);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(
            dp(44), Math.max(2, dp(3)));
        lineLp.topMargin = dp(16);
        card.addView(line, lineLp);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.leftMargin = dp(16);
        lp.rightMargin = dp(16);
        lp.bottomMargin = dp(28);
        root.addView(card, lp);
        return root;
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) main.postDelayed(this::captureOnce, 120);
    }

    @Override protected void onResume() {
        super.onResume();
        // Focus callback is the primary trigger; this is a bounded
        // fallback for OEM builds that deliver focus unusually.
        main.postDelayed(this::captureOnce, 450);
    }

    private synchronized void captureOnce() {
        if (handled || isFinishing()) return;
        if (!hasWindowFocus() && attempts < 3) {
            attempts++;
            main.postDelayed(this::captureOnce, 250);
            return;
        }

        if (!ClipboardReadAloud.isEnabled(this)) {
            handled = true;
            ClipboardReadAloud.onVoiceError("disabled");
            finishWithToast("Clipboard read aloud is off in KatBridge Settings.");
            return;
        }
        if (PrivacyPause.isPaused(this)) {
            handled = true;
            ClipboardReadAloud.onVoiceError("privacy_pause");
            finishWithToast("Privacy Pause is on — nothing was queued.");
            return;
        }

        String text = ClipboardReadAloud.readCopiedText(this);
        if (text == null) {
            if (attempts < 3) {
                attempts++;
                main.postDelayed(this::captureOnce, 250);
                return;
            }
            handled = true;
            ClipboardReadAloud.onVoiceError("no_copied_text");
            finishWithToast("No copied text found. Copy the message again.");
            return;
        }

        handled = true;
        String source = getIntent() == null ? ClipboardReadAloud.MUSE_PACKAGE
            : getIntent().getStringExtra(
                ClipboardReadAloud.EXTRA_SOURCE_PACKAGE);
        if (source == null || source.isEmpty())
            source = ClipboardReadAloud.MUSE_PACKAGE;

        final String copied = text;
        final String sourcePackage = source;
        // v5.7.5 instant mode: speak on-device with Piper Hindi right
        // away. If the engine is missing/still warming up, fall
        // through to Catherine's queue so the tap never does nothing.
        if (ClipboardReadAloud.VOICE_INSTANT.equals(
                ClipboardReadAloud.voiceMode(this))
                && InstantTts.speak(getApplicationContext(), copied)) {
            finishWithToast("Reading aloud instantly (Hindi)…");
            return;
        }
        new Thread(() -> {
            String toast;
            try {
                JSONObject r = ClipboardReadAloud.queue(
                    getApplicationContext(), copied, sourcePackage);
                if (r.optBoolean("ok")) {
                    boolean ishita = ClipboardReadAloud.VOICE_ISHITA
                        .equals(ClipboardReadAloud.voiceMode(
                            getApplicationContext()));
                    String who = ishita ? "Ishita's voice"
                        : "Catherine's voice";
                    toast = r.optBoolean("truncated")
                        ? "Queued for " + who + " — first "
                            + MessageQueue.MAX_READ_ALOUD_TEXT
                            + " characters only."
                        : "Queued for " + who + " 💚";
                } else if ("queue_full".equals(r.optString("error"))) {
                    toast = "Read aloud queue is full. Try again in a moment.";
                } else {
                    toast = "Could not queue read aloud. Try again.";
                }
            } catch (Exception e) {
                toast = "Could not queue read aloud. Try again.";
            }
            final String message = toast;
            final boolean queuedOk = toast.startsWith("Queued");
            main.post(() -> {
                if (!queuedOk)
                    ClipboardReadAloud.onVoiceError("queue_failed");
                finishWithToast(message);
            });
        }).start();
    }

    private void finishWithToast(String message) {
        if (status != null) status.setText(message);
        KatToast.showOverlay(getApplicationContext(), message);
        main.postDelayed(this::finish, 350);
    }

    private int dp(int value) {
        return Math.round(value
            * getResources().getDisplayMetrics().density);
    }
}
