package com.kat.bridge;
import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.StatFs;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;

// KatBridge 4.18 — shadcn/ui design system translated to native views,
// retaining the luxury Prism/macOS identity. Semantic tokens and component
// recipes live in Shadcn.java; this activity composes them into cards,
// buttons, badges, inputs, switches, separators, tabs and dialogs.
public class MainActivity extends Activity {
    // shadcn semantic tokens (see Shadcn.java). Local aliases keep the
    // existing composition code readable while making the token layer the
    // single source of truth.
    static int BG = Shadcn.BACKGROUND;
    static int CARD = Shadcn.CARD;
    static int CARD2 = Shadcn.SECONDARY;
    static int BORDER = Shadcn.BORDER;
    static int SEPARATOR = Shadcn.SEPARATOR_COLOR;
    static int VIOLET = Shadcn.PRIMARY;
    static int VIOLET_SOFT = Shadcn.PRIMARY_SOFT;
    static int INDIGO = Shadcn.ACCENT;
    static int GREEN = Shadcn.SUCCESS;
    static int EMERALD = Shadcn.EMERALD;
    static int BLUE = Shadcn.INFO;
    static int ORANGE = Shadcn.WARNING;
    static int RED = Shadcn.DESTRUCTIVE;
    static int PURPLE = Shadcn.PRIMARY;
    static int TEAL = Shadcn.TEAL;
    static int LABEL = Shadcn.FOREGROUND;
    static int LABEL2 = Shadcn.MUTED_FOREGROUND;
    static int LABEL3 = Shadcn.MUTED_FOREGROUND_TERTIARY;
    static final int REQ_PROJECTION = 42;
    // v5.3: aliases follow the active theme; refresh after load/toggle.
    static void refreshAliases() {
        BG = Shadcn.BACKGROUND; CARD = Shadcn.CARD;
        CARD2 = Shadcn.SECONDARY; BORDER = Shadcn.BORDER;
        SEPARATOR = Shadcn.SEPARATOR_COLOR; VIOLET = Shadcn.PRIMARY;
        VIOLET_SOFT = Shadcn.PRIMARY_SOFT; INDIGO = Shadcn.ACCENT;
        GREEN = Shadcn.SUCCESS; EMERALD = Shadcn.EMERALD;
        BLUE = Shadcn.INFO; ORANGE = Shadcn.WARNING;
        RED = Shadcn.DESTRUCTIVE; PURPLE = Shadcn.PRIMARY;
        TEAL = Shadcn.TEAL; LABEL = Shadcn.FOREGROUND;
        LABEL2 = Shadcn.MUTED_FOREGROUND;
        LABEL3 = Shadcn.MUTED_FOREGROUND_TERTIARY;
    }

    FrameLayout content;
    LinearLayout tabBar;
    final List<TextView> tabLabels = new ArrayList<>();
    final List<Icons> tabIcons = new ArrayList<>();
    final List<LinearLayout> tabViews = new ArrayList<>();
    TextView bottomStatus;
    int currentTab = 0;
    String[] tabNames = {"Home", "Devices", "Today", "Activity"};
    String[] tabIcons_ = {"home", "devices", "today", "activity"};
    int deviceSegment = 0; boolean inSettings = false;
    // v5.2 navigation: tab history, per-tab scroll, overlay + sheet stack.
    final java.util.ArrayDeque<Integer> tabHistory = new java.util.ArrayDeque<>();
    final int[] tabScrollY = new int[4];
    int overlayScrollY = 0;
    String overlayName = null; // "settings" | "autonomy" | null
    Runnable overlayBack = null;
    boolean navBack = false;
    final java.util.ArrayDeque<android.app.Dialog> openDialogs =
        new java.util.ArrayDeque<>();
    // v5.2 PC online indicator: real health check, cached, honest age.
    static final String PC_IP = "100.x.x.x";
    static final int PC_PORT = 8788;
    int pcState = -1; // -1 checking/unknown, 0 offline, 1 online
    long pcCheckedAt = 0;
    boolean pcCheckInFlight = false;
    final java.util.List<View> pcDots = new ArrayList<>();
    final java.util.List<TextView> pcLabels = new ArrayList<>();
    String pcLabelText() {
        String when = pcCheckedAt == 0 ? "not checked yet"
            : "checked " + Math.max(0,
                (System.currentTimeMillis() - pcCheckedAt) / 60000) + "m ago";
        if (pcState == 1) return "PC online · " + when;
        if (pcState == 0) return "PC offline · " + when;
        return "PC checking… · " + when;
    }
    void paintPcIndicators() {
        int c = pcState == 1 ? GREEN : pcState == 0 ? RED : ORANGE;
        for (View d : pcDots)
            d.setBackground(Shadcn.surface(this, c, 999, Color.TRANSPARENT));
        for (TextView t : pcLabels) t.setText(pcLabelText());
    }
    void checkPc(boolean force) {
        long now = System.currentTimeMillis();
        if (pcCheckInFlight) return;
        if (!force && pcCheckedAt > 0 && now - pcCheckedAt < 30000) return;
        pcCheckInFlight = true;
        new Thread(() -> {
            boolean ok = false;
            java.net.HttpURLConnection conn = null;
            try {
                java.net.URL url = new java.net.URL(
                    "http://" + PC_IP + ":" + PC_PORT + "/health");
                conn = (java.net.HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(2500);
                conn.setReadTimeout(2500);
                conn.setRequestMethod("GET");
                ok = conn.getResponseCode() == 200;
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
            final boolean result = ok;
            ui.post(() -> {
                pcState = result ? 1 : 0;
                pcCheckedAt = System.currentTimeMillis();
                pcCheckInFlight = false;
                paintPcIndicators();
            });
        }).start();
    }
    // Dot + label row fragment; registers for live repaint.
    LinearLayout pcIndicatorRow() {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        View dot = new View(this);
        dot.setLayoutParams(new LinearLayout.LayoutParams(dp(9), dp(9)));
        TextView label = tv(pcLabelText(), 13, LABEL2, "sans-serif");
        label.setPadding(dp(8), 0, 0, 0);
        r.addView(dot); r.addView(label);
        pcDots.add(dot); pcLabels.add(label);
        paintPcIndicators();
        checkPc(false);
        return r;
    }
    android.content.SharedPreferences navPrefs() {
        return getSharedPreferences("kat_nav", MODE_PRIVATE);
    }
    void saveNav() {
        navPrefs().edit().putInt("tab", currentTab)
            .putInt("segment", deviceSegment).apply();
    }
    void saveScroll() {
        if (content == null || content.getChildCount() == 0) return;
        View child = content.getChildAt(0);
        if (child instanceof ScrollView) {
            if (overlayName != null) overlayScrollY = ((ScrollView) child).getScrollY();
            else tabScrollY[currentTab] = ((ScrollView) child).getScrollY();
        }
    }
    void restoreScroll(ScrollView p, int y) {
        if (y > 0) p.post(() -> p.scrollTo(0, y));
    }
    final Handler ui = new Handler(Looper.getMainLooper());
    Runnable refresher;
    // live views refreshed in place
    TextView homeStatus, homeDetail, homeBatteryPct, homeStorage;
    BatteryRing batteryRing;
    final List<Runnable> liveRefreshers = new ArrayList<>();

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    // v4.10: iOS-style press feedback — gentle scale-down + fade while
    // touched, spring back on release/cancel. Returns false so the
    // normal click (and ScrollView scrolling) still works.
    void addPressAnimation(final View v) {
        v.setOnTouchListener((view, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.97f).scaleY(0.97f).alpha(0.82f)
                        .setDuration(110)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f)
                        .setDuration(220)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f))
                        .start();
                    break;
            }
            return false;
        });
    }

    // ---------- iOS primitives ----------
    TextView tv(String text, float size, int color, String font) {
        TextView t = new TextView(this);
        t.setText(text); t.setTextSize(size); t.setTextColor(color);
        t.setTypeface(Typeface.create(font, Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }
    TextView largeTitle(String text) {
        TextView t = tv(text, 25, LABEL, "sans-serif-medium");
        t.setLetterSpacing(-0.01f);
        t.setPadding(0, dp(14), 0, dp(2));
        return t;
    }
    TextView subtitle(String text) {
        TextView t = tv(text, 14.5f, LABEL2, "sans-serif");
        t.setPadding(dp(4), dp(3), 0, dp(16));
        return t;
    }
    TextView sectionHeader(String text) {
        TextView t = tv(text, 17, LABEL, "sans-serif-medium");
        t.setPadding(dp(20), dp(26), dp(20), dp(10));
        return t;
    }
    // v5.0 header: title left, search + settings top-right (preview).
    LinearLayout appHeader(String title) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(20), dp(10), dp(9), dp(4));
        TextView t = tv(title, 25, LABEL, "sans-serif-medium");
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        h.addView(t);
        h.addView(headerIcon("search", this::showSearchSheet));
        h.addView(headerIcon("settings", this::showSettings));
        return h;
    }
    FrameLayout headerIcon(String icon, Runnable action) {
        FrameLayout f = new FrameLayout(this);
        f.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        Icons i = new Icons(this, icon, LABEL2, 21);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER);
        i.setLayoutParams(lp); f.addView(i);
        f.setOnClickListener(v -> action.run());
        addPressAnimation(f);
        return f;
    }
    // v5.0 bottom sheet (20dp top corners, drag handle, flat popover).
    android.app.Dialog bottomSheet(String title, LinearLayout body) {
        android.app.Dialog d = new android.app.Dialog(this);
        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setBackground(Shadcn.surface(this, Shadcn.POPOVER, 20, BORDER));
        sheet.setPadding(dp(20), dp(10), dp(20), dp(24));
        View handle = new View(this);
        handle.setBackground(Shadcn.surface(this, BORDER, 999, Color.TRANSPARENT));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(40), dp(4));
        hl.gravity = Gravity.CENTER_HORIZONTAL; hl.bottomMargin = dp(14);
        handle.setLayoutParams(hl); sheet.addView(handle);
        TextView t = tv(title, 17, LABEL, "sans-serif-medium");
        t.setPadding(0, 0, 0, dp(12)); sheet.addView(t);
        ScrollView sv = new ScrollView(this); sv.addView(body);
        sheet.addView(sv);
        d.setContentView(sheet);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setGravity(Gravity.BOTTOM);
            w.setLayout(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        }
        d.setOnDismissListener(x -> openDialogs.remove(d));
        openDialogs.push(d);
        d.show();
        sheet.setTranslationY(dp(40)); sheet.setAlpha(0f);
        sheet.animate().translationY(0).alpha(1f).setDuration(240).start();
        return d;
    }
    TextView footerNote(String text) {
        TextView t = tv(text, 13, LABEL2, "sans-serif");
        t.setLineSpacing(dp(3), 1f);
        t.setPadding(dp(20), dp(8), dp(20), 0);
        return t;
    }
    GradientDrawable rounded(int color, float radiusDp) {
        return Shadcn.surface(this, color, Math.round(radiusDp));
    }
    // shadcn Card with the Prism glass treatment.
    GradientDrawable glass(float radiusDp) {
        return Shadcn.cardGradient(this, Math.round(radiusDp));
    }
    GradientDrawable canvasBg() {
        return Shadcn.canvas(this);
    }
    // shadcn Badge. Variants: default/secondary/outline/destructive,
    // plus KatBridge success/warning status extensions.
    TextView badge(String text, Shadcn.Variant variant) {
        TextView b = tv(text, 13, LABEL, "sans-serif-medium");
        Shadcn.styleBadge(b, variant);
        return b;
    }
    void applyBadge(TextView b, String text, Shadcn.Variant variant) {
        b.setText(text);
        Shadcn.styleBadge(b, variant);
    }
    // shadcn Input: token surface, input border and violet focus ring.
    android.widget.EditText dialogInput(String text, String hint) {
        android.widget.EditText input = new android.widget.EditText(this);
        if (text != null) input.setText(text);
        if (hint != null) input.setHint(hint);
        Shadcn.styleInput(input);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(Shadcn.SPACE_5), dp(Shadcn.SPACE_2),
            dp(Shadcn.SPACE_5), dp(Shadcn.SPACE_2));
        input.setLayoutParams(lp);
        return input;
    }
    // Every AlertDialog is finished as a shadcn Dialog after show().
    android.app.AlertDialog showDialog(android.app.AlertDialog.Builder builder) {
        android.app.AlertDialog dialog = builder.show();
        Shadcn.styleDialog(dialog);
        openDialogs.push(dialog);
        dialog.setOnDismissListener(x -> openDialogs.remove(dialog));
        return dialog;
    }
    // Prism grouped glass card: 18dp radius, thin border, soft shadow.
    LinearLayout group(LinearLayout parent) {
        LinearLayout g = new LinearLayout(this);
        g.setOrientation(LinearLayout.VERTICAL);
        g.setBackground(glass(Shadcn.RADIUS_LG));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(20); lp.rightMargin = dp(20);
        g.setLayoutParams(lp);
        g.setClipToOutline(true);
        parent.addView(g);
        return g;
    }
    View separator() {
        // Hairline inset 56dp from left, like iOS grouped lists with icons.
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(dp(56), 1));
        wrap.addView(spacer);
        View line = new View(this);
        line.setBackgroundColor(SEPARATOR);
        line.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        wrap.addView(line);
        return wrap;
    }
    // v5.0: outline vector icon in a flat muted tile (no emoji/glyph).
    FrameLayout iconTile(String glyph, int color) { return iconTileFor(glyph, null); }
    FrameLayout iconTileFor(String glyph, String title) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Shadcn.surface(this, Shadcn.SECONDARY, Shadcn.RADIUS_MD, BORDER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(38), dp(38));
        lp.rightMargin = dp(12); f.setLayoutParams(lp);
        Icons i = new Icons(this, Icons.forRow(glyph, title), LABEL2, 20);
        i.setLayoutParams(new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        f.addView(i);
        return f;
    }
    interface Check { boolean get() throws Exception; }

    // iOS switch drawn natively: 51x31 track, white knob, green when on.
    static class IosSwitch extends View {
        boolean on;
        float frac = 0f; // 0 = off, 1 = on; animated on change (v4.10)
        android.animation.ValueAnimator anim;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        IosSwitch(android.content.Context c) { super(c); }
        protected void onMeasure(int w, int h) {
            float d = getResources().getDisplayMetrics().density;
            setMeasuredDimension(Math.round(51 * d), Math.round(31 * d));
        }
        void setOn(boolean v) {
            if (v == on && (frac == (v ? 1f : 0f))) { invalidate(); return; }
            on = v;
            float target = v ? 1f : 0f;
            if (anim != null) anim.cancel();
            anim = android.animation.ValueAnimator.ofFloat(frac, target);
            anim.setDuration(240);
            anim.setInterpolator(new android.view.animation.DecelerateInterpolator());
            anim.addUpdateListener(a -> { frac = (Float) a.getAnimatedValue(); invalidate(); });
            anim.start();
        }
        protected void onDraw(Canvas canvas) {
            float d = getResources().getDisplayMetrics().density;
            float w = 51 * d, h = 31 * d, r = h / 2;
            int offC = Shadcn.SWITCH_TRACK_OFF;
            int track = Color.rgb(
                (int) (Color.red(offC) + (Color.red(VIOLET) - Color.red(offC)) * frac),
                (int) (Color.green(offC) + (Color.green(VIOLET) - Color.green(offC)) * frac),
                (int) (Color.blue(offC) + (Color.blue(VIOLET) - Color.blue(offC)) * frac));
            paint.setColor(track);
            canvas.drawRoundRect(new RectF(0, 0, w, h), r, r, paint);
            float knobR = 13.5f * d;
            float cx = r + frac * (w - 2 * r);
            paint.setColor(Color.argb(40, 0, 0, 0));
            canvas.drawCircle(cx, h / 2 + d, knobR, paint);
            // Off: muted grey thumb on dark track (clearly off).
            // On: white thumb on violet track.
            int thumbOff = Shadcn.light ? Color.WHITE : Color.parseColor("#8E8E93");
            int thumb = Color.rgb(
                (int) (Color.red(thumbOff) + (255 - Color.red(thumbOff)) * frac),
                (int) (Color.green(thumbOff) + (255 - Color.green(thumbOff)) * frac),
                (int) (Color.blue(thumbOff) + (255 - Color.blue(thumbOff)) * frac));
            paint.setColor(thumb);
            canvas.drawCircle(cx, h / 2, knobR, paint);
            if (frac < 0.5f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.2f * d);
                paint.setColor(Shadcn.light ? Shadcn.INPUT : Color.parseColor("#3A3A3C"));
                canvas.drawRoundRect(new RectF(d/2, d/2, w - d/2, h - d/2),
                    r, r, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }
    }
    // Battery ring for Home.
    static class BatteryRing extends View {
        int percent = 0; boolean charging = false;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        BatteryRing(android.content.Context c) { super(c); }
        protected void onMeasure(int w, int h) {
            float d = getResources().getDisplayMetrics().density;
            setMeasuredDimension(Math.round(96 * d), Math.round(96 * d));
        }
        void set(int pct, boolean chg) { percent = pct; charging = chg; invalidate(); }
        protected void onDraw(Canvas canvas) {
            float d = getResources().getDisplayMetrics().density;
            float size = 96 * d, stroke = 9 * d, pad = stroke / 2 + 2 * d;
            RectF rect = new RectF(pad, pad, size - pad, size - pad);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(Shadcn.MUTED);
            canvas.drawArc(rect, 0, 360, false, paint);
            paint.setColor(percent <= 20 && !charging ? RED : VIOLET);
            canvas.drawArc(rect, -90, 360f * Math.max(0, Math.min(100, percent)) / 100f,
                false, paint);
        }
    }

    // v5.2 Apple Health ring: violet arc on neutral track.
    static class RingView extends View {
        float fraction = 0f; final int sizeDp;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        RingView(android.content.Context c, int sizeDp, float fraction) {
            super(c); this.sizeDp = sizeDp;
            this.fraction = Math.max(0f, Math.min(1f, fraction));
        }
        protected void onMeasure(int w, int h) {
            float d = getResources().getDisplayMetrics().density;
            setMeasuredDimension(Math.round(sizeDp * d), Math.round(sizeDp * d));
        }
        protected void onDraw(Canvas canvas) {
            float d = getResources().getDisplayMetrics().density;
            float size = sizeDp * d, stroke = Math.max(5 * d, size * 0.11f);
            float pad = stroke / 2 + d;
            RectF rect = new RectF(pad, pad, size - pad, size - pad);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(Shadcn.MUTED);
            canvas.drawArc(rect, 0, 360, false, paint);
            paint.setColor(VIOLET);
            if (fraction > 0)
                canvas.drawArc(rect, -90, 360f * fraction, false, paint);
        }
    }
    // Row: icon tile + title/subtitle + accessory (switch / value+chevron / pill)
    LinearLayout row(LinearLayout parent, String glyph, int iconColor,
                     String title, String subtitle, boolean last) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(16), dp(11), dp(16), dp(11));
        r.setMinimumHeight(dp(Shadcn.ROW_MIN_HEIGHT));
        r.addView(iconTileFor(glyph, title));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(
            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        texts.addView(tv(title, 15, LABEL, "sans-serif"));
        if (subtitle != null) {
            TextView s = tv(subtitle, 13, LABEL2, "sans-serif");
            s.setPadding(0, dp(2), dp(8), 0);
            texts.addView(s);
        }
        r.addView(texts);
        parent.addView(r);
        if (!last) parent.addView(separator());
        return r;
    }
    void addChevron(LinearLayout r, String value) {
        if (value != null) {
            TextView v = tv(value, 14, LABEL2, "sans-serif");
            v.setPadding(0, 0, dp(4), 0);
            r.addView(v);
        }
        r.addView(new Icons(this, "chev", LABEL3, 17));
    }
    // Toggle row wired to a real getter/setter; refreshes live.
    void toggleRow(LinearLayout parent, String glyph, int color, String title,
                   String subtitle, Check getter, java.util.function.Consumer<Boolean> setter,
                   boolean last) {
        LinearLayout r = row(parent, glyph, color, title, subtitle, last);
        IosSwitch sw = new IosSwitch(this);
        r.addView(sw);
        Runnable refresh = () -> { try { sw.setOn(getter.get()); } catch (Exception ignored) {} };
        liveRefreshers.add(refresh);
        refresh.run();
        View.OnClickListener click = v -> {
            boolean target = !sw.on;
            try { setter.accept(target); } catch (Exception e) { toast(e.getMessage()); }
            ui.postDelayed(() -> { refresh.run(); refreshLive(); }, 700);
        };
        r.setOnClickListener(click);
        sw.setOnClickListener(click);
        addPressAnimation(r);
    }
    // Action row (chevron), runs real work.
    void actionRow(LinearLayout parent, String glyph, int color, String title,
                   String subtitle, String value, Runnable action, boolean last) {
        LinearLayout r = row(parent, glyph, color, title, subtitle, last);
        addChevron(r, value);
        r.setOnClickListener(v -> {
            try { action.run(); } catch (Exception e) { toast(e.getMessage()); }
        });
        addPressAnimation(r);
    }
    // shadcn Button. Legacy color arguments select the variant.
    TextView iosButton(LinearLayout parent, String text, int bg, int fg, Runnable action) {
        TextView b = tv(text, 14.5f, fg, "sans-serif-medium");
        b.setGravity(Gravity.CENTER);
        Shadcn.Variant variant;
        if (bg == GREEN || bg == BLUE || bg == PURPLE || bg == EMERALD || bg == VIOLET) {
            variant = Shadcn.Variant.DEFAULT;
        } else if (fg == RED) {
            variant = Shadcn.Variant.DESTRUCTIVE;
        } else if (fg == ORANGE) {
            variant = Shadcn.Variant.WARNING;
        } else {
            variant = Shadcn.Variant.SECONDARY;
        }
        b.setBackground(Shadcn.buttonBackground(this, variant));
        b.setTextColor(Shadcn.buttonForeground(variant));
        b.setMinimumHeight(dp(Shadcn.BUTTON_HEIGHT_LG));
        b.setPadding(dp(10), dp(13), dp(10), dp(13));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(20); lp.rightMargin = dp(20); lp.topMargin = dp(12);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> { try { action.run(); } catch (Exception e) { toast(e.getMessage()); } });
        addPressAnimation(b);
        parent.addView(b);
        return b;
    }
    // Segmented control (iOS style) — used on Activity for log filter.
    LinearLayout segmented(String[] labels, int selected,
                           java.util.function.IntConsumer onSelect) {
        LinearLayout seg = new LinearLayout(this);
        seg.setOrientation(LinearLayout.HORIZONTAL);
        seg.setBackground(Shadcn.surface(this, Shadcn.MUTED, Shadcn.RADIUS_LG));
        seg.setPadding(dp(2), dp(2), dp(2), dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(20); lp.rightMargin = dp(20); lp.topMargin = dp(6);
        seg.setLayoutParams(lp);
        TextView[] items = new TextView[labels.length];
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            TextView t = tv(labels[i], 13, LABEL, "sans-serif-medium");
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(6), 0, dp(6));
            t.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            items[i] = t;
            seg.addView(t);
            t.setOnClickListener(v -> {
                for (int j = 0; j < items.length; j++) {
                    items[j].setBackground(j == idx
                        ? Shadcn.surface(this, Shadcn.ACCENT, Shadcn.RADIUS_MD) : null);
                    items[j].setTextColor(j == idx ? LABEL : LABEL2);
                }
                onSelect.accept(idx);
            });
            addPressAnimation(t);
        }
        items[selected].setBackground(Shadcn.surface(this, Shadcn.ACCENT, Shadcn.RADIUS_MD));
        return seg;
    }

    // ---------- lifecycle ----------
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Shadcn.load(this); refreshAliases();
        try {
            getWindow().setStatusBarColor(BG);
            getWindow().setNavigationBarColor(BG);
            if (Shadcn.light)
                getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                        | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        } catch (Throwable ignored) {}
        CrashLog.install(this);
        try {
            buildShell();
        } catch (Throwable e) {
            try {
                java.io.StringWriter sw = new java.io.StringWriter();
                e.printStackTrace(new java.io.PrintWriter(sw));
                TextView err = new TextView(this);
                err.setText("KatBridge hit an error starting up:\n\n" + sw);
                err.setTextColor(LABEL); err.setBackgroundColor(BG);
                err.setPadding(dp(20), dp(20), dp(20), dp(20));
                ScrollView sv = new ScrollView(this);
                sv.addView(err);
                setContentView(sv);
            } catch (Throwable ignored) {}
        }
    }
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleDeepLink(intent);
    }
    // v5.2 deep links: widgets, notification, reminders, shortcuts.
    // Extras: "tab" (0-3 or name), "segment" (0 phone / 1 PC),
    // "action" (notes|expense|salah|weather|settings|autonomy|privacy|search).
    void handleDeepLink(Intent intent) {
        if (intent == null || content == null) return;
        try {
            if (intent.hasExtra("segment"))
                deviceSegment = intent.getIntExtra("segment", 0) == 1 ? 1 : 0;
            int tab = -1;
            if (intent.hasExtra("tab")) {
                Object t = intent.getExtras().get("tab");
                if (t instanceof Number) tab = ((Number) t).intValue();
                else if (t != null) {
                    String name = t.toString().toLowerCase();
                    for (int i = 0; i < tabNames.length; i++)
                        if (tabNames[i].toLowerCase().equals(name)) tab = i;
                }
            }
            String action = intent.getStringExtra("action");
            if (tab >= 0 && tab < 4) showTab(tab);
            if (action != null) {
                switch (action) {
                    case "notes": showNotes(); break;
                    case "expense": showExpenseQuick(); break;
                    case "salah": showSalahDetail(); break;
                    case "weather": showWeatherDetail(); break;
                    case "settings": showSettings(); break;
                    case "update": showTab(0); showSettings(); break;
                    case "autonomy": showAutonomy(); break;
                    case "privacy": showPrivacySheet(); break;
                    case "search": showSearchSheet(); break;
                    default: V8Ui.runAction(this, action); break;
                }
            }
        } catch (Exception ignored) {}
    }
    // v5.2 back: sheet/dialog first, then overlay, then tab history,
    // then Home, then exit.
    public void onBackPressed() {
        while (!openDialogs.isEmpty()) {
            android.app.Dialog d = openDialogs.peek();
            if (d != null && d.isShowing()) { d.dismiss(); return; }
            openDialogs.pop();
        }
        if (overlayName != null) {
            Runnable back = overlayBack;
            overlayName = null; overlayBack = null; inSettings = false;
            if (back != null) back.run(); else showTab(currentTab);
            return;
        }
        if (!tabHistory.isEmpty()) {
            int prev = tabHistory.pop();
            navBack = true;
            showTab(prev);
            navBack = false;
            return;
        }
        if (currentTab != 0) { showTab(0); return; }
        super.onBackPressed();
    }
    void buildShell() {
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackground(canvasBg());
        content = new FrameLayout(this);
        content.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        shell.addView(content);
        // Tab bar: hairline on top, dark bar, indigo selected pill.
        View line = new View(this);
        line.setBackgroundColor(SEPARATOR);
        line.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        shell.addView(line);
        tabBar = new LinearLayout(this);
        tabBar.setOrientation(LinearLayout.HORIZONTAL);
        tabBar.setBackgroundColor(BG);
        tabBar.setPadding(dp(8), dp(7), dp(8), dp(11));
        for (int i = 0; i < tabNames.length; i++) {
            final int idx = i;
            LinearLayout tab = new LinearLayout(this);
            tab.setOrientation(LinearLayout.VERTICAL);
            tab.setGravity(Gravity.CENTER);
            tab.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Icons icon = new Icons(this, tabIcons_[i], LABEL2, 22);
            TextView label = tv(tabNames[i], 12, LABEL2, "sans-serif-medium");
            label.setGravity(Gravity.CENTER);
            label.setPadding(dp(4), dp(2), dp(4), 0);
            tab.setPadding(0, dp(7), 0, dp(7)); tab.setMinimumHeight(dp(56));
            tab.addView(icon); tab.addView(label);
            tabIcons.add(icon); tabLabels.add(label); tabViews.add(tab);
            tab.setOnClickListener(v -> {
                if (idx == currentTab && overlayName == null) {
                    if (content.getChildCount() > 0
                            && content.getChildAt(0) instanceof ScrollView)
                        ((ScrollView) content.getChildAt(0))
                            .smoothScrollTo(0, 0);
                    tabScrollY[idx] = 0;
                } else showTab(idx);
            });
            addPressAnimation(tab);
            tabBar.addView(tab);
        }
        shell.addView(tabBar);
        setContentView(shell);
        // v4.19: opening the UI is read-only w.r.t. a deliberate Stop.
        if (!AutoStart.isManualStop(this)) startSvc();
        deviceSegment = navPrefs().getInt("segment", 0) == 1 ? 1 : 0;
        int startTab = navPrefs().getInt("tab", 0);
        showTab(startTab >= 0 && startTab < 4 ? startTab : 0);
        tabHistory.clear();
        handleDeepLink(getIntent());
        // Live refresh every 3s while visible.
        refresher = new Runnable() {
            public void run() {
                refreshLive();
                ui.postDelayed(this, 3000);
            }
        };
        ui.postDelayed(refresher, 3000);
    }
    ScrollView page() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackground(canvasBg());
        scroll.setFillViewport(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(0), dp(4), dp(0), dp(28));
        scroll.addView(root);
        scroll.setTag(root);
        return scroll;
    }
    LinearLayout pageRoot(ScrollView s) { return (LinearLayout) s.getTag(); }
    void showTab(int idx) {
        if (idx < 0 || idx > 3) idx = 0;
        saveScroll();
        if (!navBack && overlayName == null && idx != currentTab) {
            tabHistory.remove(idx);
            tabHistory.push(currentTab);
            while (tabHistory.size() > 12) tabHistory.removeLast();
        }
        currentTab = idx;
        overlayName = null; overlayBack = null;
        pcDots.clear(); pcLabels.clear();
        liveRefreshers.clear();
        homeStatus = null; batteryRing = null;
        for (int i = 0; i < tabNames.length; i++) {
            int c = i == idx ? LABEL : LABEL3;
            tabIcons.get(i).setColor(c);
            tabLabels.get(i).setTextColor(c);
            tabViews.get(i).setBackground(i == idx
                ? Shadcn.surface(this, Shadcn.ACCENT, Shadcn.RADIUS_MD,
                    Color.TRANSPARENT) : null);
        }
        content.removeAllViews();
        inSettings = false;
        saveNav();
        ScrollView p;
        switch (idx) {
            case 1: p = devicesPage(); break;
            case 2: p = lifePage(); break;
            case 3: p = activityPage(); break;
            default: p = homePage(); break;
        }
        content.addView(p);
        restoreScroll(p, tabScrollY[idx]);
        // v4.10: soft page transition on tab switch.
        p.setAlpha(0f); p.setTranslationY(dp(10));
        p.animate().alpha(1f).translationY(0).setDuration(260)
            .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        refreshLive();
    }

    void showSettings() {
        saveScroll();
        inSettings = true; overlayName = "settings";
        overlayBack = () -> showTab(currentTab);
        liveRefreshers.clear();
        content.removeAllViews();
        ScrollView p = settingsPage(); content.addView(p);
        restoreScroll(p, overlayScrollY);
        refreshLive();
    }
    void showAutonomy() {
        saveScroll();
        inSettings = true; overlayName = "autonomy";
        overlayBack = this::showSettings;
        liveRefreshers.clear();
        content.removeAllViews();
        ScrollView p = autonomyPage(); content.addView(p);
        restoreScroll(p, overlayScrollY);
        refreshLive();
    }
    // v5.0 Devices: Phone / PC segmented switch (review).
    ScrollView devicesPage() {
        ScrollView p = page(); LinearLayout root = pageRoot(p);
        root.addView(appHeader("Devices"));
        final LinearLayout holder = new LinearLayout(this);
        holder.setOrientation(LinearLayout.VERTICAL);
        root.addView(segmented(new String[]{"Phone", "PC"}, deviceSegment, idx -> {
            deviceSegment = idx; saveNav(); showTab(1);
        }));
        LinearLayout pcBar = new LinearLayout(this);
        pcBar.setOrientation(LinearLayout.HORIZONTAL);
        pcBar.setGravity(Gravity.CENTER_VERTICAL);
        pcBar.setPadding(dp(20), dp(12), dp(20), dp(2));
        TextView pcTitle = tv("PC", 13, LABEL2, "sans-serif-medium");
        pcTitle.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        pcBar.addView(pcTitle);
        pcBar.addView(pcIndicatorRow());
        pcBar.setOnClickListener(v -> { checkPc(true); toast("Checking PC…"); });
        root.addView(pcBar);
        ScrollView sub = deviceSegment == 1 ? pcPage() : controlsPage();
        LinearLayout subRoot = pageRoot(sub);
        if (subRoot.getChildCount() > 0) subRoot.removeViewAt(0); // drop old header
        holder.addView(sub);
        root.addView(holder);
        return p;
    }
    // v5.4 system-wide search (apps/files/notes/tasks/actions).
    void showSearchSheet() { V8Ui.showSearch(this); }
    void showPrivacySheet() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(footerNote(PrivacyPause.label(this)
            + ". Local Salah, notes and reminders keep working."));
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        Runnable done = () -> { if (dlg[0] != null) dlg[0].dismiss(); refreshLive(); };
        iosButton(body, "Pause 15 minutes", CARD, LABEL, () -> {
            PrivacyPause.pauseMinutes(this, 15); BridgeService.refreshNotification(this);
            toast("Privacy paused for 15 minutes"); done.run(); });
        iosButton(body, "Pause 1 hour", CARD, LABEL, () -> {
            PrivacyPause.pauseMinutes(this, 60); BridgeService.refreshNotification(this);
            toast("Privacy paused for 1 hour"); done.run(); });
        iosButton(body, "Pause until I resume", CARD, LABEL, () -> {
            PrivacyPause.pauseMinutes(this, 0); BridgeService.refreshNotification(this);
            toast("Privacy paused until you resume it"); done.run(); });
        iosButton(body, "Resume remote access", GREEN, Color.WHITE, () -> {
            PrivacyPause.resume(this); BridgeService.refreshNotification(this);
            toast("Remote access resumed"); done.run(); });
        dlg[0] = bottomSheet("Privacy Pause", body);
    }
    void refreshLive() {
        checkPc(false);
        paintPcIndicators();
        if (bottomStatus != null) {
            String ip = TailscaleHelper.tailscaleIp(this);
            boolean paused = PrivacyPause.isPaused(this);
            bottomStatus.setText((paused ? "● Privacy paused"
                    : BridgeService.listening ? "● Bridge running"
                    : BridgeService.running ? "● Bridge starting" : "● Bridge stopped")
                + "   ·   " + (ip != null ? "Tailscale " + ip : "Tailscale off")
                + "   ·   KatBridge v5.7.0");
            bottomStatus.setTextColor(paused ? ORANGE
                    : BridgeService.listening ? GREEN : LABEL2);
        }
        for (Runnable r : new ArrayList<>(liveRefreshers)) {
            try { r.run(); } catch (Exception ignored) {}
        }
        if (currentTab == 0 && homeStatus != null) {
            boolean running = BridgeService.running;
            boolean paused = PrivacyPause.isPaused(this);
            String ip0 = TailscaleHelper.tailscaleIp(this);
            long last = BridgeService.lastRemoteAtMs;
            boolean recent = last > 0
                    && System.currentTimeMillis() - last < 5 * 60000L;
            homeStatus.setText(paused ? "Privacy paused"
                    : !running ? "Stopped"
                    : !BridgeService.listening ? "Starting…"
                    : ip0 == null
                        ? (TailscaleHelper.unverifiedVpnIp(this) != null
                            ? "Local only" : "Running")
                    : recent ? "Connected" : "Running");
            homeStatus.setTextColor(LABEL);
            if (homeDot != null) homeDot.setBackground(Shadcn.surface(this,
                paused ? ORANGE : recent && running ? Shadcn.SUCCESS
                    : running ? VIOLET_SOFT : RED, 999, Color.TRANSPARENT));
            String ip = ip0;
            String ver = "5.7.0";
            try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
            catch (Exception ignored) {}
            homeDetail.setText(paused
                ? PrivacyPause.label(this) + " · local features still work"
                : ip != null
                ? "http://" + ip + ":" + BridgeService.PORT + "  ·  v" + ver
                    + (last > 0 ? "  ·  last remote contact "
                        + Math.max(0, (System.currentTimeMillis() - last) / 60000)
                        + " min ago" : "  ·  no remote contact yet")
                : TailscaleHelper.unverifiedVpnIp(this) != null
                ? "Another VPN is active — Tailscale is off, so Catherine "
                    + "cannot reach this phone remotely"
                : "Tailscale off — bridge is running locally only");
            try {
                Intent bat = registerReceiver(null,
                    new android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED));
                if (bat != null) {
                    int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                    int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                    int status = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                    int pct = scale > 0 ? level * 100 / scale : 0;
                    boolean charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
                    if (batteryRing != null) batteryRing.set(pct, charging);
                    if (homeBatteryPct != null)
                        homeBatteryPct.setText(pct + "%" + (charging ? " · charging" : ""));
                }
                StatFs fs = new StatFs(Environment.getExternalStorageDirectory().getPath());
                if (homeStorage != null)
                    homeStorage.setText(String.format("%.0f GB free of %.0f GB",
                        fs.getAvailableBytes() / 1e9, fs.getTotalBytes() / 1e9));
            } catch (Exception ignored) {}
        }
    }

    // ---------- Home (v5.0, review/preview) ----------
    ScrollView homePage() {
        ScrollView p = page();
        LinearLayout root = pageRoot(p);
        // Header: Catherine avatar (tap to compose) + wordmark + search/settings.
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(15), dp(10), dp(9), dp(6));
        FrameLayout avatarWrap = new FrameLayout(this);
        avatarWrap.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        AvatarView avatar = new AvatarView(this, 38);
        avatar.setLayoutParams(new FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER));
        avatarWrap.addView(avatar);
        avatarWrap.setOnClickListener(v -> FloatingMessage.show(this));
        addPressAnimation(avatarWrap);
        head.addView(avatarWrap);
        TextView word = tv("KatBridge", 22, LABEL, "sans-serif-medium");
        word.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        word.setPadding(dp(6), 0, 0, 0);
        head.addView(word);
        // v5.3 theme toggle on Home: sun in dark, moon in light.
        head.addView(headerIcon(Shadcn.light ? "moon" : "sun", () -> {
            boolean nowLight = Shadcn.toggle(this);
            refreshAliases();
            toast(nowLight ? "Light theme" : "Dark theme");
            recreate();
        }));
        head.addView(headerIcon("search", this::showSearchSheet));
        head.addView(headerIcon("settings", this::showSettings));
        root.addView(head);

        // Hero status card: one distinctive detail, flat card, 14dp.
        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.VERTICAL);
        hero.setBackground(glass(Shadcn.RADIUS_LG));
        hero.setPadding(dp(18), dp(18), dp(18), dp(16));
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        heroLp.leftMargin = dp(20); heroLp.rightMargin = dp(20); heroLp.topMargin = dp(8);
        hero.setLayoutParams(heroLp);
        LinearLayout eyebrow = new LinearLayout(this);
        eyebrow.setOrientation(LinearLayout.HORIZONTAL);
        eyebrow.setGravity(Gravity.CENTER_VERTICAL);
        homeDot = new View(this);
        homeDot.setLayoutParams(new LinearLayout.LayoutParams(dp(7), dp(7)));
        eyebrow.addView(homeDot);
        TextView eb = tv("Phone bridge", 13, LABEL2, "sans-serif-medium");
        eb.setPadding(dp(8), 0, 0, 0); eyebrow.addView(eb);
        homeBatteryPct = tv("", 13, LABEL2, "sans-serif-medium");
        homeBatteryPct.setGravity(Gravity.RIGHT);
        homeBatteryPct.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        eyebrow.addView(homeBatteryPct);
        hero.addView(eyebrow);
        homeStatus = tv("", 34, LABEL, "sans-serif-medium");
        homeStatus.setPadding(0, dp(11), 0, dp(5));
        hero.addView(homeStatus);
        homeDetail = tv("", 13, LABEL2, "sans-serif");
        hero.addView(homeDetail);
        homeStorage = tv("", 13, LABEL2, "sans-serif");
        homeStorage.setPadding(0, dp(3), 0, 0);
        hero.addView(homeStorage);
        LinearLayout heroBtns = new LinearLayout(this);
        heroBtns.setOrientation(LinearLayout.HORIZONTAL);
        heroBtns.setPadding(0, dp(14), 0, 0);
        TextView pauseBtn = heroButton(PrivacyPause.isPaused(this) ? "Resume" : "Pause", true,
            () -> { if (PrivacyPause.isPaused(this)) {
                        PrivacyPause.resume(this); BridgeService.refreshNotification(this);
                        toast("Remote access resumed"); showTab(0);
                    } else showPrivacySheet(); });
        TextView detailsBtn = heroButton("Details", false, this::showConnectionSheet);
        LinearLayout.LayoutParams hb1 = new LinearLayout.LayoutParams(0, dp(48), 1f);
        hb1.rightMargin = dp(5); pauseBtn.setLayoutParams(hb1);
        LinearLayout.LayoutParams hb2 = new LinearLayout.LayoutParams(0, dp(48), 1f);
        hb2.leftMargin = dp(5); detailsBtn.setLayoutParams(hb2);
        heroBtns.addView(pauseBtn); heroBtns.addView(detailsBtn);
        hero.addView(heroBtns);
        root.addView(hero);

        // v5.4 morning briefing card.
        root.addView(sectionRow("Morning briefing", "Open",
            () -> V8Ui.showBriefing(this)));
        LinearLayout briefingCard = group(root);
        LinearLayout briefingRow = row(briefingCard, "sun", ORANGE,
            "Today at a glance", "Loading briefing…", true);
        // row subtitle is second text view; fill async.
        try {
            LinearLayout texts = (LinearLayout) briefingRow.getChildAt(1);
            TextView sub = (TextView) texts.getChildAt(1);
            V8Ui.fillBriefingCard(this, sub);
        } catch (Exception ignored) {}
        briefingRow.setOnClickListener(v -> V8Ui.showBriefing(this));
        addPressAnimation(briefingRow);

        // v5.1 Trust first: what Catherine can access, at what level,
        // and one prominent way to stop it. Recent actions follow
        // below (Recent activity, last 5 audit events).
        root.addView(sectionRow("Catherine's access", "Manage", this::showAutonomy));
        LinearLayout access = group(root);
        boolean pausedNow = PrivacyPause.isPaused(this);
        actionRow(access, "", pausedNow ? ORANGE : GREEN, "Remote access",
            pausedNow ? PrivacyPause.label(this)
                : "Tailscale only · local apps need a token",
            null, this::showPrivacySheet, false);
        actionRow(access, "", VIOLET, "Autonomy level",
            Autonomy.level(this)
                + (Autonomy.emergencyPaused(this) ? " · emergency paused" : "")
                + " · only destructive actions ask first",
            null, this::showAutonomy, false);
        actionRow(access, "", BLUE, "Capabilities",
            Autonomy.enabledCapCount(this) + " of " + Autonomy.CAPS.length
                + " on · tap to change",
            null, this::showAutonomy, false);
        LinearLayout pcRow = row(access, "", GREEN, "PC bridge",
            "Health check to the PC over Tailscale", false);
        pcRow.addView(pcIndicatorRow());
        pcRow.setOnClickListener(v -> { checkPc(true); toast("Checking PC…"); });
        addPressAnimation(pcRow);
        actionRow(access, "", RED, pausedNow ? "Resume remote access" : "Pause Catherine",
            pausedNow ? "Allow Tailscale access again"
                : "Suspend all remote access now",
            null, () -> {
                if (PrivacyPause.isPaused(this)) {
                    PrivacyPause.resume(this);
                    BridgeService.refreshNotification(this);
                    toast("Remote access resumed"); showTab(0);
                } else showPrivacySheet();
            }, false);
        actionRow(access, "", RED, "Stop bridge",
            "Stops the service and stays stopped",
            null, () -> { stopBridgeWithTailscale(); showTab(0); }, true);

        // Shortcuts: four pinned tiles, rest one tap away.
        root.addView(sectionRow("Shortcuts", "View all", this::showAllShortcutsSheet));
        LinearLayout pins = new LinearLayout(this);
        pins.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pinsLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pinsLp.leftMargin = dp(20); pinsLp.rightMargin = dp(20);
        pins.setLayoutParams(pinsLp);
        // v5.4 custom dashboard: first four visible in user order.
        java.util.List<Object[]> pinnedList = new java.util.ArrayList<>();
        java.util.Map<String, String> shortcutLabels = new java.util.HashMap<>();
        for (String[] sc : V8.SHORTCUTS) shortcutLabels.put(sc[0], sc[1]);
        java.util.Set<String> hiddenShortcuts = V8.dashboardHidden(this);
        for (String id : V8.dashboardOrder(this)) {
            if (hiddenShortcuts.contains(id)) continue;
            final String actionId = id.equals("note") ? "notes" : id;
            pinnedList.add(new Object[]{V8Ui.iconFor(id),
                shortcutLabels.getOrDefault(id, id),
                (Runnable) () -> V8Ui.runAction(this, actionId)});
            if (pinnedList.size() >= 4) break;
        }
        Object[][] pinned = pinnedList.toArray(new Object[0][]);
        for (int i = 0; i < pinned.length; i++) {
            final Runnable act = (Runnable) pinned[i][2];
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setBackground(glass(Shadcn.RADIUS_LG));
            tile.setMinimumHeight(dp(82));
            // v5.3: internal horizontal padding so labels never clip
            // at the tile edge (screenshot 2026-12-22).
            tile.setPadding(dp(8), dp(14), dp(8), dp(12));
            LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            if (i > 0) tLp.leftMargin = dp(10);
            tile.setLayoutParams(tLp);
            Icons tileIcon = new Icons(this, (String) pinned[i][0], LABEL, 22);
            LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(
                dp(22), dp(22));
            iconLp.gravity = Gravity.CENTER_HORIZONTAL;
            tileIcon.setLayoutParams(iconLp);
            tile.addView(tileIcon);
            TextView tl = tv((String) pinned[i][1], 12, LABEL, "sans-serif-medium");
            // Vertical LinearLayout gives children MATCH_PARENT width by
            // default, which left-aligned the label flush to the edge.
            // Wrap + centre the text itself.
            tl.setGravity(Gravity.CENTER);
            tl.setSingleLine(true);
            tl.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
            tl.setPadding(dp(2), dp(9), dp(2), 0); tile.addView(tl);
            tile.setOnClickListener(v -> { try { act.run(); } catch (Exception e) { toast(e.getMessage()); } });
            addPressAnimation(tile);
            pins.addView(tile);
        }
        root.addView(pins);

        // Today summary.
        root.addView(sectionRow("Today", "View all", () -> showTab(2)));
        LinearLayout today = group(root);
        LinearLayout prayerRow = row(today, "", EMERALD, "Next prayer", null, false);
        TextView prayerVal = tv("", 14, LABEL2, "sans-serif");
        prayerRow.addView(prayerVal);
        Runnable prayerRefresh = () -> {
            try {
                JSONObject cd = V7.salahCountdown(this);
                long mins = cd.optLong("inMinutes");
                prayerVal.setText(cd.optString("next") + " · " + cd.optString("at")
                    + " · in " + (mins >= 60 ? (mins / 60) + "h " + (mins % 60) + "m" : mins + "m"));
            } catch (Exception ignored) {}
        };
        liveRefreshers.add(prayerRefresh); prayerRefresh.run();
        prayerRow.setOnClickListener(v -> showSalahDetail());
        int openTasks = 0;
        try {
            org.json.JSONArray ta = Autonomy.loadTasks(this);
            for (int i = 0; i < ta.length(); i++)
                if (!ta.getJSONObject(i).optBoolean("done")) openTasks++;
        } catch (Exception ignored) {}
        actionRow(today, "", VIOLET, "Tasks",
            openTasks == 0 ? "Nothing open" : openTasks + " open", null,
            () -> showTab(2), false);
        actionRow(today, "", ORANGE, "Weather", null, null,
            this::showWeatherDetail, true);

        // Recent activity.
        root.addView(sectionRow("Recent activity", "View all", () -> showTab(3)));
        LinearLayout recent = group(root);
        List<String> lines = readAudit();
        int shown = 0;
        for (int i = lines.size() - 1; i >= 0 && shown < 5; i--) {
            String line = lines.get(i);
            String rest = line.length() > 25 ? line.substring(25).trim() : line;
            String ts = line.length() > 25 ? line.substring(11, 19) : "";
            LinearLayout r = row(recent, "", BLUE,
                rest.length() > 52 ? rest.substring(0, 52) : rest,
                ts, shown == 4 || i == 0);
            r.setOnClickListener(v -> showTab(3));
            shown++;
        }
        if (shown == 0) {
            TextView empty = tv("No activity yet.", 14, LABEL2, "sans-serif");
            empty.setPadding(dp(16), dp(14), dp(16), dp(14));
            recent.addView(empty);
        }
        root.addView(footerNote("Tailscale requests are accepted; "
            + "on-device apps need the local token. "
            + "Every command is written to the audit log."));
        return p;
    }
    View homeDot;
    TextView heroButton(String text, boolean primary, Runnable action) {
        TextView b = tv(text, 14, primary ? Shadcn.PRIMARY_FOREGROUND : LABEL,
            "sans-serif-medium");
        b.setGravity(Gravity.CENTER);
        b.setBackground(primary
            ? Shadcn.surface(this, Shadcn.PRIMARY, Shadcn.RADIUS_MD, Color.TRANSPARENT)
            : Shadcn.surface(this, Shadcn.SECONDARY, Shadcn.RADIUS_MD, BORDER));
        b.setOnClickListener(v -> { try { action.run(); } catch (Exception e) { toast(e.getMessage()); } });
        addPressAnimation(b);
        return b;
    }
    LinearLayout sectionRow(String title, String actionLabel, Runnable action) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(20), dp(22), dp(20), dp(10));
        TextView t = tv(title, 17, LABEL, "sans-serif-medium");
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        h.addView(t);
        TextView a = tv(actionLabel, 13, LABEL2, "sans-serif-medium");
        a.setPadding(dp(8), dp(6), 0, dp(6));
        a.setOnClickListener(v -> action.run());
        h.addView(a);
        return h;
    }
    void showAllShortcutsSheet() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        Object[][] tiles = {
            {"Notes", (Runnable) this::showNotesSync},
            {"Expense", (Runnable) this::showExpenseQuick},
            {"Salah", (Runnable) this::showSalahDetail},
            {"Weather", (Runnable) this::showWeatherDetail},
            {"Usage", (Runnable) this::showUsageChart},
            {"Habits", (Runnable) this::showHabitStreaks},
            {"Clipboard", (Runnable) this::showClipboardHistory},
            {"Files", (Runnable) () -> showFileBrowser(null)},
            {"Battery", (Runnable) this::showBatteryHistory},
            {"Speak, Catherine", (Runnable) () -> bg(() -> DynamicVoice.request(this, "speak_request"))},
            {"Torch", (Runnable) () -> bg(() -> Controls.flashlight(this, new JSONObject()))},
            {"PC controls", (Runnable) () -> { deviceSegment = 1; showTab(1); }},
            {"Ring phone", (Runnable) () -> bg(() -> V3.ring(this, new JSONObject().put("seconds", 10)))},
            {"Autonomy and routines", (Runnable) this::showAutonomy},
            {"Morning briefing", (Runnable) () -> V8Ui.showBriefing(this)},
            {"Catherine Outbox", (Runnable) () -> V8Ui.showOutbox(this)},
            {"Focus session", (Runnable) () -> V8Ui.showFocus(this)},
            {"Vault", (Runnable) () -> V8Ui.showVault(this)},
            {"System search", (Runnable) this::showSearchSheet},
            {"Personal timeline", (Runnable) () -> V8Ui.showTimeline(this)},
            {"Monthly insights", (Runnable) () -> V8Ui.showInsights(this)},
            {"Notification digest", (Runnable) () -> V8Ui.showDigest(this)},
            {"Share clipboard to PC", (Runnable) () -> V8Ui.showClipShare(this)},
            {"Customise dashboard", (Runnable) () -> V8Ui.showDashboard(this)},
            {"Widget settings", (Runnable) () -> V8Ui.showWidgetConfig(this)},
            {"Proactive check-ins", (Runnable) () -> V9Ui.showCheckins(this)},
            {"Follow-ups", (Runnable) () -> V9Ui.showFollowups(this)},
            {"Voice notes", (Runnable) () -> V9Ui.showVoiceNotes(this)},
            {"Universal clipboard", (Runnable) () -> V9Ui.showUniversalClipboard(this)},
            {"File shelf", (Runnable) () -> V9Ui.showShelf(this)},
            {"PC screen thumbnail", (Runnable) () -> V9Ui.showPcThumb(this)},
            {"Handoff note to PC", (Runnable) () -> V9Ui.showHandoff(this)},
            {"Medicine adherence", (Runnable) () -> V9Ui.showMedicine(this)},
            {"Expense auto-capture", (Runnable) () -> V9Ui.showExpenseCapture(this)},
        };
        for (Object[] t : tiles) {
            LinearLayout r = row(body, "", VIOLET, (String) t[0], null, false);
            Runnable act = (Runnable) t[1];
            r.setOnClickListener(v -> { if (dlg[0] != null) dlg[0].dismiss(); act.run(); });
        }
        dlg[0] = bottomSheet("Shortcuts", body);
    }
    // Connection details sheet: service, Tailscale, privacy, URL.
    void showConnectionSheet() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        toggleRow(body, "", GREEN, "Bridge service",
            "Tailscale only · port " + BridgeService.PORT,
            () -> BridgeService.running,
            on -> { if (on) startBridgeWithTailscale(); else stopBridgeWithTailscale(); },
            false);
        toggleRow(body, "", EMERALD, "Auto-start with Tailscale",
            "Starts when Tailscale connects",
            () -> AutoStart.isEnabled(this),
            on -> { AutoStart.setEnabled(this, on);
                    toast(on ? "Auto-start on" : "Auto-start off"); },
            false);
        LinearLayout tsRow = row(body, "", BLUE, "Tailscale",
            "Tap to open the Tailscale app", false);
        TextView tsPill = tv("", 13, LABEL, "sans-serif-medium");
        String tip = TailscaleHelper.tailscaleIp(this);
        applyBadge(tsPill, tip != null ? "On · " + tip
            : TailscaleHelper.isInstalled(this) ? "Off" : "Not installed",
            tip != null ? Shadcn.Variant.SUCCESS : Shadcn.Variant.WARNING);
        tsRow.addView(tsPill);
        tsRow.setOnClickListener(v -> {
            if (!TailscaleHelper.launch(this)) toast("Tailscale app isn't installed");
        });
        actionRow(body, "", BLUE, "Copy bridge URL", null, null, () -> {
            String ip = TailscaleHelper.tailscaleIp(this);
            if (ip == null) { toast("No Tailscale address yet — turn Tailscale on first"); return; }
            String url = "http://" + ip + ":" + BridgeService.PORT;
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("katbridge", url));
            toast("Copied " + url);
        }, false);
        actionRow(body, "", VIOLET, "Privacy Pause", PrivacyPause.label(this), null,
            this::showPrivacySheet, false);
        actionRow(body, "", VIOLET, "Autonomy and routines",
            "Level: " + Autonomy.level(this), null, this::showAutonomy, true);
        bottomSheet("Connection", body);
    }

    // ---------- Controls ----------
    ScrollView controlsPage() {
        ScrollView p = page();
        LinearLayout root = pageRoot(p);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(20), 0, dp(20), 0);
        head.addView(largeTitle("Phone"));
        head.addView(subtitle("Live device switches"));
        root.addView(head);

        root.addView(sectionHeader("Focus & light"));
        LinearLayout g1 = group(root);
        toggleRow(g1, "", PURPLE, "Do Not Disturb", null,
            () -> V3.dndGet(this).optBoolean("dndOn"),
            on -> bg(() -> V3.dndSet(this, new JSONObject().put("on", on))), false);
        toggleRow(g1, "", Color.parseColor("#FFD60A"), "Flashlight", null,
            () -> Controls.torchOn,
            on -> bg(() -> Controls.flashlight(this,
                new JSONObject().put("on", on))), true);

        root.addView(sectionHeader("Connectivity"));
        LinearLayout g2 = group(root);
        toggleRow(g2, "≋", BLUE, "Wi-Fi", "Android may open the system panel",
            () -> {
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                    getApplicationContext().getSystemService(WIFI_SERVICE);
                return wm.isWifiEnabled();
            },
            on -> bg(() -> Controls.wifi(this, new JSONObject().put("on", on))), false);
        toggleRow(g2, "ᛒ", BLUE, "Bluetooth", null,
            () -> {
                android.bluetooth.BluetoothAdapter bt =
                    android.bluetooth.BluetoothAdapter.getDefaultAdapter();
                return bt != null && bt.isEnabled();
            },
            on -> bg(() -> Controls.bluetooth(this,
                new JSONObject().put("on", on))), true);

        root.addView(sectionHeader("Sound & screen"));
        LinearLayout g3 = group(root);
        actionRow(g3, "", GREEN, "Speak, Catherine", "Fresh line in her real voice", null,
            () -> bg(() -> DynamicVoice.request(this, "speak_request")), false);
        actionRow(g3, "◔", RED, "Ring phone", "10 seconds, full volume", null,
            () -> bg(() -> V3.ring(this, new JSONObject().put("seconds", 10))), false);
        actionRow(g3, "", ORANGE, "Wake screen", null, null,
            () -> bg(() -> Controls.wake(this)), false);
        actionRow(g3, "", LABEL2, "Lock screen", "Needs accessibility", null,
            () -> {
                if (KatAccessibilityService.instance != null)
                    bg(() -> KatAccessibilityService.instance.key("lock"));
                else toast("Enable Accessibility control in Settings");
            }, true);

        root.addView(sectionHeader("Torch patterns"));
        LinearLayout g4 = group(root);
        actionRow(g4, "···", Color.parseColor("#FFD60A"), "SOS flash", null, null,
            () -> bg(() -> V4.torchPattern(this,
                new JSONObject().put("pattern", "sos"))), false);
        actionRow(g4, "", Color.parseColor("#FFD60A"), "Strobe ×10", null, null,
            () -> bg(() -> V4.torchPattern(this,
                new JSONObject().put("pattern", "strobe").put("count", 10))), true);
        // ---- v4.11 feature pack ----
        root.addView(sectionHeader("Focus & alerts"));
        LinearLayout g5 = group(root);
        toggleRow(g5, "", PURPLE, "Focus mode",
            "Phone DND + PC toast; PC apps stay open",
            () -> getSharedPreferences("kat_v5", MODE_PRIVATE)
                .getBoolean("focus", false),
            on -> bg(() -> V5.focusMode(this, new JSONObject().put("on", on))), false);
        toggleRow(g5, "", GREEN, "Battery alerts",
            "Toast + Catherine + PC at 20% and 100%",
            () -> getSharedPreferences("kat_v5", MODE_PRIVATE)
                .getBoolean("battery_alerts", false),
            on -> bg(() -> V5.batteryAlerts(this, new JSONObject().put("on", on))), false);
        toggleRow(g5, "", BLUE, "Mirror notifications to PC",
            "Windows toast on PC · needs Notification access",
            () -> getSharedPreferences("kat_v5", MODE_PRIVATE)
                .getBoolean("mirror_notifications", false),
            on -> bg(() -> V5.mirrorSettings(this,
                new JSONObject().put("notifications", on))), false);
        toggleRow(g5, "", GREEN, "Call alert on PC",
            "PC toast when the phone rings · needs Phone permission",
            () -> getSharedPreferences("kat_v5", MODE_PRIVATE)
                .getBoolean("mirror_calls", false),
            on -> {
                if (on && !granted(Manifest.permission.READ_PHONE_STATE))
                    requestPermissions(new String[]{
                        Manifest.permission.READ_PHONE_STATE}, 11);
                bg(() -> V5.mirrorSettings(this,
                    new JSONObject().put("calls", on)));
            }, true);

        root.addView(sectionHeader("Phone media & volume"));
        LinearLayout g6 = group(root);
        actionRow(g6, "⏯", PURPLE, "Play / pause", null, null,
            () -> bg(() -> V5.mediaKey(this,
                new JSONObject().put("action", "playpause"))), false);
        actionRow(g6, "⏭", PURPLE, "Next track", null, null,
            () -> bg(() -> V5.mediaKey(this,
                new JSONObject().put("action", "next"))), false);
        actionRow(g6, "⏮", PURPLE, "Previous track", null, null,
            () -> bg(() -> V5.mediaKey(this,
                new JSONObject().put("action", "prev"))), false);
        actionRow(g6, "", BLUE, "Volume up", null, null,
            () -> bg(() -> Controls.volumeSet(this,
                new JSONObject().put("action", "up"))), false);
        actionRow(g6, "", BLUE, "Volume down", null, null,
            () -> bg(() -> Controls.volumeSet(this,
                new JSONObject().put("action", "down"))), true);

        root.addView(sectionHeader("Info"));
        LinearLayout g7 = group(root);
        infoRow(g7, "≋", BLUE, "Wi-Fi info", () -> {
            JSONObject w = V5.wifiInfo(this);
            String ssid = w.optString("ssid", "");
            if (ssid.isEmpty() || ssid.contains("unknown ssid"))
                ssid = w.optBoolean("wifiEnabled")
                    ? "Wi-Fi connected" : "Wi-Fi off";
            ssid = ssid.replace("\"", "");
            return ssid + " · " + w.optInt("rssiDbm")
                + " dBm · " + w.optInt("linkSpeedMbps") + " Mbps";
        }, false);
        infoRow(g7, "", GREEN, "Steps today", () -> {
            JSONObject st = V5.stepsToday(this);
            return st.optBoolean("ok")
                ? st.optLong("stepsToday") + " steps"
                : st.optString("error");
        }, false);
        infoRow(g7, "", BLUE, "Location", () -> {
            JSONObject l = Controls.location(this);
            return l.optBoolean("ok")
                ? String.format("%.5f, %.5f", l.optDouble("lat"), l.optDouble("lng"))
                : l.optString("error");
        }, false);
        infoRow(g7, "◔", TEAL, "Screen time (24h)", () -> {
            JSONObject u = V5.screenTime(this);
            if (!u.optBoolean("ok")) return u.optString("error");
            org.json.JSONArray apps = u.optJSONArray("apps");
            if (apps == null || apps.length() == 0) return "No data";
            int max = 1;
            for (int i = 0; i < Math.min(5, apps.length()); i++) {
                JSONObject a = apps.optJSONObject(i);
                if (a != null) max = Math.max(max,
                    a.optInt("foregroundMinutes"));
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < Math.min(5, apps.length()); i++) {
                JSONObject a = apps.optJSONObject(i);
                if (a == null) continue;
                int mins = a.optInt("foregroundMinutes");
                int bars = Math.max(1, Math.round(10f * mins / max));
                if (sb.length() > 0) sb.append("\n");
                sb.append(a.optString("name", a.optString("package")))
                    .append(" — ").append(mins).append("m  ");
                for (int b = 0; b < bars; b++) sb.append("\u2588");
            }
            return sb.toString().trim();
        }, false);
        toggleRow(g7, "⌖", ORANGE, "Location history log",
            "Opt-in · on-phone only · never shared",
            () -> getSharedPreferences("kat_v5", MODE_PRIVATE)
                .getBoolean("location_log", false),
            on -> bg(() -> V5.locationHistory(this,
                new JSONObject().put("on", on))), true);

        root.addView(sectionHeader("Storage & screenshot"));
        LinearLayout g8 = group(root);
        actionRow(g8, "", ORANGE, "Storage cleaner scan",
            "Big files, APKs, duplicate photos — delete only on your tap", null,
            this::showCleaner, false);
        actionRow(g8, "", EMERALD, "Screenshot → Catherine",
            BridgeService.hasProjection()
                ? "Consent granted — tap to send"
                : "Asks consent at use; stays off otherwise", null,
            () -> {
                if (BridgeService.hasProjection()) {
                    bg(() -> {
                        // Screenshot capture lives in the service; go
                        // through its HTTP endpoint on loopback.
                        java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                            new java.net.URL("http://127.0.0.1:"
                                + BridgeService.PORT + "/screenshot/to-chat")
                                .openConnection();
                        conn.setRequestMethod("POST");
                        conn.setRequestProperty("X-Kat-Token",
                            BridgeToken.getOrCreate(this));
                        conn.setDoOutput(true);
                        conn.getOutputStream().write("{}".getBytes("UTF-8"));
                        int code = conn.getResponseCode();
                        ui.post(() -> toast(code < 400
                            ? "Screenshot Sent to Catherine "
                            : "Screenshot failed (" + code + ")"));
                        return null;
                    });
                } else {
                    toast("Give consent first — then tap again");
                    requestProjection();
                }
            }, true);
        root.addView(footerNote(
            "Screenshot consent is asked at use and never kept on silently. "
            + "Storage cleaner only lists — nothing is deleted until you tap."));
        return p;
    }

    // ---------- PC (v4.11) ----------
    static final int REQ_FILE_DROP = 51;
    static final int REQ_VOICE = 52;
    TextView pcStatusText;
    ScrollView pcPage() {
        ScrollView p = page();
        LinearLayout root = pageRoot(p);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(20), 0, dp(20), 0);
        head.addView(largeTitle("PC"));
        head.addView(subtitle("Your Windows PC, from your phone"));
        root.addView(head);

        root.addView(sectionHeader("PC status"));
        LinearLayout g0 = group(root);
        LinearLayout st = row(g0, "▣", EMERALD, "PC bridge",
            "Tap to check — also learns the PC MAC for Wake-on-LAN", false);
        pcStatusText = tv("Check", 15, LABEL2, "sans-serif");
        st.addView(pcStatusText);
        st.setOnClickListener(v -> bg(() -> {
            JSONObject r = V5.pcStatus(this);
            ui.post(() -> {
                if (r.optBoolean("ok")) {
                    JSONObject pc = r.optJSONObject("pc");
                    pcStatusText.setText(pc != null
                        ? pc.optString("host", "PC") + " · "
                            + pc.optDouble("freeGB") + " GB free"
                            + (pc.has("battery") && !pc.isNull("battery")
                                ? " · " + pc.optInt("battery") + "%" : "")
                        : "Online");
                    pcStatusText.setTextColor(GREEN);
                } else {
                    pcStatusText.setText("Offline");
                    pcStatusText.setTextColor(ORANGE);
                    toast(r.optString("error"));
                }
            });
            return r;
        }));
        addPressAnimation(st);
        actionRow(g0, "⏻", GREEN, "Wake PC", "Wake-on-LAN magic packet — same Wi-Fi as PC", null,
            () -> bg(() -> V5.wakeOnLan(this, new JSONObject())), false);
        actionRow(g0, "", LABEL2, "Lock PC", "Unlock still needs your Windows sign-in", null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "lock"))), false);
        actionRow(g0, "", ORANGE, "Wake PC display", null, null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "wake_display"))), false);
        actionRow(g0, "◔", RED, "Find my PC", "PC beeps 6 times", null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "find_pc"))), true);

        root.addView(sectionHeader("Power"));
        LinearLayout g1 = group(root);
        actionRow(g1, "⏻", RED, "Shut down PC", "Asks first — 1 minute warning on PC", null,
            () -> confirmPc("Shut down the PC?", "shutdown", 1), false);
        actionRow(g1, "↻", ORANGE, "Restart PC", "Asks first — 1 minute warning on PC", null,
            () -> confirmPc("Restart the PC?", "restart", 1), false);
        actionRow(g1, "", LABEL2, "Cancel shutdown / restart", null, null,
            () -> bg(() -> V5.pcAction(this,
                new JSONObject().put("action", "shutdown_cancel"))), true);

        root.addView(sectionHeader("PC volume & media"));
        LinearLayout g2 = group(root);
        actionRow(g2, "", BLUE, "PC volume up", null, null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "volume_up"))), false);
        actionRow(g2, "", BLUE, "PC volume down", null, null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "volume_down"))), false);
        actionRow(g2, "", LABEL2, "PC mute", null, null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "mute"))), false);
        actionRow(g2, "⏯", PURPLE, "PC play / pause", null, null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "media_playpause"))), false);
        actionRow(g2, "⏭", PURPLE, "PC next track", null, null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "media_next"))), false);
        actionRow(g2, "⏮", PURPLE, "PC previous track", null, null,
            () -> bg(() -> V5.pcAction(this, new JSONObject().put("action", "media_prev"))), true);

        root.addView(sectionHeader("Launch on PC"));
        LinearLayout g3 = group(root);
        String[][] apps = {{"Zed", "zed"}, {"Browser", "browser"},
            {"Explorer", "explorer"}, {"Terminal", "terminal"},
            {"VS Code", "vscode"}, {"Notepad", "notepad"}};
        for (int i = 0; i < apps.length; i++) {
            final String app = apps[i][1];
            actionRow(g3, "▸", TEAL, apps[i][0], null, null,
                () -> bg(() -> V5.pcAction(this,
                    new JSONObject().put("action", "launch").put("app", app))),
                i == apps.length - 1);
        }

        root.addView(sectionHeader("Clipboard & files"));
        LinearLayout g4 = group(root);
        actionRow(g4, "⧉", BLUE, "Phone clipboard → PC",
            "Copy something, open KatBridge, then tap", null,
            () -> bg(() -> V5.clipboardToPc(this)), false);
        actionRow(g4, "⧉", BLUE, "PC clipboard → phone", null, null,
            () -> bg(() -> V5.clipboardFromPc(this)), false);
        actionRow(g4, "⬆", GREEN, "Send file to PC",
            "Lands in Desktop\\KatBridgeDrop · up to 8MB", null,
            this::pickFileForPc, false);
        actionRow(g4, "▣", EMERALD, "PC screenshot → phone",
            "Saved to Pictures/KatBridge", null,
            () -> bg(() -> V5.pcScreenshot(this)), true);

        root.addView(sectionHeader("Voice command"));
        LinearLayout g5 = group(root);
        actionRow(g5, "", PURPLE, "Give a voice command",
            "\"shut down PC\" · \"lock PC\" · \"volume up\" · \"focus mode\"", null,
            this::startVoiceCommand, true);

        root.addView(sectionHeader("PC connection"));
        LinearLayout g6 = group(root);
        actionRow(g6, "≋", BLUE, "PC bridge URL",
            V5.pcBase(this), null, () -> editSetting("PC bridge URL",
                "pc_url", V5.pcBase(this)), false);
        actionRow(g6, "⌖", ORANGE, "PC MAC address (Wake-on-LAN)",
            getSharedPreferences("kat_v5", MODE_PRIVATE)
                .getString("pc_mac", "not learned yet — tap PC status"), null,
            () -> editSetting("PC MAC address", "pc_mac",
                getSharedPreferences("kat_v5", MODE_PRIVATE)
                    .getString("pc_mac", "")), true);
        root.addView(footerNote(
            "PC controls go over Tailscale to kat-bridge.js on the PC. "
            + "Windows cannot be unlocked remotely — lock and wake-display "
            + "only. Wake-on-LAN needs the phone on the same Wi-Fi as the PC "
            + "and WoL enabled in the PC BIOS/adapter settings."));
        return p;
    }
    void confirmPc(String title, String action, int minutes) {
        showDialog(new android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("The PC will " + action + " in " + minutes
                + " minute. You can cancel from here.")
            .setPositiveButton("Yes, " + action, (d, w) -> bg(() ->
                V5.pcAction(this, new JSONObject().put("action", action)
                    .put("minutes", minutes))))
            .setNegativeButton("Cancel", null)
            );
    }
    void editSetting(String title, String key, String current) {
        android.widget.EditText input = dialogInput(current, null);
        showDialog(new android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input)
            .setPositiveButton("Save", (d, w) -> {
                try {
                    V5.settings(this, new JSONObject()
                        .put(key, input.getText().toString().trim()));
                    toast("Saved");
                    deviceSegment = 1; showTab(1);
                } catch (Exception e) { toast(e.getMessage()); }
            })
            .setNegativeButton("Cancel", null)
            );
    }
    void pickFileForPc() {
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_FILE_DROP);
        } catch (Exception e) { toast(e.getMessage()); }
    }
    void startVoiceCommand() {
        try {
            Intent i = new Intent(android.speech.RecognizerIntent
                .ACTION_RECOGNIZE_SPEECH);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,
                "Say — shut down PC, lock PC, volume up…");
            startActivityForResult(i, REQ_VOICE);
        } catch (Exception e) {
            toast("Voice recognition not available on this phone");
        }
    }
    void handleFileDrop(Uri uri) {
        bg(() -> {
            String name = "file-" + System.currentTimeMillis();
            try (android.database.Cursor cur = getContentResolver().query(
                    uri, null, null, null, null)) {
                if (cur != null && cur.moveToFirst()) {
                    int idx = cur.getColumnIndex(
                        android.provider.OpenableColumns.DISPLAY_NAME);
                    if (idx >= 0) name = cur.getString(idx);
                }
            } catch (Exception ignored) {}
            File tmp = new File(getCacheDir(),
                name.replaceAll("[^A-Za-z0-9._\\- ]", "_"));
            try (java.io.InputStream in = getContentResolver().openInputStream(uri);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
                byte[] buf = new byte[65536]; int n;
                while (in != null && (n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            JSONObject r = V5.fileToPc(this, tmp);
            ui.post(() -> toast(r.optBoolean("ok")
                ? "Sent to PC: " + r.optString("pcPath")
                : r.optString("error")));
            return r;
        });
    }

    // ---------- Activity ----------
    String activityFilter = "all";
    ScrollView activityPage() {
        ScrollView p = page();
        LinearLayout root = pageRoot(p);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        root.addView(appHeader("Activity"));
        head.setPadding(dp(20), 0, dp(20), 0);
        head.addView(subtitle("Every command, newest first"));
        root.addView(head);
        int sel = activityFilter.equals("commands") ? 1
                : activityFilter.equals("rejected") ? 2 : 0;
        root.addView(segmented(new String[]{"All", "Commands", "Rejected"}, sel, idx -> {
            activityFilter = idx == 1 ? "commands" : idx == 2 ? "rejected" : "all";
            showTab(3);
        }));
        LinearLayout g = group(root);
        List<String> lines = readAudit();
        int shown = 0;
        for (int i = lines.size() - 1; i >= 0 && shown < 60; i--) {
            String line = lines.get(i);
            if (activityFilter.equals("rejected") && !line.contains("REJECTED")) continue;
            if (activityFilter.equals("commands")
                    && !(line.contains(" GET ") || line.contains(" POST "))) continue;
            boolean last = shown == 59 || i == 0;
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.VERTICAL);
            r.setPadding(dp(16), dp(10), dp(16), dp(10));
            // Split timestamp from the rest for iOS-like hierarchy.
            String ts = line.length() > 25 ? line.substring(0, 25) : "";
            String rest = line.length() > 25 ? line.substring(25).trim() : line;
            TextView main = tv(rest, 14, LABEL, "sans-serif");
            main.setLineSpacing(dp(2), 1f);
            r.addView(main);
            TextView sub = tv(ts, 12, LABEL3, "monospace");
            sub.setPadding(0, dp(3), 0, 0);
            r.addView(sub);
            g.addView(r);
            if (!last) {
                LinearLayout wrap = new LinearLayout(this);
                View spacer = new View(this);
                spacer.setLayoutParams(new LinearLayout.LayoutParams(dp(16), 1));
                wrap.addView(spacer);
                View sep = new View(this);
                sep.setBackgroundColor(SEPARATOR);
                sep.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
                wrap.addView(sep);
                g.addView(wrap);
            }
            shown++;
        }
        if (shown == 0) {
            TextView empty = tv("No activity yet.", 15, LABEL2, "sans-serif");
            empty.setPadding(dp(16), dp(14), dp(16), dp(14));
            g.addView(empty);
        }
        iosButton(root, "Clear audit log", CARD, LABEL2, () -> {
            try {
                new FileWriter(new File(getFilesDir(), "audit.log"), false).close();
                toast("Audit log cleared");
                showTab(3);
            } catch (Exception e) { toast(e.getMessage()); }
        });
        return p;
    }
    List<String> readAudit() {
        List<String> lines = new ArrayList<>();
        try {
            File f = new File(getFilesDir(), "audit.log");
            if (f.exists()) {
                try (BufferedReader br = new BufferedReader(new FileReader(f))) {
                    String l; while ((l = br.readLine()) != null) lines.add(l);
                }
            }
        } catch (Exception ignored) {}
        return lines;
    }


    LinearLayout overlayHeader(String title, Runnable back) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(9), dp(10), dp(9), dp(4));
        h.addView(headerIcon("back", back));
        TextView t = tv(title, 25, LABEL, "sans-serif-medium");
        t.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        h.addView(t);
        h.addView(headerIcon("search", this::showSearchSheet));
        h.addView(headerIcon("settings", this::showSettings));
        return h;
    }
    // v5.0 tasks in Today (persistent, on phone).
    void addTasksSection(LinearLayout root) {
        root.addView(sectionRow("Tasks", "Add", this::showAddTaskSheet));
        LinearLayout g = group(root);
        try {
            org.json.JSONArray tasks = Autonomy.loadTasks(this);
            if (tasks.length() == 0) {
                TextView empty = tv("No tasks yet. Tap Add.", 14, LABEL2, "sans-serif");
                empty.setPadding(dp(16), dp(14), dp(16), dp(14));
                g.addView(empty);
            }
            for (int i = 0; i < tasks.length(); i++) {
                org.json.JSONObject t = tasks.getJSONObject(i);
                boolean done = t.optBoolean("done");
                String sub = (t.optString("priority", "normal"))
                    + (t.optLong("dueMs") > 0 ? " · due " + new java.text.SimpleDateFormat(
                        "d MMM, h:mm a", java.util.Locale.US)
                        .format(new java.util.Date(t.optLong("dueMs"))) : "")
                    + (t.optString("note").isEmpty() ? "" : " · " + t.optString("note"));
                LinearLayout r = row(g, "", done ? GREEN : VIOLET,
                    (done ? "Done · " : "") + t.optString("title"), sub,
                    i == tasks.length() - 1);
                String id = t.optString("id");
                r.setOnClickListener(v -> showTaskSheet(id, t.optString("title"), done));
                addPressAnimation(r);
            }
        } catch (Exception e) {
            g.addView(footerNote("Tasks unavailable: " + e.getMessage()));
        }
    }
    void showAddTaskSheet() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        android.widget.EditText title = dialogInput(null, "Task title");
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) title.getLayoutParams();
        lp.leftMargin = 0; lp.rightMargin = 0; body.addView(title);
        android.widget.EditText note = dialogInput(null, "Note (optional)");
        LinearLayout.LayoutParams lp2 = (LinearLayout.LayoutParams) note.getLayoutParams();
        lp2.leftMargin = 0; lp2.rightMargin = 0; body.addView(note);
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        iosButton(body, "Add task", GREEN, Color.WHITE, () -> {
            try {
                JSONObject r = Autonomy.addTask(this, new JSONObject()
                    .put("title", title.getText().toString())
                    .put("note", note.getText().toString()));
                if (!r.optBoolean("ok")) { toast(r.optString("error")); return; }
                if (dlg[0] != null) dlg[0].dismiss();
                toast("Task added"); showTab(2);
            } catch (Exception e) { toast(e.getMessage()); }
        });
        dlg[0] = bottomSheet("Add task", body);
    }
    void showTaskSheet(String id, String title, boolean done) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        final android.app.Dialog[] dlg = new android.app.Dialog[1];
        iosButton(body, done ? "Reopen task" : "Mark done", GREEN, Color.WHITE, () -> {
            try { Autonomy.updateTask(this, new JSONObject()
                    .put("id", id).put("done", !done)); } catch (Exception ignored) {}
            if (dlg[0] != null) dlg[0].dismiss(); showTab(2);
        });
        iosButton(body, "Delete task", CARD, RED, () -> {
            // Sensitive/destructive: always confirm.
            showDialog(new android.app.AlertDialog.Builder(this)
                .setTitle("Delete task?")
                .setMessage(title)
                .setPositiveButton("Delete", (d, w) -> {
                    try { Autonomy.deleteTask(this,
                        new JSONObject().put("id", id)); } catch (Exception ignored) {}
                    if (dlg[0] != null) dlg[0].dismiss(); showTab(2);
                })
                .setNegativeButton("Cancel", null));
        });
        dlg[0] = bottomSheet(title, body);
    }
    // v5.0 Autonomy settings + routines + history.
    ScrollView autonomyPage() {
        ScrollView p = page(); LinearLayout root = pageRoot(p);
        root.addView(overlayHeader("Autonomy", this::showSettings));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        head.setPadding(dp(20), 0, dp(20), 0);
        head.addView(subtitle("How much Catherine may do on her own. "
            + "Everyday actions run freely at Proactive. Only destructive or external actions (deletes, uninstall, PC shutdown, messages to others) ask first."));
        root.addView(head);
        String[] levelNames = {"Observer", "Assistant", "Proactive", "Autonomous", "Custom"};
        String[] levelDesc = {
            "Records only. Never interrupts.",
            "Suggests. You decide.",
            "Acts on low-risk items, then tells you.",
            "Acts within enabled capabilities.",
            "Per-capability toggles below decide."};
        root.addView(sectionHeader("Level"));
        LinearLayout lg = group(root);
        String cur = Autonomy.level(this);
        for (int i = 0; i < Autonomy.LEVELS.length; i++) {
            final String lv = Autonomy.LEVELS[i];
            LinearLayout r = row(lg, "", VIOLET, levelNames[i], levelDesc[i],
                i == Autonomy.LEVELS.length - 1);
            if (lv.equals(cur)) {
                TextView b = tv("Active", 13, LABEL, "sans-serif-medium");
                applyBadge(b, "Active", Shadcn.Variant.DEFAULT); r.addView(b);
            }
            r.setOnClickListener(v -> {
                try { Autonomy.set(this, new JSONObject().put("level", lv)); }
                catch (Exception ignored) {}
                toast("Autonomy: " + lv); showAutonomy();
            });
            addPressAnimation(r);
        }
        root.addView(sectionHeader("Quiet hours and limits"));
        LinearLayout qg = group(root);
        android.content.SharedPreferences ap =
            getSharedPreferences("kat_autonomy", MODE_PRIVATE);
        toggleRow(qg, "", VIOLET, "Quiet hours",
            fmtMin(ap.getInt("quiet_start_min", 1380)) + " to "
                + fmtMin(ap.getInt("quiet_end_min", 420)),
            () -> ap.getBoolean("quiet_on", true),
            on -> { try { Autonomy.set(this,
                new JSONObject().put("quietOn", on)); } catch (Exception ignored) {} },
            false);
        actionRow(qg, "", VIOLET, "Quiet start", null,
            fmtMin(ap.getInt("quiet_start_min", 1380)),
            () -> editMinutes("Quiet start (HH:mm)", "quietStartMin",
                ap.getInt("quiet_start_min", 1380)), false);
        actionRow(qg, "", VIOLET, "Quiet end", null,
            fmtMin(ap.getInt("quiet_end_min", 420)),
            () -> editMinutes("Quiet end (HH:mm)", "quietEndMin",
                ap.getInt("quiet_end_min", 420)), false);
        actionRow(qg, "", VIOLET, "Max interruptions per day",
            Autonomy.interruptionsToday(this) + " used today",
            String.valueOf(ap.getInt("max_daily", 8)),
            () -> editNumber("Max interruptions per day", "maxDailyInterruptions",
                ap.getInt("max_daily", 8)), true);
        root.addView(sectionHeader("Capabilities"));
        LinearLayout cg = group(root);
        String[][] caps = {
            {"reminders", "Reminders"}, {"salah_alerts", "Salah alerts"},
            {"usage_nudges", "Usage nudges"}, {"battery_alerts", "Battery alerts"},
            {"focus_sessions", "Focus sessions"}, {"dnd_control", "Do Not Disturb control"},
            {"pc_actions", "PC actions"}, {"messages", "Messages"},
            {"notes_expenses", "Notes and expenses"}, {"screen_context", "Screen context"}};
        for (int i = 0; i < caps.length; i++) {
            final String cap = caps[i][0];
            toggleRow(cg, "", VIOLET, caps[i][1],
                (cap.equals("pc_actions") || cap.equals("screen_context")
                    || cap.equals("dnd_control"))
                    ? "Sensitive. Always confirms first." : null,
                () -> Autonomy.capEnabled(this, cap),
                on -> { try { Autonomy.set(this, new JSONObject()
                    .put("capabilities", new JSONObject().put(cap, on))); }
                    catch (Exception ignored) {} },
                i == caps.length - 1);
        }
        root.addView(sectionHeader("Routines"));
        LinearLayout rg = group(root);
        String[][] routines = {
            {"morning", "Morning", "Charging or wake. Briefing ready."},
            {"coding", "Coding", "Usage limit. Focus suggestion."},
            {"prayer", "Prayer", "Salah approaching. Gentle alert."},
            {"sleep", "Sleep", "Late night. Wind-down nudge."}};
        for (int i = 0; i < routines.length; i++) {
            final String rid = routines[i][0];
            toggleRow(rg, "", VIOLET, routines[i][1], routines[i][2],
                () -> Autonomy.routineEnabled(this, rid),
                on -> { try { Autonomy.setRoutine(this, new JSONObject()
                    .put("id", rid).put("enabled", on)); } catch (Exception ignored) {} },
                i == routines.length - 1);
        }
        root.addView(sectionHeader("Emergency pause"));
        LinearLayout eg = group(root);
        toggleRow(eg, "", RED, "Emergency pause",
            "Stops all autonomous actions immediately",
            () -> Autonomy.emergencyPaused(this),
            on -> { try { Autonomy.set(this,
                new JSONObject().put("emergencyPause", on)); } catch (Exception ignored) {}
                toast(on ? "Emergency pause on" : "Emergency pause off"); },
            true);
        root.addView(sectionHeader("Action history"));
        LinearLayout hg = group(root);
        try {
            org.json.JSONArray h = Autonomy.history(this);
            if (h.length() == 0) {
                TextView empty = tv("No autonomous actions yet.", 14, LABEL2, "sans-serif");
                empty.setPadding(dp(16), dp(14), dp(16), dp(14)); hg.addView(empty);
            }
            for (int i = 0; i < Math.min(20, h.length()); i++) {
                org.json.JSONObject e = h.getJSONObject(i);
                row(hg, "", BLUE, e.optString("action"),
                    e.optString("outcome") + " · " + new java.text.SimpleDateFormat(
                        "d MMM, h:mm a", java.util.Locale.US)
                        .format(new java.util.Date(e.optLong("at"))),
                    i == Math.min(20, h.length()) - 1);
            }
        } catch (Exception ignored) {}
        return p;
    }
    String fmtMin(int m) {
        return String.format(java.util.Locale.US, "%d:%02d %s",
            ((m / 60) % 12 == 0 ? 12 : (m / 60) % 12), m % 60, m < 720 ? "AM" : "PM");
    }
    void editMinutes(String title, String key, int cur) {
        android.widget.EditText input = dialogInput(
            String.format(java.util.Locale.US, "%02d:%02d", cur / 60, cur % 60), "HH:mm");
        showDialog(new android.app.AlertDialog.Builder(this)
            .setTitle(title).setView(input)
            .setPositiveButton("Save", (d, w) -> {
                try {
                    String[] parts = input.getText().toString().trim().split(":");
                    int mins = Integer.parseInt(parts[0]) * 60 + Integer.parseInt(parts[1]);
                    Autonomy.set(this, new JSONObject().put(key, mins));
                    showAutonomy();
                } catch (Exception e) { toast("Use HH:mm, for example 23:00"); }
            })
            .setNegativeButton("Cancel", null));
    }
    void editNumber(String title, String key, int cur) {
        android.widget.EditText input = dialogInput(String.valueOf(cur), "Number");
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        showDialog(new android.app.AlertDialog.Builder(this)
            .setTitle(title).setView(input)
            .setPositiveButton("Save", (d, w) -> {
                try {
                    Autonomy.set(this, new JSONObject().put(key,
                        Integer.parseInt(input.getText().toString().trim())));
                    showAutonomy();
                } catch (Exception e) { toast(e.getMessage()); }
            })
            .setNegativeButton("Cancel", null));
    }

    // ---------- Settings / Permissions ----------
    ScrollView settingsPage() {
        ScrollView p = page();
        LinearLayout root = pageRoot(p);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        root.addView(overlayHeader("Settings", () -> showTab(currentTab)));
        head.setPadding(dp(20), 0, dp(20), 0);
        head.addView(subtitle("Permissions, autonomy and about"));
        root.addView(head);
        root.addView(sectionHeader("Catherine"));
        LinearLayout catG = group(root);
        actionRow(catG, "lock", VIOLET, "Vault",
            "Private encrypted photos, videos and files",
            null, () -> V8Ui.showVault(this), false);
        actionRow(catG, "search", VIOLET, "System search",
            "Apps, files, notes, tasks and actions",
            null, this::showSearchSheet, false);
        actionRow(catG, "sliders", VIOLET, "Customise dashboard",
            "Pin, reorder and hide Home shortcuts",
            null, () -> V8Ui.showDashboard(this), false);
        actionRow(catG, "layers", VIOLET, "Widget settings",
            "What the status widget shows",
            null, () -> V8Ui.showWidgetConfig(this), false);
        actionRow(catG, "", VIOLET, "Autonomy and routines",
            "Level: " + Autonomy.level(this)
                + (Autonomy.emergencyPaused(this) ? " · emergency paused" : ""),
            null, this::showAutonomy, false);
        actionRow(catG, "", VIOLET, "Privacy Pause", PrivacyPause.label(this),
            null, this::showPrivacySheet, false);
        toggleRow(catG, "sound", EMERALD, "Clipboard read aloud",
            "Copy a message in Muse, then tap Read aloud. "
                + "Ishita (Sarvam) speaks the exact copied text by default.",
            () -> ClipboardReadAloud.isEnabled(this),
            on -> {
                ClipboardReadAloud.setEnabled(this, on);
                if (on && !KatToast.overlayGranted(this)) {
                    toast("Grant Display over other apps for the floating Read aloud offer");
                    try { startActivity(new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))); }
                    catch (Exception e) { toast(e.getMessage()); }
                } else {
                    toast(on ? "Clipboard read aloud on"
                        : "Clipboard read aloud off");
                }
            }, true);
        toggleRow(catG, "sound", EMERALD, "Ishita voice (Sarvam, default)",
            "On: read aloud uses Sarvam Ishita, natural online "
                + "Hinglish. Off: Catherine's fresh voice instead.",
            () -> ClipboardReadAloud.VOICE_ISHITA.equals(
                ClipboardReadAloud.voiceMode(this)),
            on -> {
                ClipboardReadAloud.setVoiceMode(this, on
                    ? ClipboardReadAloud.VOICE_ISHITA
                    : ClipboardReadAloud.VOICE_CATHERINE);
                toast(on ? "Ishita voice (default)"
                    : "Catherine's fresh voice");
            }, true);
        toggleRow(catG, "sound", EMERALD, "Instant voice (Hindi)",
            "On: read aloud speaks instantly on-device with Piper "
                + "Priyamvada Hindi (offline, reads Hinglish). "
                + "Off: back to Ishita (Sarvam, default).",
            () -> ClipboardReadAloud.VOICE_INSTANT.equals(
                ClipboardReadAloud.voiceMode(this)),
            on -> {
                ClipboardReadAloud.setVoiceMode(this, on
                    ? ClipboardReadAloud.VOICE_INSTANT
                    : ClipboardReadAloud.VOICE_ISHITA);
                toast(on ? "Instant voice on (Hindi)"
                    : "Ishita voice (default)");
            }, true);

        // v5.1 local-access token: loopback callers must present it.
        root.addView(sectionHeader("Local access token"));
        LinearLayout tokG = group(root);
        actionRow(tokG, "", ORANGE, "Token " + BridgeToken.masked(this),
            "On-device apps and web pages need this token to reach "
                + "the bridge. Tap to copy it for Catherine's setup.",
            null, () -> {
                ClipboardManager cm = (ClipboardManager)
                    getSystemService(CLIPBOARD_SERVICE);
                cm.setPrimaryClip(ClipData.newPlainText("katbridge-token",
                    BridgeToken.getOrCreate(this)));
                toast("Token copied — paste it into Catherine's setup");
            }, false);
        actionRow(tokG, "", RED, "Rotate token",
            "Old token stops working immediately",
            null, () -> {
                BridgeToken.rotate(this);
                toast("New token generated — copy it again for setup");
                showSettings();
            }, true);
        root.addView(footerNote(
            "Tailscale devices do not need the token; your tailnet is "
            + "the trust boundary there. The token is never served by "
            + "any endpoint — copy it from here only."));
        String unverified = TailscaleHelper.unverifiedVpnIp(this);
        if (unverified != null) {
            root.addView(sectionHeader("Unverified VPN address"));
            LinearLayout uvG = group(root);
            actionRow(uvG, "", ORANGE,
                "Trust " + unverified + " as Tailscale",
                "This VPN address is not verified as Tailscale, so the "
                    + "bridge is not listening on it. Tap only if "
                    + "Tailscale is the VPN currently connected.",
                null, () -> {
                    String trusted = TailscaleHelper.trustCurrentAddress(this);
                    toast(trusted != null
                        ? "Trusted " + trusted + " — bridge will bind to it"
                        : "No VPN address to trust");
                    showSettings();
                }, true);
        }

        root.addView(sectionHeader("Permissions"));
        LinearLayout perms = group(root);
        permRow(perms, "", RED, "Notifications", "Service notification",
            () -> Build.VERSION.SDK_INT < 33
                || granted(Manifest.permission.POST_NOTIFICATIONS),
            () -> { if (Build.VERSION.SDK_INT >= 33)
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1); },
            false);
        permRow(perms, "", GREEN, "Battery exemption", "Stop Vivo killing the service",
            () -> ((PowerManager) getSystemService(POWER_SERVICE))
                .isIgnoringBatteryOptimizations(getPackageName()),
            () -> {
                try { startActivity(new Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { toast(e.getMessage()); }
            }, false);
        permRow(perms, "", BLUE, "All-files access", "Files and music",
            () -> Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager(),
            () -> {
                try { startActivity(new Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) {
                    try { startActivity(new Intent(
                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                    catch (Exception e2) { toast(e2.getMessage()); }
                }
            }, false);
        permRow(perms, "", BLUE, "Accessibility control", "Tap, swipe, text, screen",
            () -> KatAccessibilityService.instance != null,
            () -> {
                try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
                catch (Exception e) { toast(e.getMessage()); }
                toast("Turn on KatBridge control in the list");
            }, false);
        permRow(perms, "", GREEN, "Notification access", "Read + reply to notifications",
            () -> KatNotificationListener.instance != null,
            () -> {
                try { startActivity(new Intent(
                    "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")); }
                catch (Exception e) { toast(e.getMessage()); }
            }, false);
        permRow(perms, "", GREEN, "SMS", "Read and send messages",
            () -> granted(Manifest.permission.READ_SMS) && granted(Manifest.permission.SEND_SMS),
            () -> requestPermissions(new String[]{
                Manifest.permission.READ_SMS, Manifest.permission.SEND_SMS}, 2), false);
        permRow(perms, "", Color.parseColor("#8E8E93"), "Contacts", "Contacts list",
            () -> granted(Manifest.permission.READ_CONTACTS),
            () -> requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 3), false);
        permRow(perms, "", GREEN, "Call log + call", "History and placing calls",
            () -> granted(Manifest.permission.READ_CALL_LOG)
                && granted(Manifest.permission.CALL_PHONE),
            () -> requestPermissions(new String[]{
                Manifest.permission.READ_CALL_LOG, Manifest.permission.CALL_PHONE}, 4), false);
        permRow(perms, "", BLUE, "Location", "Where the phone is",
            () -> granted(Manifest.permission.ACCESS_FINE_LOCATION),
            () -> requestPermissions(new String[]{
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, 5), false);
        permRow(perms, "ᛒ", BLUE, "Bluetooth", "Bluetooth on/off",
            () -> Build.VERSION.SDK_INT < 31 || granted(Manifest.permission.BLUETOOTH_CONNECT),
            () -> { if (Build.VERSION.SDK_INT >= 31)
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, 6); },
            false);
        permRow(perms, "", ORANGE, "Write settings", "Brightness control",
            () -> Settings.System.canWrite(this),
            () -> {
                try { startActivity(new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { toast(e.getMessage()); }
            }, false);
        permRow(perms, "", Color.parseColor("#8E8E93"), "Camera",
            "Remote photo on explicit request only",
            () -> granted(Manifest.permission.CAMERA),
            () -> requestPermissions(new String[]{Manifest.permission.CAMERA}, 7), false);
        permRow(perms, "", PURPLE, "Do Not Disturb access", "DND on/off control",
            () -> ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                .isNotificationPolicyAccessGranted(),
            () -> {
                try { startActivity(new Intent(
                    Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)); }
                catch (Exception e) { toast(e.getMessage()); }
            }, false);
        permRow(perms, "◔", TEAL, "Usage access", "App screen-time stats",
            () -> V3.usageAccessGranted(this),
            () -> {
                try { startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)); }
                catch (Exception e) { toast(e.getMessage()); }
                toast("Allow KatBridge in the usage access list");
            }, false);
        permRow(perms, "⏰", ORANGE, "Exact alarms", "Precise alarm firing",
            () -> Build.VERSION.SDK_INT < 31
                || ((android.app.AlarmManager) getSystemService(ALARM_SERVICE))
                    .canScheduleExactAlarms(),
            () -> {
                if (Build.VERSION.SDK_INT >= 31) {
                    try { startActivity(new Intent(
                        Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                        Uri.parse("package:" + getPackageName()))); }
                    catch (Exception e) { toast(e.getMessage()); }
                }
            }, false);
        permRow(perms, "⌖", BLUE, "Background location", "Geofence — Allow all the time",
            () -> Build.VERSION.SDK_INT < 29
                || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION),
            () -> {
                if (Build.VERSION.SDK_INT >= 29)
                    requestPermissions(new String[]{
                        Manifest.permission.ACCESS_BACKGROUND_LOCATION}, 8);
            }, false);
        // v4 new permissions
        permRow(perms, "", RED, "Calendar", "Upcoming events for Catherine",
            () -> granted(Manifest.permission.READ_CALENDAR),
            () -> requestPermissions(new String[]{Manifest.permission.READ_CALENDAR}, 9),
            false);
        permRow(perms, "", GREEN, "Physical activity", "Step counter",
            () -> Build.VERSION.SDK_INT < 29
                || granted(Manifest.permission.ACTIVITY_RECOGNITION),
            () -> { if (Build.VERSION.SDK_INT >= 29)
                requestPermissions(new String[]{Manifest.permission.ACTIVITY_RECOGNITION}, 10); },
            false);
        permRow(perms, "", EMERALD, "Display over other apps",
            "Floating Catherine avatar + premium banner",
            () -> KatToast.overlayGranted(this),
            () -> {
                try { startActivity(new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { toast(e.getMessage()); }
            }, false);
        permRow(perms, "⬇", EMERALD, "Install unknown apps",
            "OTA updates Catherine pushes — your tap still installs",
            () -> UpdateManager.canInstall(this),
            () -> {
                try { startActivity(new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName()))); }
                catch (Exception e) { toast(e.getMessage()); }
            }, false);
        permRow(perms, "▣", Color.parseColor("#8E8E93"), "Screenshot permission",
            "Off by your choice — tap only if you want it",
            () -> BridgeService.hasProjection(),
            this::requestProjection, false);
        permRow(perms, "↻", ORANGE, "Autostart (Vivo)", "Start on boot — allow in iManager",
            () -> false, this::openAutostart, true);

        // v4.2: Catherine's animated avatar on the home screen.
        root.addView(sectionHeader("Catherine on home screen"));
        LinearLayout av = group(root);
        toggleRow(av, "", EMERALD, "Floating Catherine",
            "Animated avatar over your home screen — drag her anywhere, "
                + "tap to hear her voice, long-press for menu",
            () -> FloatingAvatar.isEnabled(this) && FloatingAvatar.isShowing(),
            on -> {
                if (on && !FloatingAvatar.overlayGranted(this)) {
                    toast("Grant Display over other apps first, then switch her on");
                    try { startActivity(new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()))); }
                    catch (Exception e) { toast(e.getMessage()); }
                    return;
                }
                bg(() -> on ? FloatingAvatar.show(this)
                            : FloatingAvatar.hide(this));
            }, true);
        root.addView(footerNote(
            "She floats above other apps like in the Muse app. "
            + "Double-tap her to open KatBridge; she snaps to the edge "
            + "and remembers where you left her."));

        // v4.3: OTA self-update. Catherine pushes the APK over the
        // bridge; Android still requires his tap in the installer.
        root.addView(sectionHeader("Software update"));
        LinearLayout upd = group(root);
        boolean updPending = UpdateManager.hasPending(this);
        LinearLayout cur = row(upd, "K", EMERALD, "KatBridge",
            updPending
                ? "v" + UpdateManager.pendingVersionName(this)
                    + " ready — tap Install below"
                : "Up to date — Catherine pushes updates over Tailscale",
            !updPending);
        addChevron(cur, "v" + UpdateManager.currentVersionName(this));
        if (updPending) {
            actionRow(upd, "⬇", GREEN,
                "Install v" + UpdateManager.pendingVersionName(this),
                "Opens the Android installer — your tap there finishes it",
                null,
                () -> bg(() -> UpdateManager.install(this)), true);
        }
        root.addView(footerNote(
            "Updates arrive from Catherine over your Tailscale network. "
            + "Android never installs silently: you tap Install here, "
            + "then confirm in the system installer. The update file "
            + "is deleted automatically once the new version runs."));

        root.addView(sectionHeader("About"));
        LinearLayout about = group(root);
        String ver = "5.7.0";
        try { ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception ignored) {}
        LinearLayout vr = row(about, "K", EMERALD, "KatBridge", null, false);
        addChevron(vr, "v" + ver);
        String ip = TailscaleHelper.tailscaleIp(this);
        LinearLayout ir = row(about, "≋", BLUE, "Tailscale IP", null, true);
        addChevron(ir, ip != null ? ip : "—");
        root.addView(footerNote(
            "KatBridge runs only for Catherine, over your Tailscale network. "
            + "Screenshot stays off unless you grant it above."));
        return p;
    }
    void permRow(LinearLayout parent, String glyph, int color, String name,
                 String desc, Check check, Runnable action, boolean last) {
        LinearLayout r = row(parent, glyph, color, name, desc, last);
        TextView pill = tv("", 13, LABEL, "sans-serif-medium");
        pill.setPadding(dp(10), dp(4), dp(10), dp(4));
        r.addView(pill);
        Runnable update = () -> {
            boolean ok = false;
            try { ok = check.get(); } catch (Exception ignored) {}
            if (ok) {
                applyBadge(pill, "Granted", Shadcn.Variant.SUCCESS);
            } else {
                applyBadge(pill, "Pending", Shadcn.Variant.WARNING);
            }
        };
        liveRefreshers.add(update);
        update.run();
        r.setOnClickListener(v -> {
            try { action.run(); } catch (Exception e) { toast(e.getMessage()); }
        });
        addPressAnimation(r);
    }


    interface InfoTask { String run() throws Exception; }
    void infoRow(LinearLayout parent, String glyph, int color, String title,
                 InfoTask task, boolean last) {
        // Value renders as the wrapped subtitle under the title.
        // (The old side-column value squeezed the title column and
        // created a huge empty gap with truncated single-line text.)
        LinearLayout r = row(parent, glyph, color, title, "Tap to load", last);
        LinearLayout texts = (LinearLayout) r.getChildAt(1);
        TextView sub = (TextView) texts.getChildAt(1);
        sub.setLineSpacing(dp(2), 1f);
        r.setOnClickListener(v -> {
            sub.setText("Loading\u2026");
            bg(() -> {
                String text;
                try { text = task.run(); }
                catch (Exception e) { text = String.valueOf(e.getMessage()); }
                final String t = text;
                ui.post(() -> sub.setText(t));
                return null;
            });
        });
        addPressAnimation(r);
    }
    void showCleaner() {
        toast("Scanning storage…");
        bg(() -> {
            JSONObject scan = V5.cleanerScan(this);
            ui.post(() -> {
                try {
                    LinearLayout list = new LinearLayout(this);
                    list.setOrientation(LinearLayout.VERTICAL);
                    list.setPadding(dp(20), dp(10), dp(20), dp(10));
                    ScrollView sv = new ScrollView(this);
                    sv.addView(list);
                    addCleanerSection(list, "Old APKs — tap to delete",
                        scan.optJSONArray("apkFiles"));
                    addCleanerSection(list, "Big files in Download — tap to delete",
                        scan.optJSONArray("bigFiles"));
                    org.json.JSONArray dups = scan.optJSONArray("duplicateGroups");
                    TextView dh = tv("Duplicate photo groups: "
                        + (dups == null ? 0 : dups.length()) + " · wasted "
                        + (scan.optLong("duplicateWastedBytes") / 1048576)
                        + " MB (review in gallery before deleting)",
                        14, LABEL2, "sans-serif");
                    dh.setPadding(0, dp(14), 0, 0);
                    list.addView(dh);
                    showDialog(new android.app.AlertDialog.Builder(this)
                        .setTitle("Storage cleaner — "
                            + (scan.optLong("freeBytes") / 1000000000L) + " GB free")
                        .setView(sv)
                        .setPositiveButton("Done", null)
                        );
                } catch (Exception e) { toast(e.getMessage()); }
            });
            return scan;
        });
    }
    void addCleanerSection(LinearLayout list, String title,
                           org.json.JSONArray files) {
        TextView h = tv(title, 15, LABEL, "sans-serif-medium");
        h.setPadding(0, dp(14), 0, dp(6));
        list.addView(h);
        if (files == null || files.length() == 0) {
            list.addView(tv("None found", 14, LABEL2, "sans-serif"));
            return;
        }
        for (int i = 0; i < files.length(); i++) {
            JSONObject f = files.optJSONObject(i);
            if (f == null) continue;
            final String path = f.optString("path");
            TextView item = tv(" " + f.optString("name") + " · "
                + (f.optLong("size") / 1048576) + " MB", 14, LABEL, "sans-serif");
            item.setPadding(0, dp(8), 0, dp(8));
            item.setOnClickListener(v -> showDialog(new android.app.AlertDialog.Builder(this)
                .setTitle("Delete this file?")
                .setMessage(path)
                .setPositiveButton("Delete", (d, w) -> bg(() -> {
                    JSONObject r = V5.cleanerDelete(this, new JSONObject()
                        .put("paths", new org.json.JSONArray().put(path)));
                    ui.post(() -> {
                        item.setText("Deleted  " + f.optString("name"));
                        item.setTextColor(LABEL2);
                        toast("Freed " + (r.optLong("freedBytes") / 1048576) + " MB");
                    });
                    return r;
                }))
                .setNegativeButton("Keep", null)
                ));
            list.addView(item);
        }
    }
    // ---------- Life (v4.12) ----------
    android.content.SharedPreferences lifePrefs() {
        return getSharedPreferences("kat_v6", MODE_PRIVATE);
    }
    void lifeSet(JSONObject j) { bg(() -> V6.settings(this, j)); }
    JSONObject j1(String k, Object v) {
        try { return new JSONObject().put(k, v); }
        catch (Exception e) { return new JSONObject(); }
    }
    void editLife(String title, String current, String hint,
                  java.util.function.Consumer<String> save) {
        android.widget.EditText input = dialogInput(current, hint);
        showDialog(new android.app.AlertDialog.Builder(this)
            .setTitle(title).setView(input)
            .setPositiveButton("Save", (d, w) -> {
                try { save.accept(input.getText().toString().trim()); }
                catch (Exception e) { toast(e.getMessage()); }
                ui.postDelayed(this::showSettings, 400);
            })
            .setNegativeButton("Cancel", null));
    }
    ScrollView lifePage() {
        ScrollView p = page();
        LinearLayout root = pageRoot(p);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.VERTICAL);
        root.addView(appHeader("Today"));
        head.setPadding(dp(20), 0, dp(20), 0);
        head.addView(subtitle(new java.text.SimpleDateFormat("EEE, d MMM",
            java.util.Locale.US).format(new java.util.Date()) + " · Nanded"));
        root.addView(head);
        addTodaySummary(root);
        addTasksSection(root);
        android.content.SharedPreferences lp = lifePrefs();

        root.addView(sectionHeader("Nanded weather"));
        LinearLayout gw = group(root);
        infoRow(gw, "", ORANGE, "Today's weather", () -> {
            JSONObject w = V6.weather(this, false);
            return Math.round(w.optDouble("tempC")) + "°C · "
                + w.optString("condition") + " · max "
                + Math.round(w.optDouble("maxC")) + "° / min "
                + Math.round(w.optDouble("minC")) + "° · rain "
                + w.optInt("rainChancePct") + "%";
        }, true);

        LinearLayout gw2 = group(root);
        actionRow(gw2, "", ORANGE, "Weather details",
            "Temperature, feels-like, humidity, wind, rain chance", null,
            this::showWeatherDetail, true);

        root.addView(sectionHeader("Salah · Nanded"));
        LinearLayout gs = group(root);
        JSONObject salah = V6.salahTimes(this, new java.util.Date());
        actionRow(gs, "", EMERALD, "Today's prayer times",
            "Fajr " + salah.optString("fajr") + " · Dhuhr "
            + salah.optString("dhuhr") + " · Asr " + salah.optString("asr")
            + " · Maghrib " + salah.optString("maghrib") + " · Isha "
            + salah.optString("isha"), null,
            () -> toast(salah.optString("method")), false);
        LinearLayout cdRow = row(gs, "⏳", EMERALD, "Next prayer", "Live countdown", false);
        TextView cdVal = tv("", 14, GREEN, "sans-serif-medium");
        cdRow.addView(cdVal);
        Runnable cdRefresh = () -> {
            try {
                JSONObject cd = V7.salahCountdown(this);
                long mins = cd.optLong("inMinutes");
                cdVal.setText(cd.optString("next") + " · " + cd.optString("at")
                    + " (" + (mins >= 60 ? (mins / 60) + "h " + (mins % 60) + "m" : mins + "m") + ")");
            } catch (Exception ignored) {}
        };
        liveRefreshers.add(cdRefresh); cdRefresh.run();
        cdRow.setOnClickListener(v -> showSalahDetail());
        addPressAnimation(cdRow);
        toggleRow(gs, "", GREEN, "Salah reminder",
            "Notification + a toast from Catherine at every prayer time",
            () -> lp.getBoolean("salah_on", false),
            on -> lifeSet(j1("salah_on", on)), false);
        toggleRow(gs, "◐", TEAL, "Asr · Hanafi",
            "Off = Shafi Asr time",
            () -> lp.getBoolean("salah_asr_hanafi", true),
            on -> lifeSet(j1("salah_asr_hanafi", on)), true);
        root.addView(footerNote("Times are calculated (Fajr/Isha 18°) — "
            + "they may differ from the mosque timetable by a few minutes."));

        root.addView(sectionHeader("Reminders"));
        LinearLayout gr = group(root);
        toggleRow(gr, "", BLUE, "Water reminder",
            "Every " + lp.getFloat("water_hours", 2f) + " hours · quiet at night",
            () -> lp.getBoolean("water_on", false),
            on -> lifeSet(j1("water_on", on)), false);
        actionRow(gr, "⏱", BLUE, "Water interval (hours)", null,
            String.valueOf(lp.getFloat("water_hours", 2f)),
            () -> editLife("Water interval — hours",
                String.valueOf(lp.getFloat("water_hours", 2f)), "2",
                v -> lifeSet(j1("water_hours",
                    Double.parseDouble(v)))), false);
        toggleRow(gr, "", RED, "Medicine reminder",
            lp.getString("med_label", "Father's medicine") + " · "
            + lp.getString("med_times", "08:00,14:00,21:00"),
            () -> lp.getBoolean("med_on", false),
            on -> lifeSet(j1("med_on", on)), false);
        actionRow(gr, "", RED, "Medicine times (HH:mm, comma)", null, null,
            () -> editLife("Medicine times",
                lp.getString("med_times", "08:00,14:00,21:00"),
                "08:00,14:00,21:00",
                v -> lifeSet(j1("med_times", v))), false);
        actionRow(gr, "", RED, "Medicine name", null, null,
            () -> editLife("Medicine name",
                lp.getString("med_label", "Father's medicine"), "Father's medicine",
                v -> lifeSet(j1("med_label", v))), true);

        root.addView(sectionHeader("App usage limits"));
        LinearLayout gu = group(root);
        toggleRow(gu, "⏰", ORANGE, "Usage limit alerts",
            "Toast + notification + a note to Catherine when a limit is crossed"
            + " · Usage access needed (Settings)",
            () -> lp.getBoolean("usage_limits_on", false),
            on -> lifeSet(j1("usage_limits_on", on)), false);
        actionRow(gu, "◎", PURPLE, "Instagram limit (minutes/day)", null, null,
            () -> editLife("Instagram limit — minutes",
                String.valueOf(limitOf("com.instagram.android", 60)), "60",
                v -> setLimit("com.instagram.android", Integer.parseInt(v))), false);
        actionRow(gu, "▶", RED, "YouTube limit (minutes/day)", null, null,
            () -> editLife("YouTube limit — minutes",
                String.valueOf(limitOf("com.google.android.youtube", 120)), "120",
                v -> setLimit("com.google.android.youtube", Integer.parseInt(v))), false);
        infoRow(gu, "◔", TEAL, "Today's usage (limited apps)", () -> {
            JSONObject r = V6.checkUsageLimits(this);
            if (!r.optBoolean("usageAccess")) return "Usage access is off";
            StringBuilder sb = new StringBuilder();
            org.json.JSONArray apps = r.optJSONArray("apps");
            for (int i = 0; apps != null && i < apps.length(); i++) {
                JSONObject a = apps.optJSONObject(i);
                if (a != null) sb.append(a.optString("name")).append(" ")
                    .append(a.optInt("usedMinutesToday")).append("/")
                    .append(a.optInt("limitMinutes")).append("m  ");
            }
            return sb.toString().trim();
        }, true);

        LinearLayout gu2 = group(root);
        actionRow(gu2, "▦", TEAL, "App usage chart",
            "Today's most-used apps, as a bar chart", null,
            this::showUsageChart, true);

        root.addView(sectionHeader("Quick notes"));
        LinearLayout gn = group(root);
        actionRow(gn, "", EMERALD, "Write a note",
            "Saved on the phone + sent to Catherine in chat", null,
            () -> editLife("Quick note", "", "Whatever you want to remember…",
                v -> bg(() -> {
                    JSONObject r = V6.addNote(this, v);
                    ui.post(() -> toast(r.optBoolean("ok")
                        ? "Note saved " : r.optString("error")));
                    return r;
                })), false);
        actionRow(gn, "", PURPLE, "Voice note", null, null, () -> {
            try {
                Intent i = new Intent(android.speech.RecognizerIntent
                    .ACTION_RECOGNIZE_SPEECH);
                i.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                i.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,
                    "Speak your note…");
                startActivityForResult(i, 53);
            } catch (Exception e) {
                toast("Voice recognition not available on this phone");
            }
        }, false);
        actionRow(gn, "≡", BLUE, "All notes", null, null,
            this::showNotes, false);
        actionRow(gn, "⇅", EMERALD, "Notes sync view",
            "Phone notes + notes sent to Catherine, in one place", null,
            this::showNotesSync, true);

        root.addView(sectionHeader("Expenses"));
        LinearLayout ge = group(root);
        actionRow(ge, "₹", GREEN, "Add an expense",
            "Amount + note; the monthly total builds itself", null,
            this::addExpenseDialog, false);
        infoRow(ge, "▦", TEAL, "This month's expenses", () -> {
            JSONObject m = V6.monthSummary(this);
            return "₹" + Math.round(m.optDouble("monthTotal"))
                + " · today ₹" + Math.round(m.optDouble("todayTotal"))
                + " · " + m.optInt("monthCount") + " entries";
        }, false);
        actionRow(ge, "", ORANGE, "Quick expense",
            "₹20 tea · ₹50 food · ₹100 petrol — one tap", null,
            this::showExpenseQuick, false);
        actionRow(ge, "≡", BLUE, "Recent expenses", "Tap to delete", null,
            this::showExpenses, true);

        root.addView(sectionHeader("Habits · today's check-in"));
        LinearLayout gh = group(root);
        String[][] habits = {{"gym", "", "Gym"}, {"namaz", "", "Prayer"},
            {"sleep", "", "Sleep (on time)"}};
        for (int i = 0; i < habits.length; i++) {
            final String h = habits[i][0];
            toggleRow(gh, habits[i][1], EMERALD, habits[i][2],
                habitSubtitle(h),
                () -> habitDone(h),
                on -> bg(() -> V6.tickHabit(this, h, on)),
                i == habits.length - 1);
        }

        LinearLayout gh2 = group(root);
        actionRow(gh2, "", ORANGE, "Habit streaks",
            "Gym · Prayer · Sleep — streaks and total days", null,
            this::showHabitStreaks, true);

        root.addView(sectionHeader("Phone tools"));
        LinearLayout gt = group(root);
        actionRow(gt, "⧉", BLUE, "Clipboard history",
            "Copied items — tap to copy again", null,
            this::showClipboardHistory, false);
        actionRow(gt, "", ORANGE, "File browser",
            "Browse phone files — Download, Pictures, everything", null,
            () -> showFileBrowser(null), false);
        actionRow(gt, "", GREEN, "Battery history",
            "Last 24 hours graph", null,
            this::showBatteryHistory, true);

        root.addView(sectionHeader("Night DND schedule"));
        LinearLayout gd = group(root);
        toggleRow(gd, "", PURPLE, "Auto DND (night)",
            lp.getString("dnd_on_time", "23:00") + " on · "
            + lp.getString("dnd_off_time", "07:00") + " off"
            + " · DND access needed (Settings)",
            () -> lp.getBoolean("dnd_sched_on", false),
            on -> lifeSet(j1("dnd_sched_on", on)), false);
        actionRow(gd, "", PURPLE, "DND on time (HH:mm)", null,
            lp.getString("dnd_on_time", "23:00"),
            () -> editLife("DND on — HH:mm",
                lp.getString("dnd_on_time", "23:00"), "23:00",
                v -> lifeSet(j1("dnd_on_time", v))), false);
        actionRow(gd, "", ORANGE, "DND off time (HH:mm)", null,
            lp.getString("dnd_off_time", "07:00"),
            () -> editLife("DND off — HH:mm",
                lp.getString("dnd_off_time", "07:00"), "07:00",
                v -> lifeSet(j1("dnd_off_time", v))), true);

        root.addView(sectionHeader("Catherine"));
        LinearLayout gc = group(root);
        toggleRow(gc, "", Color.parseColor("#FFD60A"), "Charging animation",
            "Catherine waves happily when the charger is plugged in",
            () -> lp.getBoolean("charging_anim", true),
            on -> lifeSet(j1("charging_anim", on)), true);
        root.addView(footerNote(
            "All data stays on the phone. Notes go to Catherine in chat; "
            + "expenses and habits stay only here."));
        return p;
    }
    // v5.2 Today summary: Salah ring, habit rings, expense bars (₹).
    void addTodaySummary(LinearLayout root) {
        // Salah ring + big countdown.
        LinearLayout salahCard = group(root);
        LinearLayout salahRow = new LinearLayout(this);
        salahRow.setOrientation(LinearLayout.HORIZONTAL);
        salahRow.setGravity(Gravity.CENTER_VERTICAL);
        salahRow.setPadding(dp(16), dp(16), dp(16), dp(16));
        float salahFrac = 0f; String nextName = "—", nextAt = "", inText = "";
        try {
            JSONObject cd = V7.salahCountdown(this);
            nextName = cd.optString("next"); nextAt = cd.optString("at");
            long mins = cd.optLong("inMinutes");
            inText = "in " + (mins >= 60 ? (mins / 60) + "h " + (mins % 60) + "m"
                : mins + "m");
            JSONObject times = cd.optJSONObject("times");
            String key = nextName.toLowerCase().replace(" (tomorrow)", "");
            long nextMs = times != null ? times.optLong(key + "Ms", 0) : 0;
            if (nextName.contains("tomorrow")) nextMs += 24 * 3600000L;
            String[] keys = {"fajr", "dhuhr", "asr", "maghrib", "isha"};
            long prevMs = 0;
            if (times != null) for (String k : keys) {
                long ms = times.optLong(k + "Ms", 0);
                if (ms > 0 && ms < System.currentTimeMillis() && ms > prevMs)
                    prevMs = ms;
            }
            if (nextMs > prevMs && prevMs > 0)
                salahFrac = (float) (System.currentTimeMillis() - prevMs)
                    / (float) (nextMs - prevMs);
        } catch (Exception ignored) {}
        salahRow.addView(new RingView(this, 72, salahFrac));
        LinearLayout salahTexts = new LinearLayout(this);
        salahTexts.setOrientation(LinearLayout.VERTICAL);
        salahTexts.setPadding(dp(16), 0, 0, 0);
        salahTexts.addView(tv("NEXT PRAYER", 11, LABEL3, "sans-serif-medium"));
        TextView big = tv(nextName + "  " + nextAt, 28, LABEL,
            "sans-serif-medium");
        big.setPadding(0, dp(4), 0, dp(2));
        salahTexts.addView(big);
        salahTexts.addView(tv(inText + " · Nanded", 13, LABEL2, "sans-serif"));
        salahRow.addView(salahTexts);
        salahRow.setOnClickListener(v -> showSalahDetail());
        addPressAnimation(salahRow);
        salahCard.addView(salahRow);

        // Habit rings.
        LinearLayout habitCard = group(root);
        LinearLayout habitRow = new LinearLayout(this);
        habitRow.setOrientation(LinearLayout.HORIZONTAL);
        habitRow.setPadding(dp(16), dp(14), dp(16), dp(14));
        String[][] habitDefs = {{"gym", "Gym"}, {"namaz", "Prayer"},
            {"sleep", "Sleep"}};
        java.util.Map<String, JSONObject> habitMap = new java.util.HashMap<>();
        try {
            org.json.JSONArray arr = V6.habits(this).optJSONArray("habits");
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject h = arr.optJSONObject(i);
                if (h != null) habitMap.put(h.optString("habit"), h);
            }
        } catch (Exception ignored) {}
        for (String[] def : habitDefs) {
            JSONObject h = habitMap.get(def[0]);
            boolean done = h != null && h.optBoolean("doneToday");
            int streak = h != null ? h.optInt("streak") : 0;
            float frac = done ? 1f : Math.min(1f, streak / 7f);
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            cell.addView(new RingView(this, 56, frac));
            TextView name = tv(def[1], 13, LABEL, "sans-serif-medium");
            name.setGravity(Gravity.CENTER);
            name.setPadding(dp(4), dp(8), dp(4), 0); cell.addView(name);
            TextView sub = tv(done ? "Done today" : streak + " day streak",
                12, LABEL2, "sans-serif");
            sub.setGravity(Gravity.CENTER);
            sub.setPadding(dp(4), 0, dp(4), 0);
            cell.addView(sub);
            habitRow.addView(cell);
        }
        habitCard.addView(habitRow);

        // Expenses: big ₹ month total + last-7-days bars.
        LinearLayout expCard = group(root);
        LinearLayout expBody = new LinearLayout(this);
        expBody.setOrientation(LinearLayout.VERTICAL);
        expBody.setPadding(dp(16), dp(14), dp(16), dp(14));
        double monthTotal = 0, todayTotal = 0;
        double[] last7 = new double[7];
        try {
            JSONObject m = V6.monthSummary(this);
            monthTotal = m.optDouble("monthTotal");
            todayTotal = m.optDouble("todayTotal");
            org.json.JSONArray ex = V6.loadArray(V6.expensesFile(this));
            long dayMs = 24 * 3600000L;
            long start = System.currentTimeMillis() - 6 * dayMs;
            for (int i = 0; i < ex.length(); i++) {
                JSONObject e = ex.optJSONObject(i);
                if (e == null) continue;
                long ts = e.optLong("ts");
                int idx = (int) ((ts - start) / dayMs);
                if (idx >= 0 && idx < 7) last7[idx] += e.optDouble("amount");
            }
        } catch (Exception ignored) {}
        expBody.addView(tv("EXPENSES · THIS MONTH", 11, LABEL3,
            "sans-serif-medium"));
        TextView bigRs = tv("₹" + Math.round(monthTotal), 32, LABEL,
            "sans-serif-medium");
        bigRs.setPadding(0, dp(4), 0, dp(2));
        expBody.addView(bigRs);
        expBody.addView(tv("Today ₹" + Math.round(todayTotal)
            + " · last 7 days", 13, LABEL2, "sans-serif"));
        double max = 1;
        for (double v : last7) max = Math.max(max, v);
        LinearLayout bars = new LinearLayout(this);
        bars.setOrientation(LinearLayout.HORIZONTAL);
        bars.setGravity(Gravity.BOTTOM);
        bars.setPadding(0, dp(14), 0, 0);
        String[] dayNames = {"S", "M", "T", "W", "T", "F", "S"};
        java.util.Calendar cal = java.util.Calendar.getInstance();
        cal.add(java.util.Calendar.DAY_OF_YEAR, -6);
        for (int i = 0; i < 7; i++) {
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
            col.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            View bar = new View(this);
            int barH = dp(6) + (int) (dp(54) * (last7[i] / max));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                dp(18), barH);
            bar.setLayoutParams(blp);
            bar.setBackground(Shadcn.surface(this,
                i == 6 ? VIOLET : Shadcn.ACCENT, 4, Color.TRANSPARENT));
            col.addView(bar);
            TextView dl = tv(dayNames[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1],
                11, i == 6 ? LABEL : LABEL3, "sans-serif-medium");
            dl.setGravity(Gravity.CENTER);
            dl.setPadding(0, dp(6), 0, 0);
            col.addView(dl);
            bars.addView(col);
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1);
        }
        expBody.addView(bars);
        expBody.setOnClickListener(v -> showExpenses());
        addPressAnimation(expBody);
        expCard.addView(expBody);
    }
    int limitOf(String pkg, int def) {
        try {
            JSONObject l = new JSONObject(
                lifePrefs().getString("usage_limits", "{}"));
            return l.optInt(pkg, def);
        } catch (Exception e) { return def; }
    }
    void setLimit(String pkg, int minutes) {
        try {
            JSONObject l = new JSONObject(
                lifePrefs().getString("usage_limits", "{}"));
            if (l.length() == 0) {
                l.put("com.instagram.android", 60);
                l.put("com.google.android.youtube", 120);
            }
            l.put(pkg, minutes);
            lifeSet(j1("usage_limits", l));
        } catch (Exception e) { toast(e.getMessage()); }
    }
    boolean habitDone(String h) {
        try {
            org.json.JSONArray arr = V6.habits(this).optJSONArray("habits");
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && h.equals(o.optString("habit")))
                    return o.optBoolean("doneToday");
            }
        } catch (Exception ignored) {}
        return false;
    }
    String habitSubtitle(String h) {
        try {
            org.json.JSONArray arr = V6.habits(this).optJSONArray("habits");
            for (int i = 0; arr != null && i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && h.equals(o.optString("habit")))
                    return "Streak " + o.optInt("streak") + " days · total "
                        + o.optInt("totalDays") + " days";
            }
        } catch (Exception ignored) {}
        return null;
    }
    void addExpenseDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        android.widget.EditText amount = dialogInput(null, "Amount ₹");
        amount.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
            | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        android.widget.EditText note = dialogInput(null,
            "What for? (tea, petrol, recharge…)");
        amount.setLayoutParams(new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams noteLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT);
        noteLp.topMargin = dp(Shadcn.SPACE_3);
        note.setLayoutParams(noteLp);
        box.addView(amount); box.addView(note);
        showDialog(new android.app.AlertDialog.Builder(this)
            .setTitle("Add an expense").setView(box)
            .setPositiveButton("Save", (d, w) -> bg(() -> {
                JSONObject r = V6.addExpense(this,
                    Double.parseDouble(amount.getText().toString().trim()),
                    note.getText().toString());
                JSONObject m = r.optJSONObject("month");
                ui.post(() -> toast(r.optBoolean("ok")
                    ? "Saved · this month ₹"
                        + Math.round(m == null ? 0 : m.optDouble("monthTotal"))
                    : r.optString("error")));
                return r;
            }))
            .setNegativeButton("Cancel", null));
    }
    // v5.2 notes timeline: date groups, dot-and-line, #tags as chips.
    void showNotes() {
        bg(() -> {
            JSONObject r = V6.listNotes(this);
            ui.post(() -> {
                LinearLayout list = new LinearLayout(this);
                list.setOrientation(LinearLayout.VERTICAL);
                org.json.JSONArray notes = r.optJSONArray("notes");
                if (notes == null || notes.length() == 0) {
                    list.addView(tv("No notes yet. Write one from Today.",
                        14, LABEL2, "sans-serif"));
                }
                String lastDay = "";
                java.text.SimpleDateFormat dayFmt =
                    new java.text.SimpleDateFormat("EEE, d MMM yyyy",
                        java.util.Locale.US);
                java.text.SimpleDateFormat timeFmt =
                    new java.text.SimpleDateFormat("h:mm a",
                        java.util.Locale.US);
                for (int i = 0; notes != null && i < notes.length(); i++) {
                    JSONObject n = notes.optJSONObject(i);
                    if (n == null) continue;
                    long ts = n.optLong("ts");
                    String day = ts > 0 ? dayFmt.format(new java.util.Date(ts)) : "";
                    if (!day.equals(lastDay)) {
                        lastDay = day;
                        TextView dh = tv(day.toUpperCase(), 11, LABEL3,
                            "sans-serif-medium");
                        dh.setPadding(dp(22), dp(16), 0, dp(8));
                        list.addView(dh);
                    }
                    final String id = n.optString("id");
                    String text = n.optString("text");
                    LinearLayout entry = new LinearLayout(this);
                    entry.setOrientation(LinearLayout.HORIZONTAL);
                    // Timeline rail: dot + vertical hairline.
                    LinearLayout rail = new LinearLayout(this);
                    rail.setOrientation(LinearLayout.VERTICAL);
                    rail.setGravity(Gravity.CENTER_HORIZONTAL);
                    rail.setLayoutParams(new LinearLayout.LayoutParams(
                        dp(22), LinearLayout.LayoutParams.MATCH_PARENT));
                    View dot = new View(this);
                    dot.setLayoutParams(new LinearLayout.LayoutParams(dp(7), dp(7)));
                    dot.setBackground(Shadcn.surface(this, VIOLET, 999,
                        Color.TRANSPARENT));
                    rail.addView(dot);
                    View line = new View(this);
                    line.setBackgroundColor(SEPARATOR);
                    line.setLayoutParams(new LinearLayout.LayoutParams(
                        Math.max(1, dp(1) / 2), 0, 1f));
                    rail.addView(line);
                    entry.addView(rail);
                    LinearLayout texts = new LinearLayout(this);
                    texts.setOrientation(LinearLayout.VERTICAL);
                    texts.setPadding(dp(6), 0, 0, dp(14));
                    texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
                    texts.addView(tv(text, 15, LABEL, "sans-serif"));
                    LinearLayout meta = new LinearLayout(this);
                    meta.setOrientation(LinearLayout.HORIZONTAL);
                    meta.setGravity(Gravity.CENTER_VERTICAL);
                    meta.setPadding(0, dp(5), 0, 0);
                    if (ts > 0) meta.addView(tv(
                        timeFmt.format(new java.util.Date(ts)),
                        12, LABEL3, "monospace"));
                    java.util.regex.Matcher m = java.util.regex.Pattern
                        .compile("#[A-Za-z0-9_]+").matcher(text);
                    while (m.find()) {
                        TextView chip = tv(m.group(), 11, LABEL2,
                            "sans-serif-medium");
                        chip.setBackground(Shadcn.surface(this,
                            Shadcn.ACCENT, 999, Color.TRANSPARENT));
                        chip.setPadding(dp(8), dp(2), dp(8), dp(2));
                        LinearLayout.LayoutParams clp =
                            new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                        clp.leftMargin = dp(8);
                        chip.setLayoutParams(clp);
                        meta.addView(chip);
                    }
                    texts.addView(meta);
                    entry.addView(texts);
                    entry.setOnClickListener(v -> showDialog(
                        new android.app.AlertDialog.Builder(this)
                            .setTitle("Delete this note?")
                            .setMessage(text)
                            .setPositiveButton("Delete", (d, w) -> bg(() -> {
                                V6.deleteNote(this, id);
                                ui.post(() -> { toast("Note deleted"); showNotes(); });
                                return null;
                            }))
                            .setNegativeButton("Keep", null)));
                    addPressAnimation(entry);
                    list.addView(entry);
                }
                bottomSheet("Notes timeline", list);
            });
            return r;
        });
    }
    void showExpenses() {
        bg(() -> {
            JSONObject m = V6.monthSummary(this);
            ui.post(() -> {
                LinearLayout list = new LinearLayout(this);
                list.setOrientation(LinearLayout.VERTICAL);
                list.setPadding(dp(20), dp(10), dp(20), dp(10));
                ScrollView sv = new ScrollView(this);
                sv.addView(list);
                org.json.JSONArray recent = m.optJSONArray("recent");
                if (recent == null || recent.length() == 0)
                    list.addView(tv("No expenses yet", 15, LABEL2, "sans-serif"));
                for (int i = 0; recent != null && i < recent.length(); i++) {
                    JSONObject e = recent.optJSONObject(i);
                    if (e == null) continue;
                    final String id = e.optString("id");
                    TextView item = tv("₹" + Math.round(e.optDouble("amount"))
                        + " · " + e.optString("note") + " · "
                        + e.optString("date"), 15, LABEL, "sans-serif");
                    item.setPadding(0, dp(8), 0, dp(8));
                    item.setOnClickListener(v -> showDialog(new android.app.AlertDialog.Builder(this).setTitle("Delete this entry?")
                        .setMessage(item.getText())
                        .setPositiveButton("Delete", (d, w) -> bg(() -> {
                            V6.deleteExpense(this, id);
                            ui.post(() -> item.setText("Deleted "));
                            return null;
                        }))
                        .setNegativeButton("Keep", null)));
                    list.addView(item);
                }
                showDialog(new android.app.AlertDialog.Builder(this)
                    .setTitle("This month ₹"
                        + Math.round(m.optDouble("monthTotal")) + " · tap = delete")
                    .setView(sv).setPositiveButton("Done", null));
            });
            return m;
        });
    }

    // ---------- v4.15 views (no music player — separate app) ----------
    LinearLayout dialogList(String title) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20), dp(10), dp(20), dp(10));
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        showDialog(new android.app.AlertDialog.Builder(this)
            .setTitle(title).setView(sv)
            .setPositiveButton("Done", null));
        return list;
    }
    TextView dialogLine(LinearLayout list, String text, float size, int color) {
        TextView t = tv(text, size, color, "sans-serif");
        t.setPadding(0, dp(7), 0, dp(7));
        t.setLineSpacing(dp(2), 1f);
        list.addView(t);
        return t;
    }
    // Horizontal bar: label + violet bar + value.
    void barRow(LinearLayout list, String label, double frac, String value) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(6), 0, dp(6));
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView l = tv(label, 14.5f, LABEL, "sans-serif");
        l.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(l);
        head.addView(tv(value, 13.5f, LABEL2, "sans-serif-medium"));
        wrap.addView(head);
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(Shadcn.surface(this, Shadcn.MUTED, Shadcn.RADIUS_XS));
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(9));
        trLp.topMargin = dp(5);
        track.setLayoutParams(trLp);
        View fill = new View(this);
        GradientDrawable grad = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{Shadcn.PRIMARY_HOVER, Shadcn.PRIMARY_PRESSED});
        grad.setCornerRadius(dp(Shadcn.RADIUS_XS));
        fill.setBackground(grad);
        double f = Math.max(0.02, Math.min(1.0, frac));
        fill.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.MATCH_PARENT, (float) f));
        View rest = new View(this);
        rest.setLayoutParams(new LinearLayout.LayoutParams(0,
            LinearLayout.LayoutParams.MATCH_PARENT, (float) (1.0 - f)));
        track.addView(fill); track.addView(rest);
        wrap.addView(track);
        list.addView(wrap);
    }
    String fmtClock(long ts) {
        return new java.text.SimpleDateFormat("dd MMM, h:mm a",
            java.util.Locale.US).format(new java.util.Date(ts));
    }
    void showWeatherDetail() {
        toast("Fetching the weather…");
        bg(() -> {
            JSONObject w = V6.weather(this, true);
            ui.post(() -> {
                LinearLayout list = dialogList("Nanded weather ");
                dialogLine(list, Math.round(w.optDouble("tempC")) + "°C · "
                    + w.optString("condition"), 24, LABEL);
                dialogLine(list, "Feels like " + Math.round(w.optDouble("feelsLikeC"))
                    + "°C · Max " + Math.round(w.optDouble("maxC"))
                    + "° / Min " + Math.round(w.optDouble("minC")) + "°", 15, LABEL2);
                barRow(list, "Humidity", w.optInt("humidityPct") / 100.0,
                    w.optInt("humidityPct") + "%");
                barRow(list, "Rain chance", w.optInt("rainChancePct") / 100.0,
                    w.optInt("rainChancePct") + "%");
                barRow(list, "Wind", Math.min(1, w.optDouble("windKmh") / 60.0),
                    Math.round(w.optDouble("windKmh")) + " km/h");
                dialogLine(list, "Source: Open-Meteo · Nanded", 12.5f, LABEL3);
            });
            return w;
        });
    }
    void showSalahDetail() {
        try {
            JSONObject cd = V7.salahCountdown(this);
            JSONObject t = cd.optJSONObject("times");
            LinearLayout list = dialogList("Salah · Nanded ");
            long mins = cd.optLong("inMinutes");
            dialogLine(list, "Next prayer: " + cd.optString("next") + " · "
                + cd.optString("at") + " (" + (mins >= 60
                    ? (mins / 60) + " hours " + (mins % 60) + " minutes"
                    : mins + " minutes") + " left)", 17, GREEN);
            String[][] rows = {{"Fajr", "fajr"}, {"Sunrise", "sunrise"},
                {"Dhuhr", "dhuhr"}, {"Asr", "asr"},
                {"Maghrib", "maghrib"}, {"Isha", "isha"}};
            long now = System.currentTimeMillis();
            for (String[] r : rows) {
                boolean past = t != null && t.optLong(r[1] + "Ms") <= now;
                dialogLine(list, (past ? " " : "○ ") + r[0] + " — "
                    + (t == null ? "—" : t.optString(r[1])),
                    16, past ? LABEL2 : LABEL);
            }
            dialogLine(list, t == null ? "" : t.optString("method"), 12.5f, LABEL3);
        } catch (Exception e) { toast(e.getMessage()); }
    }
    void showUsageChart() {
        toast("Fetching usage…");
        bg(() -> {
            JSONObject u = V7.usageChart(this);
            ui.post(() -> {
                LinearLayout list = dialogList("Today's app usage ◔");
                if (!u.optBoolean("usageAccess")) {
                    dialogLine(list, "Usage access is off — allow Usage access in the Settings, "
                        + "then the chart will appear.", 15, ORANGE);
                    return;
                }
                dialogLine(list, "Total screen time today: "
                    + u.optLong("totalMinutes") + " minutes", 16, LABEL);
                org.json.JSONArray apps = u.optJSONArray("apps");
                long max = 1;
                for (int i = 0; apps != null && i < apps.length(); i++)
                    max = Math.max(max, apps.optJSONObject(i).optLong("minutes"));
                for (int i = 0; apps != null && i < apps.length(); i++) {
                    JSONObject a = apps.optJSONObject(i);
                    if (a == null) continue;
                    barRow(list, a.optString("name"),
                        (double) a.optLong("minutes") / max,
                        a.optLong("minutes") + "m · " + a.optDouble("pct") + "%");
                }
                if (apps == null || apps.length() == 0)
                    dialogLine(list, "No data for today yet.", 15, LABEL2);
            });
            return u;
        });
    }
    void showHabitStreaks() {
        bg(() -> {
            JSONObject h = V6.habits(this);
            ui.post(() -> {
                LinearLayout list = dialogList("Habit streaks ");
                org.json.JSONArray arr = h.optJSONArray("habits");
                String[][] meta = {{"gym", " Gym"}, {"namaz", " Prayer"},
                    {"sleep", " Sleep"}};
                for (String[] m : meta) {
                    for (int i = 0; arr != null && i < arr.length(); i++) {
                        JSONObject o = arr.optJSONObject(i);
                        if (o != null && m[0].equals(o.optString("habit"))) {
                            dialogLine(list, m[1] + " — streak "
                                + o.optInt("streak") + " days  · total "
                                + o.optInt("totalDays") + " days · today "
                                + (o.optBoolean("doneToday") ? "done " : "still to do"),
                                16, o.optBoolean("doneToday") ? GREEN : LABEL);
                            barRow(list, "Streak progress (30-day goal)",
                                Math.min(1, o.optInt("streak") / 30.0),
                                o.optInt("streak") + "/30");
                        }
                    }
                }
                dialogLine(list, "Check in for today from the Today tab.", 13, LABEL2);
            });
            return h;
        });
    }
    void showNotesSync() {
        bg(() -> {
            JSONObject r = V6.listNotes(this);
            int queued = MessageQueue.count(this);
            ui.post(() -> {
                LinearLayout list = dialogList("Notes sync ");
                dialogLine(list, "On the phone: " + r.optInt("count")
                    + " notes · queued to send to Catherine: "
                    + queued + " message", 15, LABEL);
                dialogLine(list, queued == 0
                    ? "All synced — Catherine has seen everything "
                    : "Catherine will receive them as soon as the bridge connects.",
                    14, queued == 0 ? GREEN : ORANGE);
                org.json.JSONArray notes = r.optJSONArray("notes");
                for (int i = 0; notes != null && i < Math.min(20, notes.length()); i++) {
                    JSONObject n = notes.optJSONObject(i);
                    if (n == null) continue;
                    dialogLine(list, " " + n.optString("text") + "\n"
                        + fmtClock(n.optLong("ts")), 14.5f, LABEL);
                }
                if (notes == null || notes.length() == 0)
                    dialogLine(list, "No notes yet.", 15, LABEL2);
            });
            return r;
        });
    }
    void showExpenseQuick() {
        LinearLayout list = dialogList("Quick expense ");
        Object[][] quick = {{20, "Tea"}, {50, "Food / breakfast"},
            {100, "Petrol"}, {200, "Grocery"}, {500, "Recharge / bill"}};
        for (Object[] q : quick) {
            final int amt = (Integer) q[0];
            final String note = (String) q[1];
            TextView item = dialogLine(list, "₹" + amt + " · " + note
                + "   — tap to add", 16.5f, LABEL);
            item.setOnClickListener(v -> bg(() -> {
                JSONObject r = V6.addExpense(this, amt, note);
                JSONObject m = r.optJSONObject("month");
                ui.post(() -> {
                    item.setText(" ₹" + amt + " · " + note + " added");
                    item.setTextColor(GREEN);
                    toast("This month total ₹"
                        + Math.round(m == null ? 0 : m.optDouble("monthTotal")));
                });
                return r;
            }));
            addPressAnimation(item);
        }
        TextView custom = dialogLine(list, " Enter your own amount…", 16, VIOLET_SOFT);
        custom.setOnClickListener(v -> addExpenseDialog());
    }
    void showClipboardHistory() {
        bg(() -> {
            JSONObject r = V7.clipboardHistory(this);
            ui.post(() -> {
                LinearLayout list = dialogList("Clipboard history ⧉");
                dialogLine(list, "Tap = copy again. Android rule: history "
                    + "only builds while KatBridge is open.", 13, LABEL2);
                org.json.JSONArray items = r.optJSONArray("items");
                for (int i = 0; items != null && i < items.length(); i++) {
                    JSONObject o = items.optJSONObject(i);
                    if (o == null) continue;
                    final String text = o.optString("text");
                    String shown = text.length() > 140
                        ? text.substring(0, 140) + "…" : text;
                    TextView item = dialogLine(list, "⧉ " + shown + "\n"
                        + fmtClock(o.optLong("ts")), 14.5f, LABEL);
                    item.setOnClickListener(v -> bg(() -> {
                        V7.clipboardSet(this, text);
                        ui.post(() -> toast("Copied ⧉"));
                        return null;
                    }));
                    addPressAnimation(item);
                }
                if (items == null || items.length() == 0)
                    dialogLine(list, "Nothing copied yet — copy something "
                        + "and open KatBridge; it will appear here.", 15, LABEL2);
                TextView clear = dialogLine(list, " Clear history", 15, RED);
                clear.setOnClickListener(v -> bg(() -> {
                    V7.clipboardClear(this);
                    ui.post(() -> toast("Clipboard history cleared"));
                    return null;
                }));
            });
            return r;
        });
    }
    void showFileBrowser(String path) {
        toast("Fetching files…");
        bg(() -> {
            JSONObject r = V7.fileBrowser(this, path);
            ui.post(() -> {
                LinearLayout list = dialogList("Files ");
                dialogLine(list, r.optString("path"), 13, VIOLET_SOFT);
                if (!r.isNull("parent")) {
                    TextView up = dialogLine(list, "⬆ Parent folder", 16, LABEL);
                    final String parent = r.optString("parent");
                    up.setOnClickListener(v -> showFileBrowser(parent));
                    addPressAnimation(up);
                }
                org.json.JSONArray items = r.optJSONArray("items");
                for (int i = 0; items != null && i < items.length(); i++) {
                    JSONObject f = items.optJSONObject(i);
                    if (f == null) continue;
                    boolean dir = f.optBoolean("dir");
                    String size = dir ? "" : " · " + (f.optLong("size") >= 1048576
                        ? (f.optLong("size") / 1048576) + " MB"
                        : Math.max(1, f.optLong("size") / 1024) + " KB");
                    TextView item = dialogLine(list,
                        (dir ? " " : " ") + f.optString("name") + size
                        + "\n" + f.optString("modified"), 14.5f, LABEL);
                    if (dir) {
                        final String fp = f.optString("path");
                        item.setOnClickListener(v -> showFileBrowser(fp));
                        addPressAnimation(item);
                    }
                }
                if (items == null || items.length() == 0)
                    dialogLine(list, "Folder is empty (or no access — "
                        + "check All-files access in Settings).", 15, LABEL2);
            });
            return r;
        });
    }
    void showBatteryHistory() {
        bg(() -> {
            JSONObject r = V7.batteryHistory(this);
            ui.post(() -> {
                LinearLayout list = dialogList("Battery history ");
                dialogLine(list, "Samples: " + r.optInt("count")
                    + " · lowest " + r.optInt("minPct")
                    + "% · highest " + r.optInt("maxPct") + "%", 15, LABEL);
                dialogLine(list, "Last 24 hours (newest first):", 13.5f, LABEL2);
                org.json.JSONArray day = r.optJSONArray("last24h");
                int shown = 0;
                for (int i = (day == null ? -1 : day.length() - 1);
                        i >= 0 && shown < 24; i--, shown++) {
                    JSONObject o = day.optJSONObject(i);
                    if (o == null) continue;
                    barRow(list, fmtClock(o.optLong("ts"))
                        + (o.optBoolean("charging") ? " " : ""),
                        o.optInt("pct") / 100.0, o.optInt("pct") + "%");
                }
                if (day == null || day.length() == 0)
                    dialogLine(list, "Samples are still building — opening the app "
                        + "will keep building the history.", 15, LABEL2);
            });
            return r;
        });
    }

    // ---------- helpers ----------
    interface BgTask { Object run() throws Exception; }
    void bg(BgTask task) {
        new Thread(() -> {
            try {
                Object out = task.run();
                if (out instanceof JSONObject) {
                    JSONObject j = (JSONObject) out;
                    if (!j.optBoolean("ok", true))
                        ui.post(() -> toast(j.optString("error", "failed")));
                }
            } catch (Exception e) {
                ui.post(() -> toast(String.valueOf(e.getMessage())));
            }
            ui.postDelayed(this::refreshLive, 500);
        }).start();
    }
    boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }
    void requestProjection() {
        try {
            MediaProjectionManager mpm =
                (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
        } catch (Exception e) { toast(e.getMessage()); }
    }
    protected void onPause() {
        super.onPause();
        // v5.4 vault auto-lock on background — but not while the
        // import document picker is open (v5.4.1 root-cause fix).
        try { if (!Vault.pickerPending) Vault.lock(); }
        catch (Throwable ignored) {}
    }
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (V8Ui.handleVaultResult(this, req, result, data)) return;
        if (V9Ui.handleResult(this, req, result, data)) return;
        if (req == REQ_PROJECTION) {
            if (result == RESULT_OK && data != null) {
                Intent s = new Intent(this, BridgeService.class);
                s.putExtra("projection_result_code", result);
                s.putExtra("projection_data", data);
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(s);
                else startService(s);
                toast("Screenshot permission granted");
            } else toast("Screenshot permission not granted");
            ui.postDelayed(this::refreshLive, 600);
        }
        if (req == REQ_FILE_DROP && result == RESULT_OK && data != null
                && data.getData() != null) {
            toast("Sending to the PC…");
            handleFileDrop(data.getData());
        }
        if (req == 53 && result == RESULT_OK && data != null) {
            java.util.ArrayList<String> heard = data.getStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (heard != null && !heard.isEmpty()) {
                String phrase = heard.get(0);
                bg(() -> {
                    JSONObject r = V6.addNote(this, phrase);
                    ui.post(() -> toast(r.optBoolean("ok")
                        ? "Note saved and sent to Catherine "
                        : r.optString("error")));
                    return r;
                });
            }
        }
        if (req == REQ_VOICE && result == RESULT_OK && data != null) {
            java.util.ArrayList<String> heard = data.getStringArrayListExtra(
                android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (heard != null && !heard.isEmpty()) {
                String phrase = heard.get(0);
                toast("Heard: " + phrase);
                bg(() -> {
                    JSONObject r = V5.voiceCommand(this, phrase);
                    ui.post(() -> toast(r.optBoolean("ok")
                        ? r.optString("understood") + " "
                        : r.optString("error")));
                    return r;
                });
            }
        }
    }
    void openAutostart() {
        String[][] candidates = {
            {"com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
            {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"},
            {"com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.PurviewTabActivity"},
        };
        for (String[] c : candidates) {
            try {
                Intent i = new Intent();
                i.setComponent(new ComponentName(c[0], c[1]));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                toast("Allow autostart for KatBridge");
                return;
            } catch (Exception ignored) {}
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName())));
            toast("Allow autostart/background in Permissions");
        } catch (Exception e) { toast(e.getMessage()); }
    }
    // v4.10: Start = bridge on + make sure Tailscale is connected.
    // Android cannot silently start another app's VPN, so if the
    // tunnel is down we open Tailscale and say so in a toast; the
    // user's one tap on Connect finishes it.
    void startBridgeWithTailscale() {
        startSvc();
        String ip = TailscaleHelper.tailscaleIp(this);
        if (ip != null) {
            toast("Bridge service started · Tailscale connected (" + ip + ") ");
        } else if (!TailscaleHelper.isInstalled(this)) {
            toast("Bridge started, but the Tailscale app isn't installed — "
                + "Catherine can't reach the phone without it");
        } else {
            toast("Bridge started — Tailscale is off, opening it so you "
                + "can tap Connect (Android won't let me switch it on myself)");
            ui.postDelayed(() -> {
                if (!TailscaleHelper.launch(this))
                    toast("Couldn't open Tailscale — open it manually and tap Connect");
            }, 900);
        }
        ui.postDelayed(this::refreshLive, 700);
    }
    // v4.10: Stop = bridge off + open Tailscale so the user can
    // disconnect. Force-stopping another app's VPN is not allowed
    // for a normal app, so we never claim we turned it off.
    void stopBridgeWithTailscale() {
        AutoStart.setManualStop(this, true);
        stopService(new Intent(this, BridgeService.class));
        String ip = TailscaleHelper.tailscaleIp(this);
        if (ip == null) {
            toast("Bridge service stopped · Tailscale is already off");
        } else if (!TailscaleHelper.isInstalled(this)) {
            toast("Bridge service stopped");
        } else {
            toast("Bridge stopped — opening Tailscale so you can tap "
                + "Disconnect (Android won't let me switch it off myself)");
            ui.postDelayed(() -> {
                if (!TailscaleHelper.launch(this))
                    toast("Couldn't open Tailscale — open it manually and tap Disconnect");
            }, 900);
        }
        ui.postDelayed(this::refreshLive, 700);
    }
    void startSvc() {
        AutoStart.setManualStop(this, false);
        try {
            Intent s = new Intent(this, BridgeService.class);
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(s); else startService(s);
        } catch (Throwable e) {
            toast("Service start failed: " + e.getMessage());
        }
    }
    void toast(String m) { KatToast.show(this, String.valueOf(m)); }
    static String tailscaleIp() { return TailscaleHelper.tailscaleIp(); }
    protected void onResume() { super.onResume(); try { V7.captureClipboard(this); V7.recordBattery(this); } catch (Throwable ignored) {} try { UpdateManager.checkOnResume(this); } catch (Throwable ignored) {} try { refreshLive(); } catch (Throwable ignored) {} try { KatWidgets.refreshAll(this); } catch (Throwable ignored) {} }
    protected void onDestroy() {
        if (refresher != null) ui.removeCallbacks(refresher);
        super.onDestroy();
    }
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        refreshLive();
    }
}
