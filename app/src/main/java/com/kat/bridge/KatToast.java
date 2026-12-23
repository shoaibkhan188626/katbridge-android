package com.kat.bridge;
import android.app.Activity;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

// shadcn-style toast/banner: popover card, violet ring accent,
// Catherine avatar thumb, slide+fade. In-app it floats
// over the current activity; from the service (/toast) it uses a
// SYSTEM_ALERT_WINDOW overlay when "Display over other apps" is
// granted, else falls back to a plain Toast. Never blocks.
public class KatToast {
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static View currentOverlay;
    static Runnable currentRemoval;
    static View currentInApp;
    static Runnable currentInAppRemoval;

    static int dp(Context c, int v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }
    static LinearLayout buildBanner(Context c, String title, String msg) {
        return buildBanner(c, title, msg, null);
    }
    static LinearLayout buildBanner(Context c, String title, String msg,
                                    String actionLabel) {
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        // shadcn Toast: popover surface, border and large radius.
        card.setBackground(Shadcn.popover(c, Shadcn.RADIUS_2XL));
        card.setPadding(dp(c, Shadcn.SPACE_3), dp(c, 10),
            dp(c, Shadcn.SPACE_4), dp(c, 10));
        card.setElevation(dp(c, 12));
        // Avatar thumb (cat_idle sprite, shared decode), circular.
        ImageView avatar = new ImageView(c);
        try {
            Bitmap bmp = CatSprites.frame(c, CatSprites.IDLE);
            if (bmp != null) avatar.setImageBitmap(bmp);
        } catch (Exception ignored) {}
        avatar.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int av = dp(c, 40);
        LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(av, av);
        avLp.rightMargin = dp(c, 11);
        avatar.setLayoutParams(avLp);
        avatar.setClipToOutline(true);
        avatar.setOutlineProvider(new ViewOutlineProvider() {
            public void getOutline(View v, Outline o) {
                o.setOval(0, 0, v.getWidth(), v.getHeight());
            }
        });
        // Emerald ring behind avatar.
        FrameLayout ringWrap = new FrameLayout(c);
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setColor(Color.TRANSPARENT);
        ring.setStroke(dp(c, 2), Shadcn.PRIMARY);
        ringWrap.setBackground(ring);
        ringWrap.setPadding(dp(c, 2), dp(c, 2), dp(c, 2), dp(c, 2));
        ringWrap.addView(avatar);
        LinearLayout.LayoutParams ringLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ringLp.rightMargin = dp(c, 11);
        ringWrap.setLayoutParams(ringLp);
        card.addView(ringWrap);

        LinearLayout texts = new LinearLayout(c);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(c);
        t.setText(title != null ? title : "Catherine");
        t.setTextSize(Shadcn.TEXT_SM);
        t.setTextColor(Shadcn.POPOVER_FOREGROUND);
        t.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
            android.graphics.Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        texts.addView(t);
        TextView m = new TextView(c);
        m.setText(msg != null ? msg : "");
        m.setTextSize(Shadcn.TEXT_SM);
        m.setTextColor(Shadcn.MUTED_FOREGROUND);
        m.setIncludeFontPadding(false);
        m.setPadding(0, dp(c, 2), 0, 0);
        m.setMaxLines(3);
        texts.addView(m);
        card.addView(texts, new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        if (actionLabel != null && !actionLabel.isEmpty()) {
            TextView action = new TextView(c);
            action.setText(actionLabel);
            action.setTextSize(Shadcn.TEXT_SM);
            action.setTextColor(Color.WHITE);
            action.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
            action.setGravity(Gravity.CENTER);
            action.setIncludeFontPadding(false);
            GradientDrawable pill = new GradientDrawable();
            pill.setShape(GradientDrawable.RECTANGLE);
            pill.setCornerRadius(dp(c, 999));
            pill.setColor(Shadcn.PRIMARY);
            action.setBackground(pill);
            action.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
            LinearLayout.LayoutParams actionLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
            actionLp.leftMargin = dp(c, 12);
            action.setLayoutParams(actionLp);
            card.addView(action);
        }
        return card;
    }
    static void animateIn(View v) {
        v.setAlpha(0f);
        v.setTranslationY(-dp(v.getContext(), 24));
        v.animate().alpha(1f).translationY(0).setDuration(320)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
    }
    // In-app premium toast over the activity content.
    public static void show(final Activity a, final String msg) {
        show(a, "Catherine", msg, null, null, 3200);
    }
    public static void show(final Activity a, final String title,
                            final String msg, final String actionLabel,
                            final Runnable onTap, final long durationMs) {
        MAIN.post(() -> {
            try {
                final ViewGroup decor = (ViewGroup) a.getWindow().getDecorView();
                if (currentInApp != null) {
                    try { ((ViewGroup) currentInApp.getParent())
                        .removeView(currentInApp); } catch (Exception ignored) {}
                    currentInApp = null;
                }
                if (currentInAppRemoval != null)
                    MAIN.removeCallbacks(currentInAppRemoval);
                final LinearLayout banner = buildBanner(a, title, msg, actionLabel);
                FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP);
                lp.leftMargin = dp(a, 16); lp.rightMargin = dp(a, 16);
                lp.topMargin = dp(a, 44);
                banner.setLayoutParams(lp);
                decor.addView(banner);
                currentInApp = banner;
                animateIn(banner);
                currentInAppRemoval = () -> {
                    banner.animate().alpha(0f).translationY(-dp(a, 16))
                        .setDuration(260)
                        .withEndAction(() -> {
                            try { decor.removeView(banner); }
                            catch (Exception ignored) {}
                            if (currentInApp == banner) currentInApp = null;
                        }).start();
                };
                if (onTap != null) {
                    banner.setOnClickListener(v -> {
                        if (currentInAppRemoval != null) {
                            MAIN.removeCallbacks(currentInAppRemoval);
                            currentInAppRemoval.run();
                        }
                        try { onTap.run(); } catch (Exception ignored) {}
                    });
                }
                MAIN.postDelayed(currentInAppRemoval, durationMs);
            } catch (Exception e) {
                Toast.makeText(a, String.valueOf(msg), Toast.LENGTH_LONG).show();
            }
        });
    }
    public static void dismissOverlay() {
        MAIN.post(() -> {
            try {
                if (currentRemoval != null) {
                    MAIN.removeCallbacks(currentRemoval);
                    currentRemoval.run();
                } else if (currentOverlay != null) {
                    WindowManager wm = (WindowManager) currentOverlay.getContext()
                        .getSystemService(Context.WINDOW_SERVICE);
                    if (wm != null) wm.removeView(currentOverlay);
                    currentOverlay = null;
                }
            } catch (Exception ignored) {}
        });
    }
    // Service-side (/toast): overlay banner if permitted, else plain toast.
    // Returns "overlay", "toast", describing what was shown.
    public static String showOverlay(final Context c, final String msg) {
        return showOverlay(c, msg, null);
    }
    // v4.3 OTA: tappable banner (tap runs onTap, e.g. launch installer).
    // Without overlay grant it falls back to a plain toast — the tap
    // target is then Settings > Software update / POST /update/install.
    public static String showOverlay(final Context c, final String msg,
                                     final Runnable onTap) {
        return showOverlay(c, "Catherine", msg, null, onTap,
            onTap != null ? 12000 : 3600);
    }
    public static String showOverlay(final Context c, final String title,
                                     final String msg,
                                     final String actionLabel,
                                     final Runnable onTap,
                                     final long durationMs) {
        final String[] how = {"toast"};
        MAIN.post(() -> {
            boolean canOverlay = Build.VERSION.SDK_INT < 23
                || Settings.canDrawOverlays(c);
            if (!canOverlay) {
                Toast.makeText(c, String.valueOf(msg), Toast.LENGTH_LONG).show();
                return;
            }
            try {
                WindowManager wm = (WindowManager) c.getSystemService(Context.WINDOW_SERVICE);
                if (currentOverlay != null) {
                    try { wm.removeView(currentOverlay); } catch (Exception ignored) {}
                    currentOverlay = null;
                }
                if (currentRemoval != null) MAIN.removeCallbacks(currentRemoval);
                final LinearLayout banner = buildBanner(c, title, msg, actionLabel);
                int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
                int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
                if (onTap == null)
                    flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT, type,
                    flags,
                    android.graphics.PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.TOP;
                lp.x = 0; lp.y = dp(c, 44);
                // Side margins via padding wrapper.
                FrameLayout wrap = new FrameLayout(c);
                wrap.setPadding(dp(c, 16), 0, dp(c, 16), 0);
                wrap.addView(banner);
                wm.addView(wrap, lp);
                currentOverlay = wrap;
                animateIn(banner);
                if (onTap != null) {
                    banner.setOnClickListener(v -> {
                        if (currentRemoval != null) {
                            MAIN.removeCallbacks(currentRemoval);
                            currentRemoval.run();
                        }
                        try { onTap.run(); } catch (Exception ignored) {}
                    });
                }
                currentRemoval = () -> {
                    banner.animate().alpha(0f).translationY(-dp(c, 16))
                        .setDuration(260)
                        .withEndAction(() -> {
                            try { wm.removeView(wrap); } catch (Exception ignored) {}
                            if (currentOverlay == wrap) currentOverlay = null;
                        }).start();
                };
                MAIN.postDelayed(currentRemoval, durationMs);
            } catch (Exception e) {
                Toast.makeText(c, String.valueOf(msg), Toast.LENGTH_LONG).show();
            }
        });
        boolean canOverlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
        return canOverlay ? "overlay" : "toast";
    }
    public static boolean overlayGranted(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }
}
