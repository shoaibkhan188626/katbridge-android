package com.kat.bridge;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

// Catherine's animated avatar ON the home screen (v4.5 sprites),
// Muse-app style. Android AppWidgets cannot animate, so this is a
// chat-head floating overlay (SYSTEM_ALERT_WINDOW): circular 3D sprite
// (AvatarView — blink/look/wink/laugh, wave on tap + ~every 20s) with
// emerald/gold ring and presence dot. Draggable, snaps to the nearest
// screen edge, position + enabled state remembered in prefs. While
// dragging, a dismiss X target appears at bottom centre: dropping
// on/near it, or dragging her to the bottom edge, hides her (enabled
// off — re-enable in Settings or POST /avatar). Tap = wave + Catherine's
// real voice clip (never Google TTS). Double-tap = open app. Long-press
// = mini menu (Open app / Speak / Hide). Owned by the foreground
// BridgeService process, so it survives closing the app UI.
public class FloatingAvatar {
    static final String PREFS = "katbridge";
    static final String KEY_ENABLED = "avatar_enabled";
    static final String KEY_X = "avatar_x";
    static final String KEY_Y = "avatar_y";
    static final int SIZE_DP = 76;
    static final Handler MAIN = new Handler(Looper.getMainLooper());

    static FrameLayout root;
    static FrameLayout menu;
    static FrameLayout dismiss;
    static FrameLayout speakingPill;
    static final Runnable speakingTimeout = () -> {
        // No reply in ~20s (offline): silent wave only, no canned clip.
        clearSpeakingState();
        if (FloatingAvatar.avatarView != null) FloatingAvatar.avatarView.wave();
    };
    static TextView dismissX;
    static boolean dismissHot = false;
    static AvatarView avatarView;
    static WindowManager.LayoutParams lp;
    static Context appCtx;

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
    public static boolean overlayGranted(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }
    public static boolean isEnabled(Context c) {
        return prefs(c).getBoolean(KEY_ENABLED, false);
    }
    public static synchronized boolean isShowing() { return root != null; }

    public static synchronized JSONObject status(Context c) throws Exception {
        return new JSONObject().put("ok", true)
            .put("showing", isShowing())
            .put("enabled", isEnabled(c))
            .put("overlayGranted", overlayGranted(c))
            .put("needsPermission", !overlayGranted(c)
                ? "Display over other apps (KatBridge Settings)" : JSONObject.NULL);
    }

    // POST /avatar {show:true|false} or {action:"show"|"hide"|"toggle"}
    public static synchronized JSONObject handle(Context c, JSONObject json)
            throws Exception {
        String action = json.optString("action", "").toLowerCase();
        boolean show;
        if (action.equals("show")) show = true;
        else if (action.equals("hide")) show = false;
        else if (action.equals("toggle")) show = !isShowing();
        else if (json.has("show")) show = json.optBoolean("show");
        else if (json.has("hide")) show = !json.optBoolean("hide");
        else return status(c);
        return show ? show(c) : hide(c);
    }

    public static synchronized JSONObject show(final Context c) throws Exception {
        prefs(c).edit().putBoolean(KEY_ENABLED, true).apply();
        if (!overlayGranted(c)) {
            return new JSONObject().put("ok", false).put("showing", false)
                .put("enabled", true).put("overlayGranted", false)
                .put("error", "Display over other apps not granted — "
                    + "grant it in KatBridge Settings, then she appears");
        }
        if (isShowing()) return status(c);
        final Context ctx = c.getApplicationContext();
        appCtx = ctx;
        MAIN.post(() -> {
            synchronized (FloatingAvatar.class) {
                if (root != null) return;
                try { attach(ctx); } catch (Exception ignored) {}
            }
        });
        JSONObject o = status(c);
        o.put("showing", true);
        return o;
    }

    public static synchronized JSONObject hide(Context c) throws Exception {
        prefs(c).edit().putBoolean(KEY_ENABLED, false).apply();
        MAIN.post(() -> { synchronized (FloatingAvatar.class) { detach(); } });
        JSONObject o = status(c);
        o.put("showing", false);
        return o;
    }

    // Called when BridgeService starts: restore her if she was on.
    public static void restoreIfEnabled(Context c) {
        try { if (isEnabled(c) && overlayGranted(c)) show(c); }
        catch (Exception ignored) {}
    }
    // Called when BridgeService is destroyed: no orphan overlay.
    public static void onServiceDestroy() {
        MAIN.post(() -> { synchronized (FloatingAvatar.class) { detach(); } });
    }

    static int overlayType() {
        return Build.VERSION.SDK_INT >= 26
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
    }

    static void attach(final Context ctx) {
        final WindowManager wm =
            (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        final int size = dp(ctx, SIZE_DP);
        SharedPreferences p = prefs(ctx);
        int x = p.getInt(KEY_X, dm.widthPixels - size - dp(ctx, 12));
        int y = p.getInt(KEY_Y, Math.round(dm.heightPixels * 0.35f));
        x = Math.max(0, Math.min(x, dm.widthPixels - size));
        y = Math.max(0, Math.min(y, dm.heightPixels - size));

        AvatarView avatar = new AvatarView(ctx, SIZE_DP);
        avatarView = avatar;
        root = new FrameLayout(ctx);
        root.addView(avatar, new FrameLayout.LayoutParams(size, size));
        // Small emerald chat badge (v4.8): tap her anywhere to message.
        TextView badge = new TextView(ctx);
        badge.setText("✎");
        badge.setTextSize(13);
        badge.setTextColor(Shadcn.PRIMARY_FOREGROUND);
        badge.setGravity(Gravity.CENTER);
        badge.setIncludeFontPadding(false);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.OVAL);
        badgeBg.setColor(Shadcn.PRIMARY);
        badgeBg.setStroke(Math.max(1, dp(ctx, 1)),
            Color.argb(180, 255, 255, 255));
        badge.setBackground(badgeBg);
        badge.setElevation(dp(ctx, 6));
        FrameLayout.LayoutParams badgeLp = new FrameLayout.LayoutParams(
            dp(ctx, 30), dp(ctx, 30));
        badgeLp.gravity = Gravity.BOTTOM | Gravity.START;
        root.addView(badge, badgeLp);

        lp = new WindowManager.LayoutParams(size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = x; lp.y = y;
        wm.addView(root, lp);

        root.setOnTouchListener(new View.OnTouchListener() {
            float downRawX, downRawY;
            int startX, startY;
            long downAt, lastTapAt;
            boolean dragging, longPressed, downOnBadge;
            final Runnable longPress = () -> {
                longPressed = true;
                showMenu(ctx);
            };
            public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downRawX = e.getRawX(); downRawY = e.getRawY();
                        startX = lp.x; startY = lp.y;
                        downAt = System.currentTimeMillis();
                        dragging = false; longPressed = false;
                        // Chat badge = bottom-left 36dp zone: tap there
                        // opens the composer; tap on her = dynamic voice.
                        downOnBadge = e.getX() < dp(ctx, 36)
                            && e.getY() > dp(ctx, SIZE_DP - 36);
                        MAIN.postDelayed(longPress, 480);
                        return true;
                    case MotionEvent.ACTION_MOVE: {
                        float dx = e.getRawX() - downRawX;
                        float dy = e.getRawY() - downRawY;
                        if (Math.abs(dx) > dp(ctx, 8) || Math.abs(dy) > dp(ctx, 8)) {
                            if (!dragging) showDismiss(ctx);
                            dragging = true;
                            MAIN.removeCallbacks(longPress);
                            hideMenu();
                        }
                        if (dragging) {
                            lp.x = startX + Math.round(dx);
                            lp.y = startY + Math.round(dy);
                            try { wm.updateViewLayout(root, lp); }
                            catch (Exception ignored) {}
                            updateDismissHot(ctx);
                        }
                        return true;
                    }
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        MAIN.removeCallbacks(longPress);
                        if (longPressed) { hideDismiss(); return true; }
                        if (dragging) {
                            boolean drop = e.getActionMasked()
                                == MotionEvent.ACTION_UP
                                && isDismissDrop(ctx);
                            hideDismiss();
                            if (drop) {
                                // Dragged onto the X / bottom edge:
                                // hide her, enabled off (Settings or
                                // POST /avatar brings her back).
                                try { hide(ctx); } catch (Exception ignored) {}
                                KatToast.showOverlay(ctx,
                                    "Catherine hidden — re-enable her in "
                                    + "KatBridge Settings 💚");
                            } else {
                                if (root != null) {
                                    root.setScaleX(1f); root.setScaleY(1f);
                                }
                                snapToEdge(ctx, wm);
                            }
                            return true;
                        }
                        long now = System.currentTimeMillis();
                        if (now - downAt < 400) {
                            if (now - lastTapAt < 350) {
                                lastTapAt = 0;
                                openApp(ctx);
                            } else {
                                lastTapAt = now;
                                final boolean badge = downOnBadge;
                                // Wait briefly so a double-tap doesn't
                                // also fire. Single tap (v4.8): on her
                                // = dynamic voice request (fresh line,
                                // no canned clips); on the ✎ badge =
                                // screen-aware message composer.
                                MAIN.postDelayed(() -> {
                                    if (lastTapAt == now) {
                                        if (badge) {
                                            if (avatarView != null)
                                                avatarView.wave();
                                            FloatingMessage.toggle(ctx);
                                        } else {
                                            new Thread(() ->
                                                DynamicVoice.request(ctx,
                                                    "avatar_tap")).start();
                                        }
                                    }
                                }, 360);
                            }
                        }
                        return true;
                }
                return false;
            }
        });
    }

    // ---- Drag-down-to-dismiss target (bottom centre X) ----
    static final int DISMISS_DP = 72, DISMISS_MARGIN_DP = 36;

    static void showDismiss(final Context ctx) {
        if (dismiss != null) return;
        try {
            WindowManager wm = (WindowManager)
                ctx.getSystemService(Context.WINDOW_SERVICE);
            int size = dp(ctx, DISMISS_DP);
            dismissX = new TextView(ctx);
            dismissX.setText("✕");
            dismissX.setTextSize(30);
            dismissX.setTextColor(Color.WHITE);
            dismissX.setGravity(Gravity.CENTER);
            dismissX.setIncludeFontPadding(false);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(Color.argb(232, 24, 24, 28));
            bg.setStroke(Math.max(1, dp(ctx, 1)),
                Color.argb(170, 255, 255, 255));
            dismissX.setBackground(bg);
            dismissX.setElevation(dp(ctx, 12));
            dismiss = new FrameLayout(ctx);
            dismiss.addView(dismissX,
                new FrameLayout.LayoutParams(size, size));
            WindowManager.LayoutParams dlp = new WindowManager.LayoutParams(
                size, size, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
            dlp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            dlp.y = dp(ctx, DISMISS_MARGIN_DP);
            wm.addView(dismiss, dlp);
            dismissHot = false;
            dismiss.setAlpha(0f);
            dismiss.setScaleX(0.7f); dismiss.setScaleY(0.7f);
            dismiss.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(180).start();
        } catch (Exception ignored) { dismiss = null; dismissX = null; }
    }

    // Centre of the X target in the same (top-left origin, full-screen)
    // coordinates lp.x/lp.y use.
    static float[] dismissCenter(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return new float[]{dm.widthPixels / 2f,
            dm.heightPixels - dp(ctx, DISMISS_MARGIN_DP + DISMISS_DP / 2)};
    }
    static boolean isDismissDrop(Context ctx) {
        if (lp == null) return false;
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int size = dp(ctx, SIZE_DP);
        float cx = lp.x + size / 2f, cy = lp.y + size / 2f;
        float[] t = dismissCenter(ctx);
        double dist = Math.hypot(cx - t[0], cy - t[1]);
        // On/near the X, or dragged right down to the bottom edge
        // (centre within 56dp of it — normal edge-parking snaps with a
        // 24dp margin, centre 62dp up, so parking never dismisses).
        return dist < dp(ctx, 100) || cy >= dm.heightPixels - dp(ctx, 56);
    }
    static void updateDismissHot(Context ctx) {
        boolean hot = isDismissDrop(ctx);
        if (hot == dismissHot) return;
        dismissHot = hot;
        if (dismissX != null) {
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(hot ? Color.argb(245, 214, 40, 57)
                            : Color.argb(232, 24, 24, 28));
            bg.setStroke(Math.max(1, dp(ctx, 1)),
                hot ? Color.WHITE : Color.argb(170, 255, 255, 255));
            dismissX.setBackground(bg);
        }
        if (dismiss != null)
            dismiss.animate().scaleX(hot ? 1.18f : 1f)
                .scaleY(hot ? 1.18f : 1f).setDuration(140).start();
        if (root != null) {
            root.animate().scaleX(hot ? 0.85f : 1f)
                .scaleY(hot ? 0.85f : 1f).setDuration(140).start();
            if (hot) root.performHapticFeedback(
                android.view.HapticFeedbackConstants.LONG_PRESS);
        }
    }
    static void hideDismiss() {
        if (dismiss != null && appCtx != null) {
            try {
                WindowManager wm = (WindowManager)
                    appCtx.getSystemService(Context.WINDOW_SERVICE);
                wm.removeView(dismiss);
            } catch (Exception ignored) {}
        }
        dismiss = null;
        dismissX = null;
        dismissHot = false;
    }

    static void snapToEdge(final Context ctx, final WindowManager wm) {
        if (root == null || lp == null) return;
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int size = dp(ctx, SIZE_DP);
        int margin = dp(ctx, 8);
        final int targetX = (lp.x + size / 2 < dm.widthPixels / 2)
            ? margin : dm.widthPixels - size - margin;
        lp.y = Math.max(margin,
            Math.min(lp.y, dm.heightPixels - size - dp(ctx, 24)));
        final int fromX = lp.x;
        final long start = System.currentTimeMillis();
        final Runnable step = new Runnable() {
            public void run() {
                if (root == null || lp == null) return;
                float t = Math.min(1f,
                    (System.currentTimeMillis() - start) / 220f);
                float ease = 1f - (1f - t) * (1f - t);
                lp.x = Math.round(fromX + (targetX - fromX) * ease);
                try { wm.updateViewLayout(root, lp); }
                catch (Exception ignored) {}
                if (t < 1f) MAIN.postDelayed(this, 16);
                else prefs(ctx).edit().putInt(KEY_X, lp.x)
                    .putInt(KEY_Y, lp.y).apply();
            }
        };
        MAIN.post(step);
    }

    static void openApp(Context ctx) {
        hideMenu();
        try {
            Intent i = new Intent(ctx, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            ctx.startActivity(i);
        } catch (Exception ignored) {}
    }

    static TextView menuItem(Context ctx, String label, Runnable action) {
        TextView t = new TextView(ctx);
        t.setText(label);
        t.setTextSize(15);
        t.setTextColor(Shadcn.POPOVER_FOREGROUND);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        t.setPadding(dp(ctx, 18), dp(ctx, 12), dp(ctx, 18), dp(ctx, 12));
        t.setOnClickListener(v -> { hideMenu(); action.run(); });
        return t;
    }

    static void showMenu(final Context ctx) {
        hideMenu();
        if (root == null || lp == null) return;
        try {
            WindowManager wm =
                (WindowManager) ctx.getSystemService(Context.WINDOW_SERVICE);
            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            // shadcn Dropdown Menu: popover surface + border + radius.
            card.setBackground(Shadcn.popover(ctx, Shadcn.RADIUS_XL));
            card.setElevation(dp(ctx, 14));
            card.addView(menuItem(ctx, "Message Catherine 💚",
                () -> FloatingMessage.show(ctx)));
            card.addView(menuItem(ctx, "Open KatBridge", () -> openApp(ctx)));
            card.addView(menuItem(ctx, "Speak, Catherine 💚", () ->
                new Thread(() -> DynamicVoice.request(ctx,
                    "speak_request")).start()));
            card.addView(menuItem(ctx, "Hide Catherine", () -> {
                try { hide(ctx); } catch (Exception ignored) {}
            }));
            menu = new FrameLayout(ctx);
            menu.addView(card);
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            int menuW = dp(ctx, 210);
            int x = lp.x + dp(ctx, SIZE_DP) / 2 < dm.widthPixels / 2
                ? lp.x + dp(ctx, SIZE_DP) + dp(ctx, 6)
                : lp.x - menuW - dp(ctx, 6);
            WindowManager.LayoutParams mlp = new WindowManager.LayoutParams(
                menuW, WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT);
            mlp.gravity = Gravity.TOP | Gravity.START;
            mlp.x = Math.max(dp(ctx, 8), x);
            mlp.y = Math.max(dp(ctx, 32), lp.y);
            menu.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE)
                    hideMenu();
                return false;
            });
            wm.addView(menu, mlp);
            card.setAlpha(0f);
            card.setScaleX(0.92f); card.setScaleY(0.92f);
            card.animate().alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(200).start();
            // Auto-dismiss so it never lingers over his screen.
            MAIN.postDelayed(FloatingAvatar::hideMenu, 6000);
        } catch (Exception ignored) {}
    }

    static void hideMenu() {
        if (menu != null && appCtx != null) {
            try {
                WindowManager wm = (WindowManager)
                    appCtx.getSystemService(Context.WINDOW_SERVICE);
                wm.removeView(menu);
            } catch (Exception ignored) {}
            menu = null;
        }
    }

    // ---- Dynamic-voice waiting state (v4.8) ----
    public static void showSpeakingState(final Context ctx) {
        MAIN.post(() -> {
            synchronized (FloatingAvatar.class) {
                MAIN.removeCallbacks(speakingTimeout);
                MAIN.postDelayed(speakingTimeout, 20000);
                if (speakingPill != null || root == null || lp == null) return;
                try {
                    WindowManager wm = (WindowManager)
                        ctx.getSystemService(Context.WINDOW_SERVICE);
                    TextView t = new TextView(ctx);
                    t.setText("Catherine is speaking…");
                    t.setTextSize(13);
                    t.setTextColor(Shadcn.PRIMARY_SOFT);
                    t.setTypeface(Typeface.create(
                        "sans-serif-medium", Typeface.NORMAL));
                    t.setIncludeFontPadding(false);
                    t.setPadding(dp(ctx, 14), dp(ctx, 8),
                        dp(ctx, 14), dp(ctx, 8));
                    t.setBackground(Shadcn.badgeBackground(
                        ctx, Shadcn.Variant.SECONDARY));
                    t.setElevation(dp(ctx, 12));
                    speakingPill = new FrameLayout(ctx);
                    speakingPill.addView(t);
                    DisplayMetrics dm =
                        ctx.getResources().getDisplayMetrics();
                    int pillW = dp(ctx, 196);
                    boolean leftSide = lp.x + dp(ctx, SIZE_DP) / 2
                        < dm.widthPixels / 2;
                    WindowManager.LayoutParams plp =
                        new WindowManager.LayoutParams(pillW,
                            WindowManager.LayoutParams.WRAP_CONTENT,
                            overlayType(),
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                            PixelFormat.TRANSLUCENT);
                    plp.gravity = Gravity.TOP | Gravity.START;
                    plp.x = leftSide ? lp.x + dp(ctx, SIZE_DP) + dp(ctx, 8)
                        : Math.max(dp(ctx, 8), lp.x - pillW - dp(ctx, 8));
                    plp.y = lp.y + dp(ctx, 18);
                    wm.addView(speakingPill, plp);
                    speakingPill.setAlpha(0f);
                    speakingPill.animate().alpha(1f).setDuration(200).start();
                } catch (Exception ignored) { speakingPill = null; }
            }
        });
    }

    public static void clearSpeakingState() {
        MAIN.post(() -> {
            synchronized (FloatingAvatar.class) {
                MAIN.removeCallbacks(speakingTimeout);
                if (speakingPill != null && appCtx != null) {
                    try {
                        WindowManager wm = (WindowManager) appCtx
                            .getSystemService(Context.WINDOW_SERVICE);
                        wm.removeView(speakingPill);
                    } catch (Exception ignored) {}
                }
                speakingPill = null;
            }
        });
    }

    // v4.12: charging reaction — happy bounce + wave if she's floating.
    public static void celebrate() {
        MAIN.post(() -> {
            synchronized (FloatingAvatar.class) {
                if (root == null) return;
                if (avatarView != null) avatarView.wave();
                root.animate().scaleX(1.18f).scaleY(1.18f).setDuration(220)
                    .setInterpolator(
                        new android.view.animation.OvershootInterpolator(2f))
                    .withEndAction(() -> {
                        if (root != null) root.animate().scaleX(1f).scaleY(1f)
                            .setDuration(320)
                            .setInterpolator(
                                new android.view.animation.OvershootInterpolator(1.6f))
                            .start();
                    }).start();
            }
        });
    }

    static void detach() {
        hideMenu();
        hideDismiss();
        clearSpeakingState();
        FloatingMessage.close();
        avatarView = null;
        if (root != null && appCtx != null) {
            try {
                WindowManager wm = (WindowManager)
                    appCtx.getSystemService(Context.WINDOW_SERVICE);
                wm.removeView(root);
            } catch (Exception ignored) {}
        }
        root = null;
        lp = null;
    }
}
