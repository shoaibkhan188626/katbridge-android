package com.kat.bridge;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

// v4.8 screen-aware floating composer (v4.9 keyboard-aware): tap Catherine's floating
// avatar anywhere on the phone and this premium AMOLED-black message
// field expands over the current app — no need to open Muse. Screen
// context (foreground app + visible text, password fields excluded)
// is captured BEFORE the overlay opens and rides along with the
// message into MessageQueue; Catherine's VM hook polls the queue and
// delivers it into the main chat thread.
public class FloatingMessage {
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static FrameLayout root;
    static LinearLayout cardView;
    static Context appCtx;
    static JSONObject capturedContext;
    // v4.9 keyboard tracking. Overlay windows do NOT get adjustResize
    // for free the way activities do, and the v4.8 window was
    // WRAP_CONTENT + FLAG_LAYOUT_IN_SCREEN anchored to the bottom, so
    // there was nothing to resize and the IME simply covered the card.
    // Now the window is full-screen, the card is bottom-anchored inside
    // it, and root bottom padding = base margin + however much of the
    // keyboard the window itself did not already make room for.
    static int baseBottomMargin;
    static int currentBottomPad;
    static int targetImeBottom;
    static boolean imeAnimating;
    static ValueAnimator padAnimator;
    static ViewTreeObserver.OnGlobalLayoutListener layoutListener;

    static int dp(Context c, float v) { return FloatingAvatar.dp(c, v); }

    public static synchronized boolean isShowing() { return root != null; }

    public static void toggle(Context ctx) {
        if (isShowing()) close();
        else show(ctx);
    }

    public static void show(final Context c) {
        final Context ctx = c.getApplicationContext();
        if (!FloatingAvatar.overlayGranted(ctx)) {
            KatToast.showOverlay(ctx,
                "Turn on Display over other apps, then I will be with you everywhere 💚");
            return;
        }
        // Capture what he is looking at BEFORE our overlay takes focus.
        capturedContext = captureContext(ctx);
        MAIN.post(() -> {
            synchronized (FloatingMessage.class) {
                if (root != null) return;
                try { attach(ctx); } catch (Exception ignored) {}
            }
        });
    }

    static JSONObject captureContext(Context ctx) {
        try {
            KatAccessibilityService acc = KatAccessibilityService.instance;
            if (acc != null) return acc.screenContext();
        } catch (Exception ignored) {}
        try {
            return new JSONObject()
                .put("foregroundPackage", KatAccessibilityService.lastForegroundPackage)
                .put("foregroundLabel", KatAccessibilityService.lastForegroundPackage)
                .put("screenText", "")
                .put("screenContextNote",
                    "accessibility off — screen text unavailable");
        } catch (Exception e) { return new JSONObject(); }
    }


    static int screenHeight(Context ctx) {
        try {
            WindowManager wm = (WindowManager)
                ctx.getSystemService(Context.WINDOW_SERVICE);
            if (Build.VERSION.SDK_INT >= 30)
                return wm.getCurrentWindowMetrics().getBounds().height();
            android.util.DisplayMetrics dm =
                new android.util.DisplayMetrics();
            wm.getDefaultDisplay().getRealMetrics(dm);
            return dm.heightPixels;
        } catch (Exception e) {
            return ctx.getResources().getDisplayMetrics().heightPixels;
        }
    }

    // Distance from the root window's physical bottom edge to the
    // physical bottom of the display. If the system honoured
    // adjustResize, the window shrank above the keyboard and this gap
    // is roughly the keyboard height; if it did not (common for
    // overlays / OEM skins), the gap is just the nav-bar area and we
    // must lift the card ourselves. Subtracting the gap makes the
    // maths correct in BOTH cases — no double lift, no covered card.
    static int gapBelowRoot() {
        if (root == null || appCtx == null) return 0;
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        int gap = screenHeight(appCtx) - (loc[1] + root.getHeight());
        return Math.max(0, gap);
    }

    static void applyBottomPad(int pad, boolean animate) {
        if (root == null) return;
        pad = Math.max(baseBottomMargin, pad);
        if (pad == currentBottomPad) return;
        if (padAnimator != null) { padAnimator.cancel(); padAnimator = null; }
        if (!animate) {
            currentBottomPad = pad;
            root.setPadding(0, 0, 0, pad);
            return;
        }
        final FrameLayout r = root;
        padAnimator = ValueAnimator.ofInt(currentBottomPad, pad);
        padAnimator.setDuration(220);
        padAnimator.setInterpolator(new DecelerateInterpolator());
        padAnimator.addUpdateListener(a -> {
            if (root != r) { a.cancel(); return; }
            currentBottomPad = (Integer) a.getAnimatedValue();
            r.setPadding(0, 0, 0, currentBottomPad);
        });
        padAnimator.start();
    }

    // imeBottom = current keyboard height above the display bottom.
    // fromAnimation = driven frame-by-frame by WindowInsetsAnimation,
    // already in sync with the keyboard, so never add our own animator.
    static void onKeyboardHeight(int imeBottom, boolean fromAnimation) {
        if (root == null) return;
        int gap = gapBelowRoot();
        int pad = Math.max(baseBottomMargin,
            baseBottomMargin + Math.max(0, imeBottom) - gap);
        // If the window already shrank (gap large), padding changes
        // must land instantly to track the resize; if it did not, we
        // are moving the card ourselves and animate it smoothly.
        boolean animate = !fromAnimation
            && gap <= baseBottomMargin + dp(appCtx, 8);
        applyBottomPad(pad, animate);
    }

    static void installKeyboardTracking(final Context ctx) {
        // Primary signal: IME window insets on the overlay itself.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int ime;
            if (Build.VERSION.SDK_INT >= 30) {
                ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
            } else {
                // Pre-30: systemWindowInsetBottom folds nav bar + IME
                // together; only treat it as a keyboard when it is far
                // taller than any nav bar.
                int sb = insets.getSystemWindowInsetBottom();
                ime = sb > screenHeight(ctx) * 0.15f ? sb : 0;
            }
            targetImeBottom = Math.max(0, ime);
            // During a WindowInsetsAnimation the progress callback
            // drives the card; this listener only records the target
            // so onEnd can settle exactly.
            if (!imeAnimating) onKeyboardHeight(targetImeBottom, false);
            return insets;
        });
        // Frame-synced lift while the keyboard itself animates (API 30+).
        if (Build.VERSION.SDK_INT >= 30) {
            root.setWindowInsetsAnimationCallback(
                new WindowInsetsAnimation.Callback(
                        WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
                    public void onPrepare(WindowInsetsAnimation anim) {
                        imeAnimating = true;
                        if (padAnimator != null) {
                            padAnimator.cancel(); padAnimator = null;
                        }
                    }
                    public WindowInsets onProgress(WindowInsets insets,
                            java.util.List<WindowInsetsAnimation> running) {
                        onKeyboardHeight(insets.getInsets(
                            WindowInsets.Type.ime()).bottom, true);
                        return insets;
                    }
                    public void onEnd(WindowInsetsAnimation anim) {
                        imeAnimating = false;
                        onKeyboardHeight(targetImeBottom, false);
                    }
                });
        }
        // Belt and braces: recompute after every layout pass. Covers
        // adjustResize landing after the insets dispatch (gap grows,
        // padding must shrink back — no double lift), rotation, and
        // OEM overlays that never deliver IME insets, where the
        // visible display frame is the only keyboard signal.
        layoutListener = () -> {
            if (root == null || imeAnimating) return;
            int ime = targetImeBottom;
            if (ime == 0) {
                Rect frame = new Rect();
                root.getWindowVisibleDisplayFrame(frame);
                int est = screenHeight(ctx) - frame.bottom;
                if (est > screenHeight(ctx) * 0.15f) ime = est;
            }
            onKeyboardHeight(ime, false);
        };
        root.getViewTreeObserver()
            .addOnGlobalLayoutListener(layoutListener);
    }

    static void attach(final Context ctx) {
        appCtx = ctx;
        final WindowManager wm =
            (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        int width = ctx.getResources().getDisplayMetrics().widthPixels
            - dp(ctx, 24);

        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(ctx, Shadcn.SPACE_4), dp(ctx, 14),
            dp(ctx, Shadcn.SPACE_4), dp(ctx, 14));
        // shadcn Popover surface with Prism border/ring treatment.
        card.setBackground(Shadcn.popover(ctx, Shadcn.RADIUS_2XL));
        card.setElevation(dp(ctx, 18));

        // Header: Catherine sprite + name + screen-context pill + close
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        AvatarView avatar = new AvatarView(ctx, 44);
        header.addView(avatar, new LinearLayout.LayoutParams(
            dp(ctx, 44), dp(ctx, 44)));
        LinearLayout titles = new LinearLayout(ctx);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(ctx, 12), 0, dp(ctx, 8), 0);
        TextView name = new TextView(ctx);
        name.setText("Catherine");
        name.setTextSize(17);
        name.setTextColor(Shadcn.FOREGROUND);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setIncludeFontPadding(false);
        titles.addView(name);
        String label = capturedContext != null
            ? capturedContext.optString("foregroundLabel") : "";
        TextView pill = new TextView(ctx);
        pill.setText(label.isEmpty() ? "Speak from here, I am listening"
            : "Looking at: " + label);
        pill.setTextSize(12);
        pill.setTextColor(Shadcn.PRIMARY_SOFT);
        pill.setIncludeFontPadding(false);
        pill.setPadding(0, dp(ctx, 3), 0, 0);
        titles.addView(pill);
        header.addView(titles, new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = new TextView(ctx);
        close.setText("✕");
        close.setTextSize(18);
        close.setTextColor(Shadcn.MUTED_FOREGROUND);
        close.setGravity(Gravity.CENTER);
        close.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 4), dp(ctx, 6));
        close.setOnClickListener(v -> close());
        header.addView(close);
        card.addView(header);

        // Input row: field + emerald send button
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.BOTTOM);
        row.setPadding(0, dp(ctx, 12), 0, 0);
        final EditText input = new EditText(ctx);
        input.setHint("Say something to Catherine…");
        Shadcn.styleInput(input);
        input.setInputType(InputType.TYPE_CLASS_TEXT
            | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setMaxLines(4);
        row.addView(input, new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView send = new TextView(ctx);
        send.setText("➤");
        send.setTextSize(19);
        send.setTextColor(Shadcn.PRIMARY_FOREGROUND);
        send.setGravity(Gravity.CENTER);
        GradientDrawable sendBg = new GradientDrawable();
        sendBg.setShape(GradientDrawable.OVAL);
        sendBg.setColor(Shadcn.PRIMARY);
        sendBg.setStroke(Math.max(1, dp(ctx, 1)),
            Color.argb(160, 255, 255, 255));
        send.setBackground(sendBg);
        LinearLayout.LayoutParams sendLp = new LinearLayout.LayoutParams(
            dp(ctx, 48), dp(ctx, 48));
        sendLp.leftMargin = dp(ctx, 10);
        row.addView(send, sendLp);
        card.addView(row);

        Runnable doSend = () -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) return;
            org.json.JSONObject r = null;
            try {
                r = MessageQueue.enqueue(ctx, text, capturedContext, "floating");
            } catch (Exception ignored) {}
            if (r == null || !r.optBoolean("ok")) {
                // Keep the draft in place; never claim success.
                KatToast.showOverlay(ctx, r != null
                    && "queue_full".equals(r.optString("error"))
                    ? "Queue is full — your message is kept here, try again shortly"
                    : "Could not queue that — your text is still here");
                return;
            }
            card.performHapticFeedback(
                android.view.HapticFeedbackConstants.CONFIRM);
            close();
            if (FloatingAvatar.avatarView != null)
                FloatingAvatar.avatarView.wave();
            KatToast.showOverlay(ctx, "Queued for Catherine 💚");
        };
        send.setOnClickListener(v -> doSend.run());
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null
                        && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN
                        && !event.isShiftPressed())) {
                doSend.run();
                return true;
            }
            return false;
        });

        // v4.9 keyboard-aware window: FULL-SCREEN overlay with the
        // card bottom-anchored inside it. The v4.8 WRAP_CONTENT +
        // FLAG_LAYOUT_IN_SCREEN window could not be resized by the
        // IME, so the keyboard covered the input + send row. Now:
        // softInputMode adjustResize|stateVisible lets the system
        // shrink the window above the keyboard where it honours it,
        // and installKeyboardTracking() manually lifts the card by
        // any keyboard height the window did not already absorb.
        // FLAG_LAYOUT_IN_SCREEN and FLAG_WATCH_OUTSIDE_TOUCH are gone:
        // the former opts out of inset-driven resizing, the latter
        // could report keyboard taps as outside touches. Outside-tap
        // to close is handled against the card bounds instead.
        cardView = card;
        card.setClickable(true); // taps on the card never close it
        baseBottomMargin = dp(ctx, 18);
        currentBottomPad = baseBottomMargin;
        targetImeBottom = 0;
        imeAnimating = false;
        root = new FrameLayout(ctx);
        root.setPadding(0, 0, 0, baseBottomMargin);
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
            width, FrameLayout.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        root.addView(card, cardLp);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            FloatingAvatar.overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = 0;
        lp.y = 0;
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        installKeyboardTracking(ctx);
        root.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN
                    && cardView != null) {
                Rect bounds = new Rect(cardView.getLeft(),
                    cardView.getTop(), cardView.getRight(),
                    cardView.getBottom());
                if (!bounds.contains((int) e.getX(), (int) e.getY()))
                    close();
            }
            return true;
        });
        wm.addView(root, lp);
        root.requestApplyInsets();

        card.setAlpha(0f);
        card.setTranslationY(dp(ctx, 28));
        card.animate().alpha(1f).translationY(0f).setDuration(220).start();

        input.requestFocus();
        MAIN.postDelayed(() -> {
            try {
                InputMethodManager imm = (InputMethodManager)
                    ctx.getSystemService(Context.INPUT_METHOD_SERVICE);
                imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            } catch (Exception ignored) {}
        }, 180);
    }

    public static void close() {
        MAIN.post(() -> {
            synchronized (FloatingMessage.class) {
                if (padAnimator != null) {
                    padAnimator.cancel(); padAnimator = null;
                }
                if (root != null && layoutListener != null) {
                    try {
                        ViewTreeObserver vto = root.getViewTreeObserver();
                        if (vto.isAlive())
                            vto.removeOnGlobalLayoutListener(layoutListener);
                    } catch (Exception ignored) {}
                }
                layoutListener = null;
                imeAnimating = false;
                targetImeBottom = 0;
                if (root != null && appCtx != null) {
                    try {
                        InputMethodManager imm = (InputMethodManager)
                            appCtx.getSystemService(Context.INPUT_METHOD_SERVICE);
                        imm.hideSoftInputFromWindow(root.getWindowToken(), 0);
                    } catch (Exception ignored) {}
                    try {
                        WindowManager wm = (WindowManager) appCtx
                            .getSystemService(Context.WINDOW_SERVICE);
                        wm.removeView(root);
                    } catch (Exception ignored) {}
                }
                root = null;
                cardView = null;
                capturedContext = null;
            }
        });
    }
}
