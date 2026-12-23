package com.kat.bridge;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.widget.RemoteViews;
import org.json.JSONObject;

// Home-screen widgets (v4.6 AMOLED redesign; v4.5: 3D Catherine sprite stills — wave on the
// status widget, idle in the actions header — on a black disc blending
// with the sprite bg). Content is rendered as a
// canvas-drawn bitmap — gradient dark-emerald glass, gold hairline, soft
// inner highlight/shadow, refined typography, drawn battery ring, avatar
// with emerald/gold ring — because plain RemoteViews layouts looked flat.
// Tap zones are transparent overlay views on top of the bitmap.
// Refresh: system period, after every tap, on service start/stop, on
// resize, and every 15 min while BridgeService runs.
public class KatWidgets {
    public static final String ACTION_FLASHLIGHT = "com.kat.bridge.WIDGET_FLASHLIGHT";
    public static final String ACTION_DND = "com.kat.bridge.WIDGET_DND";
    public static final String ACTION_SPEAK = "com.kat.bridge.WIDGET_SPEAK";
    public static final String ACTION_RING = "com.kat.bridge.WIDGET_RING";

    // shadcn tokens shared with the app (see Shadcn.java).
    static final int GOLD = Color.parseColor("#C5B6FF"); // widgets stay dark (v5.3)
    static final int EMERALD = Shadcn.EMERALD;
    static final int GREEN = Shadcn.SUCCESS;
    static final int LABEL2 = Color.parseColor("#A3A3A3");

    static int id(Context c, String type, String name) {
        return c.getResources().getIdentifier(name, type, c.getPackageName());
    }
    static PendingIntent broadcast(Context c, String action, int code) {
        Intent i = new Intent(c, KatWidgetActionReceiver.class).setAction(action);
        return PendingIntent.getBroadcast(c, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static PendingIntent openApp(Context c) {
        Intent i = new Intent(c, MainActivity.class)
            .putExtra("tab", 0)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(c, 900, i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    static int batteryPct(Context c) {
        try {
            Intent bat = c.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int level = bat.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = bat.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                if (scale > 0 && level >= 0) return level * 100 / scale;
            }
        } catch (Exception ignored) {}
        return -1;
    }
    static boolean charging(Context c) {
        try {
            Intent bat = c.registerReceiver(null,
                new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
            if (bat != null) {
                int s = bat.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
                return s == BatteryManager.BATTERY_STATUS_CHARGING
                    || s == BatteryManager.BATTERY_STATUS_FULL;
            }
        } catch (Exception ignored) {}
        return false;
    }
    static String storageFree() {
        try {
            StatFs fs = new StatFs(Environment.getExternalStorageDirectory().getPath());
            return String.format("%.0f GB free", fs.getAvailableBytes() / 1e9);
        } catch (Exception e) { return "storage —"; }
    }
    static boolean dndOn(Context c) {
        try { return V3.dndGet(c).optBoolean("dndOn"); }
        catch (Exception e) { return false; }
    }

    // Render size from widget options (dp), capped for RemoteViews limits.
    static int[] renderSize(Context c, AppWidgetManager mgr, int widgetId,
                            int defW, int defH) {
        float d = c.getResources().getDisplayMetrics().density;
        int wDp = defW, hDp = defH;
        try {
            Bundle o = mgr.getAppWidgetOptions(widgetId);
            int minW = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0);
            int minH = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0);
            if (minW > 0) wDp = minW;
            if (minH > 0) hDp = minH;
        } catch (Exception ignored) {}
        // v4.7: keep the bitmap SMALL. v4.6 rendered up to 1400x700
        // ARGB_8888 (~3.9 MB) and shipped it through RemoteViews;
        // oversized widget bitmaps get dropped/rejected by the widget
        // host (binder + per-widget bitmap-memory limits), leaving the
        // launcher's blank white loading placeholder on screen — the
        // exact bug the user screenshotted. Cap at 840x480 and
        // ~360k pixels (~1.4 MB worst case, typically far less);
        // fitXY upscales slightly, still crisp at widget size.
        int w = Math.min(840, Math.max(320, Math.round(wDp * d * 0.9f)));
        int h = Math.min(480, Math.max(160, Math.round(hDp * d * 0.9f)));
        long px = (long) w * h, maxPx = 360000L;
        if (px > maxPx) {
            double k = Math.sqrt((double) maxPx / px);
            w = Math.max(320, (int) (w * k));
            h = Math.max(160, (int) (h * k));
        }
        return new int[]{w, h};
    }

    // AMOLED-black premium card: pure #000 base (user direction — no
    // grey shades), subtle emerald/gold aurora glows so accents pop on
    // true black, gold hairline + inner white hairline, top sheen.
    static void drawCard(Canvas cv, float w, float h, float u) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float r = h * 0.10f;
        RectF rect = new RectF(1.5f * u, 1.5f * u, w - 1.5f * u, h - 1.5f * u);
        p.setColor(Color.argb(120, 0, 0, 0));
        cv.drawRoundRect(new RectF(rect.left, rect.top + 3 * u,
            rect.right, rect.bottom + 3 * u), r, r, p);
        // Pure AMOLED black base with a whisper of emerald top-left.
        p.setAlpha(255);
        p.setShader(new LinearGradient(0, 0, w, h,
            new int[]{Shadcn.BACKGROUND, Color.BLACK, Color.BLACK},
            new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        cv.drawRoundRect(rect, r, r, p);
        p.setShader(null);
        // Emerald aurora, top-left.
        p.setAlpha(255);
        p.setShader(new RadialGradient(w * 0.10f, -h * 0.30f, w * 0.72f,
            Color.argb(74, 108, 92, 231), Color.argb(0, 108, 92, 231),
            Shader.TileMode.CLAMP));
        cv.drawRoundRect(rect, r, r, p);
        p.setShader(null);
        // Gold aurora whisper, bottom-right.
        p.setAlpha(255);
        p.setShader(new RadialGradient(w * 1.02f, h * 1.18f, w * 0.58f,
            Color.argb(42, 70, 50, 160), Color.argb(0, 70, 50, 160),
            Shader.TileMode.CLAMP));
        cv.drawRoundRect(rect, r, r, p);
        p.setShader(null);
        // Top glass sheen.
        p.setAlpha(255);
        p.setShader(new LinearGradient(0, 0, 0, h * 0.5f,
            Color.argb(22, 255, 255, 255), Color.argb(0, 255, 255, 255),
            Shader.TileMode.CLAMP));
        cv.drawRoundRect(rect, r, r, p);
        p.setShader(null);
        // Gold hairline.
        p.setAlpha(255);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 1.4f * u));
        p.setShader(new LinearGradient(0, 0, w, h,
            new int[]{Color.argb(200, 139, 127, 240),
                      Color.argb(80, 139, 127, 240),
                      Color.argb(160, 108, 92, 231)},
            null, Shader.TileMode.CLAMP));
        cv.drawRoundRect(rect, r, r, p);
        p.setShader(null);
        // Inner white hairline.
        float in = 5 * u;
        p.setStrokeWidth(Math.max(1f, 0.9f * u));
        p.setColor(Color.argb(30, 255, 255, 255));
        cv.drawRoundRect(new RectF(rect.left + in, rect.top + in,
            rect.right - in, rect.bottom - in), r - in, r - in, p);
        p.setStyle(Paint.Style.FILL);
    }

    static void drawAvatar(Canvas cv, Context c, float cx, float cy, float r,
                           float u, boolean running, int frame) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        // Glow.
        p.setColor(Color.argb(70, 108, 92, 231));
        cv.drawCircle(cx, cy, r + 5 * u, p);
        // Black backdrop disc (opaque) — blends with the sprite's
        // black background; faint navy lift at the top.
        p.setAlpha(255);
        p.setShader(new RadialGradient(cx, cy - r * 0.55f, r * 1.7f,
            new int[]{Color.parseColor("#101623"), Color.parseColor("#05070D"),
                      Color.parseColor("#000000")},
            new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, r, p);
        p.setShader(null);
        // Catherine herself (3D sprite still), circular-clipped.
        p.setAlpha(255);
        CatSprites.drawCircular(cv, c, frame, cx, cy, r, p);
        // Outer gold hairline ring.
        p.setAlpha(255);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, 1.3f * u));
        p.setColor(Color.argb(165, 139, 127, 240));
        cv.drawCircle(cx, cy, r + 5.5f * u, p);
        // Emerald->gold ring.
        p.setStrokeWidth(3.0f * u);
        p.setShader(new LinearGradient(cx - r, cy - r, cx + r, cy + r,
            new int[]{Shadcn.ACCENT_FOREGROUND, EMERALD, GOLD,
                      Color.parseColor("#241D52")},
            null, Shader.TileMode.CLAMP));
        cv.drawCircle(cx, cy, r, p);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        // Presence dot.
        float dotR = Math.max(4f * u, r * 0.14f);
        float dotX = cx + r * 0.72f, dotY = cy + r * 0.72f;
        p.setAlpha(255);
        p.setColor(Color.parseColor("#05070D"));
        cv.drawCircle(dotX, dotY, dotR + 1.8f * u, p);
        p.setColor(running ? GREEN : Shadcn.WARNING);
        cv.drawCircle(dotX, dotY, dotR, p);
    }

    static Paint textPaint(float size, int color, String font, boolean bold) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setTextSize(size);
        p.setColor(color);
        p.setTypeface(Typeface.create(font,
            bold ? Typeface.BOLD : Typeface.NORMAL));
        return p;
    }

    static String dateLine() {
        try {
            return new java.text.SimpleDateFormat("EEE, d MMM \u00b7 h:mm a",
                java.util.Locale.US).format(new java.util.Date());
        } catch (Exception e) { return ""; }
    }
    static int lerpColor(int a, int b, float t) {
        return Color.rgb(
            (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t),
            (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t),
            (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t));
    }
    // Status pill; returns pill width.
    static float drawPill(Context c, Canvas cv, float x, float y, float u,
                          boolean running, float maxW) {
        String status = PrivacyPause.isPaused(c) ? "Paused" : running ? "Running" : "Stopped";
        Paint tp = textPaint(27 * u,
            running ? Color.parseColor("#5EEA96")
                    : Color.parseColor("#FFB340"),
            "sans-serif-medium", false);
        float pillW = Math.min(tp.measureText(status) + 86 * u, maxW);
        float pillH = 52 * u;
        Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        pill.setColor(running ? Color.parseColor("#041A10")
                              : Color.parseColor("#1A1004"));
        cv.drawRoundRect(new RectF(x, y, x + pillW, y + pillH),
            pillH / 2, pillH / 2, pill);
        pill.setAlpha(255);
        pill.setStyle(Paint.Style.STROKE);
        pill.setStrokeWidth(Math.max(1f, 1.3f * u));
        pill.setColor(running ? Color.argb(120, 48, 209, 88)
                              : Color.argb(120, 255, 159, 10));
        cv.drawRoundRect(new RectF(x, y, x + pillW, y + pillH),
            pillH / 2, pillH / 2, pill);
        pill.setStyle(Paint.Style.FILL);
        pill.setColor(running ? GREEN : Shadcn.WARNING);
        cv.drawCircle(x + 32 * u, y + pillH / 2, 8 * u, pill);
        cv.drawText(status, x + 54 * u, y + pillH * 0.68f, tp);
        return pillW;
    }

    static Bitmap renderStatus(Context c, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(Color.BLACK); // fully opaque: never washed/white
        float u = h / 520f; // design unit (preview canvas 1100x520)
        drawCard(cv, w, h, u);
        boolean running = BridgeService.running;
        int pct = batteryPct(c);
        boolean chg = charging(c);
        boolean compact = h < w * 0.34f; // 4x1-ish: drop footer lines

        float pad = Math.max(44 * u, w * 0.045f);
        float avR = h * (compact ? 0.36f : 0.323f);
        float avCx = pad + avR, avCy = h / 2f;
        drawAvatar(cv, c, avCx, avCy, avR, u, running, CatSprites.WAVE);

        float ringR = h * (compact ? 0.34f : 0.227f);
        float ringCx = w - pad - ringR;
        float ringCy = h / 2f;

        float tx = avCx + avR + 52 * u;
        float textMaxW = Math.max(60 * u, ringCx - ringR - 44 * u - tx);
        float nameSize = (compact ? 62 : 74) * u;
        Paint eyebrow = textPaint(25 * u, GOLD, "sans-serif-medium", false);
        eyebrow.setLetterSpacing(0.28f);
        Paint name = textPaint(nameSize, Color.WHITE,
            "sans-serif-medium", false);
        name.setLetterSpacing(0.005f);
        float nameW = name.measureText("Catherine");
        if (nameW > textMaxW) name.setTextSize(nameSize * textMaxW / nameW);

        if (compact) {
            cv.drawText("Catherine", tx, h * 0.46f, name);
            drawPill(c, cv, tx, h * 0.56f, u * 0.9f, running, textMaxW);
        } else {
            cv.drawText("KATBRIDGE", tx, 140 * u, eyebrow);
            cv.drawText("Catherine", tx, 228 * u, name);
            drawPill(c, cv, tx, 248 * u, u, running, textMaxW);
            Paint stat = textPaint(30 * u, Color.parseColor("#D8D8EA"),
                "sans-serif", false);
            cv.drawText((chg ? "\u26a1 " : "") + storageFree(),
                tx, 368 * u, stat);
            Paint date = textPaint(26 * u, Shadcn.MUTED_FOREGROUND,
                "sans-serif", false);
            cv.drawText(configLine(c), tx, 410 * u, date);
        }

        // Battery ring: dark track + emerald->gold segmented arc.
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setAlpha(255);
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setStrokeWidth(17 * u);
        ring.setColor(Shadcn.MUTED);
        RectF rr = new RectF(ringCx - ringR, ringCy - ringR,
            ringCx + ringR, ringCy + ringR);
        cv.drawArc(rr, 0, 360, false, ring);
        if (pct >= 0) {
            int segs = Math.max(1, pct);
            for (int i = 0; i < segs; i++) {
                ring.setColor(lerpColor(Shadcn.ACCENT_FOREGROUND,
                    GOLD, i / 100f));
                cv.drawArc(rr, -90 + i * 3.6f, 4.4f, false, ring);
            }
        }
        Paint pctPaint = textPaint((compact ? 52 : 62) * u, Color.WHITE,
            "sans-serif-medium", false);
        pctPaint.setTextAlign(Paint.Align.CENTER);
        cv.drawText(pct >= 0 ? pct + "%" : "\u2014%", ringCx,
            ringCy + (compact ? 4 : 0) * u, pctPaint);
        if (!compact) {
            Paint bl = textPaint(20 * u, Shadcn.MUTED_FOREGROUND,
                "sans-serif-medium", false);
            bl.setTextAlign(Paint.Align.CENTER);
            bl.setLetterSpacing(0.24f);
            cv.drawText("BATTERY", ringCx, ringCy + 44 * u, bl);
        }
        return bmp;
    }

    // Refined drawn icons inside tinted circles (no emoji fonts).
    static void drawIcon(Canvas cv, int kind, float cx, float cy, float s,
                         int color, float u) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setAlpha(255);
        // Tinted disc behind icon.
        p.setColor(Color.argb(38, Color.red(color), Color.green(color),
            Color.blue(color)));
        cv.drawCircle(cx, cy, s, p);
        p.setColor(color);
        if (kind == 0) { // torch / flashlight
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(5 * u);
            p.setStrokeCap(Paint.Cap.ROUND);
            cv.drawRoundRect(new RectF(cx - 13 * u, cy - 4 * u,
                cx + 13 * u, cy + 36 * u), 8 * u, 8 * u, p);
            Path head = new Path();
            head.moveTo(cx - 20 * u, cy - 4 * u);
            head.lineTo(cx + 20 * u, cy - 4 * u);
            head.lineTo(cx + 13 * u, cy - 30 * u);
            head.lineTo(cx - 13 * u, cy - 30 * u);
            head.close();
            cv.drawPath(head, p);
            p.setStrokeWidth(4 * u);
            for (int a = -50; a <= 50; a += 25) {
                double rad = Math.toRadians(a - 90);
                cv.drawLine(cx + (float) Math.cos(rad) * 30 * u,
                    cy - 36 * u + (float) Math.sin(rad) * 8 * u,
                    cx + (float) Math.cos(rad) * 43 * u,
                    cy - 46 * u + (float) Math.sin(rad) * 14 * u, p);
            }
        } else if (kind == 1) { // moon / DND
            p.setStyle(Paint.Style.FILL);
            Path moon = new Path();
            moon.addArc(new RectF(cx - 32 * u, cy - 32 * u,
                cx + 32 * u, cy + 32 * u), 55, 250);
            moon.arcTo(new RectF(cx - 2 * u, cy - 36 * u,
                cx + 52 * u, cy + 28 * u), 305, -250);
            moon.close();
            cv.drawPath(moon, p);
        } else if (kind == 2) { // waveform / speak
            p.setStyle(Paint.Style.FILL);
            float[] hs = {16, 34, 52, 34, 16};
            for (int j = 0; j < 5; j++) {
                float bx = cx + (j - 2) * 20 * u;
                cv.drawRoundRect(new RectF(bx - 5 * u, cy - hs[j] / 2 * u,
                    bx + 5 * u, cy + hs[j] / 2 * u), 5 * u, 5 * u, p);
            }
        } else { // bell / ring
            p.setStyle(Paint.Style.FILL);
            cv.drawArc(new RectF(cx - 30 * u, cy - 36 * u,
                cx + 30 * u, cy + 24 * u), 180, 180, true, p);
            cv.drawRect(cx - 30 * u, cy - 6 * u, cx + 30 * u, cy + 22 * u, p);
            cv.drawRoundRect(new RectF(cx - 38 * u, cy + 20 * u,
                cx + 38 * u, cy + 31 * u), 5 * u, 5 * u, p);
            cv.drawCircle(cx, cy + 44 * u, 8 * u, p);
            cv.drawCircle(cx, cy - 42 * u, 6 * u, p);
        }
    }

    static Bitmap renderActions(Context c, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(Color.BLACK); // fully opaque: never washed/white
        float u = h / 520f;
        drawCard(cv, w, h, u);
        boolean running = BridgeService.running;
        boolean compact = h < w * 0.34f;

        float pad = Math.max(44 * u, w * 0.04f);
        float headerH = compact ? 0 : 176 * u;
        if (!compact) {
            float avR = 54 * u;
            float avCx = pad + avR, avCy = 44 * u + avR;
            drawAvatar(cv, c, avCx, avCy, avR, u, running, CatSprites.IDLE);
            float tx = avCx + avR + 30 * u;
            Paint name = textPaint(48 * u, Color.WHITE,
                "sans-serif-medium", false);
            cv.drawText("Catherine", tx, 100 * u, name);
            Paint sub = textPaint(22 * u, GOLD, "sans-serif-medium", false);
            sub.setLetterSpacing(0.26f);
            cv.drawText("QUICK ACTIONS", tx, 140 * u, sub);
            // Status pill, right-aligned.
            Paint tp = textPaint(28 * u,
                running ? Color.parseColor("#5EEA96")
                        : Color.parseColor("#FFB340"),
                "sans-serif-medium", false);
            String status = PrivacyPause.isPaused(c) ? "Paused" : running ? "Running" : "Stopped";
            float pillW = tp.measureText(status) + 86 * u;
            float px = w - pad - pillW, py = 64 * u, pillH = 54 * u;
            Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
            pill.setColor(running ? Color.parseColor("#041A10")
                                  : Color.parseColor("#1A1004"));
            cv.drawRoundRect(new RectF(px, py, px + pillW, py + pillH),
                pillH / 2, pillH / 2, pill);
            pill.setAlpha(255);
            pill.setStyle(Paint.Style.STROKE);
            pill.setStrokeWidth(Math.max(1f, 1.3f * u));
            pill.setColor(running ? Color.argb(120, 48, 209, 88)
                                  : Color.argb(120, 255, 159, 10));
            cv.drawRoundRect(new RectF(px, py, px + pillW, py + pillH),
                pillH / 2, pillH / 2, pill);
            pill.setStyle(Paint.Style.FILL);
            pill.setColor(running ? GREEN : Shadcn.WARNING);
            cv.drawCircle(px + 32 * u, py + pillH / 2, 8 * u, pill);
            cv.drawText(status, px + 54 * u, py + pillH * 0.68f, tp);
        }

        String[] labels = {"Light", "DND", "Speak", "Ring"};
        String[] states = {Controls.torchOn ? "On" : "Off",
            dndOn(c) ? "On" : "Off", "Tap",
            V3.ringActive() ? "Ringing" : "Find"};
        boolean[] active = {Controls.torchOn, dndOn(c), false,
            V3.ringActive()};
        int[] iconColors = {Color.parseColor("#FFD60A"),
            Color.parseColor("#BF5AF2"), Shadcn.ACCENT_FOREGROUND,
            Shadcn.WARNING};
        float gap = 26 * u;
        float tileTop = compact ? 36 * u : 196 * u;
        float tileH = h - tileTop - (compact ? 36 : 48) * u;
        float tileW = (w - pad * 2 - gap * 3) / 4f;
        for (int i = 0; i < 4; i++) {
            float x = pad + i * (tileW + gap);
            RectF tile = new RectF(x, tileTop, x + tileW, tileTop + tileH);
            Paint tp = new Paint(Paint.ANTI_ALIAS_FLAG);
            if (active[i]) { // emerald glow under active tile
                tp.setColor(Color.argb(70, 108, 92, 231));
                cv.drawRoundRect(new RectF(tile.left - 6 * u,
                    tile.top - 6 * u, tile.right + 6 * u,
                    tile.bottom + 10 * u), 46 * u, 46 * u, tp);
            }
            tp.setAlpha(255);
            tp.setShader(new LinearGradient(x, tileTop, x, tileTop + tileH,
                active[i]
                    ? new int[]{Shadcn.ACCENT,
                                Color.parseColor("#1B1745")}
                    : new int[]{Shadcn.CARD,
                                Shadcn.CARD_GRADIENT_END},
                null, Shader.TileMode.CLAMP));
            cv.drawRoundRect(tile, 40 * u, 40 * u, tp);
            tp.setShader(null);
            tp.setAlpha(255);
            tp.setStyle(Paint.Style.STROKE);
            tp.setStrokeWidth(Math.max(1f, (active[i] ? 2f : 1.3f) * u));
            tp.setColor(active[i] ? Color.argb(220, 139, 127, 240)
                                  : Color.argb(64, 255, 255, 255));
            cv.drawRoundRect(tile, 40 * u, 40 * u, tp);
            tp.setStyle(Paint.Style.FILL);
            float cx = x + tileW / 2f;
            float iconCy = tileTop + tileH * (compact ? 0.34f : 0.32f);
            drawIcon(cv, i, cx, iconCy, 46 * u, iconColors[i], u);
            Paint label = textPaint(34 * u, Color.WHITE,
                "sans-serif-medium", false);
            label.setTextAlign(Paint.Align.CENTER);
            cv.drawText(labels[i], cx, tileTop + tileH - 72 * u, label);
            Paint state = textPaint(25 * u,
                active[i] ? Color.parseColor("#5EEA96")
                          : Shadcn.MUTED_FOREGROUND,
                "sans-serif", false);
            state.setTextAlign(Paint.Align.CENTER);
            cv.drawText(states[i], cx, tileTop + tileH - 28 * u, state);
        }
        return bmp;
    }

    // Native fallback layouts (AMOLED black, plain text/buttons) used
    // if bitmap rendering or the RemoteViews update ever fails, so the
    // widget can never sit as a blank white card.
    static RemoteViews fallbackStatus(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(),
            id(c, "layout", "widget_status_fallback"));
        int pct = batteryPct(c);
        v.setTextViewText(id(c, "id", "fallback_status"),
            (PrivacyPause.isPaused(c) ? "Paused" : BridgeService.running ? "Running" : "Stopped")
            + (pct >= 0 ? " \u00b7 " + pct + "% battery" : "")
            + " \u00b7 " + storageFree());
        v.setOnClickPendingIntent(id(c, "id", "widget_root"), openApp(c));
        return v;
    }
    static RemoteViews fallbackActions(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(),
            id(c, "layout", "widget_actions_fallback"));
        v.setOnClickPendingIntent(id(c, "id", "btn_flashlight"),
            broadcast(c, ACTION_FLASHLIGHT, 901));
        v.setOnClickPendingIntent(id(c, "id", "btn_dnd"),
            broadcast(c, ACTION_DND, 902));
        v.setOnClickPendingIntent(id(c, "id", "btn_speak"),
            broadcast(c, ACTION_SPEAK, 903));
        v.setOnClickPendingIntent(id(c, "id", "btn_ring"),
            broadcast(c, ACTION_RING, 904));
        return v;
    }
    public static void updateStatus(Context c, AppWidgetManager mgr, int widgetId) {
        boolean wasLight = Shadcn.light;
        if (wasLight) Shadcn.apply(false); // widgets stay dark
        try {
            RemoteViews v = new RemoteViews(c.getPackageName(),
                id(c, "layout", "widget_status"));
            int[] size = renderSize(c, mgr, widgetId, 320, 140);
            Bitmap bmp = renderStatus(c, size[0], size[1]);
            if (bmp == null) throw new IllegalStateException("null bitmap");
            v.setImageViewBitmap(id(c, "id", "widget_image"), bmp);
            v.setOnClickPendingIntent(id(c, "id", "widget_root"), openApp(c));
            mgr.updateAppWidget(widgetId, v);
        } catch (Throwable t) {
            try { mgr.updateAppWidget(widgetId, fallbackStatus(c)); }
            catch (Throwable ignored) {}
        } finally { if (wasLight) Shadcn.apply(true); }
    }
    public static void updateActions(Context c, AppWidgetManager mgr, int widgetId) {
        boolean wasLight = Shadcn.light;
        if (wasLight) Shadcn.apply(false); // widgets stay dark
        try {
            RemoteViews v = new RemoteViews(c.getPackageName(),
                id(c, "layout", "widget_actions"));
            int[] size = renderSize(c, mgr, widgetId, 320, 160);
            Bitmap bmp = renderActions(c, size[0], size[1]);
            if (bmp == null) throw new IllegalStateException("null bitmap");
            v.setImageViewBitmap(id(c, "id", "widget_image"), bmp);
            v.setOnClickPendingIntent(id(c, "id", "btn_flashlight"),
                broadcast(c, ACTION_FLASHLIGHT, 901));
            v.setOnClickPendingIntent(id(c, "id", "btn_dnd"),
                broadcast(c, ACTION_DND, 902));
            v.setOnClickPendingIntent(id(c, "id", "btn_speak"),
                broadcast(c, ACTION_SPEAK, 903));
            v.setOnClickPendingIntent(id(c, "id", "btn_ring"),
                broadcast(c, ACTION_RING, 904));
            mgr.updateAppWidget(widgetId, v);
        } catch (Throwable t) {
            try { mgr.updateAppWidget(widgetId, fallbackActions(c)); }
            catch (Throwable ignored) {}
        } finally { if (wasLight) Shadcn.apply(true); }
    }
    // v5.4 widget config: info line from user toggles.
    static String configLine(Context c) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        try {
            if (V8.widgetShow(c, "salah")) {
                JSONObject cd = V7.salahCountdown(c);
                parts.add(cd.optString("next") + " " + cd.optString("at"));
            }
            if (V8.widgetShow(c, "tasks")) {
                int open = 0;
                org.json.JSONArray t = Autonomy.loadTasks(c);
                for (int i = 0; i < t.length(); i++) {
                    JSONObject o = t.optJSONObject(i);
                    if (o != null && !o.optBoolean("done")) open++;
                }
                parts.add(open + " tasks");
            }
            if (V8.widgetShow(c, "weather")) {
                JSONObject w = V6.weather(c, false);
                if (w.has("tempC")) parts.add(Math.round(w.optDouble("tempC")) + "\u00b0C");
            }
            if (V8.widgetShow(c, "pc"))
                parts.add(BridgeService.running ? "bridge on" : "bridge off");
        } catch (Exception ignored) {}
        if (parts.isEmpty()) return dateLine();
        return String.join(" \u00b7 ", parts);
    }
    // v5.4 search widget: dark pill, tap opens system-wide search.
    static Bitmap renderSearch(Context c, int w, int h) {
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        cv.drawColor(Color.BLACK);
        float u = h / 220f;
        drawCard(cv, w, h, u);
        Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
        pill.setColor(Color.parseColor("#0A0A0A"));
        float pad = 36 * u;
        RectF pr = new RectF(pad, h * 0.24f, w - pad, h * 0.76f);
        cv.drawRoundRect(pr, pr.height() / 2, pr.height() / 2, pill);
        pill.setStyle(Paint.Style.STROKE);
        pill.setStrokeWidth(Math.max(1f, 1.5f * u));
        pill.setColor(Color.parseColor("#262626"));
        cv.drawRoundRect(pr, pr.height() / 2, pr.height() / 2, pill);
        pill.setStyle(Paint.Style.STROKE);
        pill.setStrokeWidth(5 * u);
        pill.setStrokeCap(Paint.Cap.ROUND);
        pill.setColor(GOLD);
        float cx = pr.left + 52 * u, cy = h / 2f, r = 20 * u;
        cv.drawCircle(cx, cy, r, pill);
        cv.drawLine(cx + r * 0.75f, cy + r * 0.75f,
            cx + r * 1.55f, cy + r * 1.55f, pill);
        Paint tp = textPaint(34 * u, LABEL2, "sans-serif", false);
        cv.drawText("Search apps, files, notes\u2026",
            cx + 52 * u, cy + 12 * u, tp);
        return bmp;
    }
    public static void updateSearch(Context c, AppWidgetManager mgr,
            int widgetId) {
        try {
            RemoteViews v = new RemoteViews(c.getPackageName(),
                id(c, "layout", "widget_search"));
            int[] size = renderSize(c, mgr, widgetId, 320, 80);
            v.setImageViewBitmap(id(c, "id", "search_image"),
                renderSearch(c, size[0], size[1]));
            Intent i = new Intent(c, MainActivity.class)
                .putExtra("action", "search")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent pi = PendingIntent.getActivity(c, 910, i,
                PendingIntent.FLAG_UPDATE_CURRENT
                    | PendingIntent.FLAG_IMMUTABLE);
            v.setOnClickPendingIntent(id(c, "id", "search_root"), pi);
            mgr.updateAppWidget(widgetId, v);
        } catch (Throwable ignored) {}
    }
    public static void refreshAll(Context c) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(c);
            for (int wid : mgr.getAppWidgetIds(
                    new ComponentName(c, KatWidgetStatus.class))) {
                try { updateStatus(c, mgr, wid); } catch (Throwable ignored) {}
            }
            for (int wid : mgr.getAppWidgetIds(
                    new ComponentName(c, KatWidgetActions.class))) {
                try { updateActions(c, mgr, wid); } catch (Throwable ignored) {}
            }
            for (int wid : mgr.getAppWidgetIds(
                    new ComponentName(c, KatWidgetSearch.class))) {
                try { updateSearch(c, mgr, wid); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    public static class KatWidgetStatus extends AppWidgetProvider {
        public void onEnabled(Context c) { refreshAll(c); }
        public void onUpdate(Context c, AppWidgetManager mgr, int[] ids) {
            for (int wid : ids) updateStatus(c, mgr, wid);
        }
        public void onAppWidgetOptionsChanged(Context c, AppWidgetManager mgr,
                int widgetId, Bundle newOptions) {
            updateStatus(c, mgr, widgetId);
        }
    }
    public static class KatWidgetSearch extends AppWidgetProvider {
        public void onEnabled(Context c) { refreshAll(c); }
        public void onUpdate(Context c, AppWidgetManager mgr, int[] ids) {
            for (int wid : ids) updateSearch(c, mgr, wid);
        }
        public void onAppWidgetOptionsChanged(Context c,
                AppWidgetManager mgr, int widgetId, Bundle newOptions) {
            updateSearch(c, mgr, widgetId);
        }
    }
    public static class KatWidgetActions extends AppWidgetProvider {
        public void onEnabled(Context c) { refreshAll(c); }
        public void onUpdate(Context c, AppWidgetManager mgr, int[] ids) {
            for (int wid : ids) updateActions(c, mgr, wid);
        }
        public void onAppWidgetOptionsChanged(Context c, AppWidgetManager mgr,
                int widgetId, Bundle newOptions) {
            updateActions(c, mgr, widgetId);
        }
    }
}
