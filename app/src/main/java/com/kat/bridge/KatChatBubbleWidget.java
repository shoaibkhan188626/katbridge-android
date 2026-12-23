package com.kat.bridge;
import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.widget.RemoteViews;

// v4.8 home-screen chat-bubble widget: small round Catherine bubble.
// Tap opens the floating chat head (avatar + composer expanded) over
// whatever app is in front — same drag-down-to-dismiss X as the
// floating avatar. Static frame (AppWidgets cannot animate); the
// floating head she opens is the animated one.
public class KatChatBubbleWidget extends AppWidgetProvider {
    public static final String ACTION_CHAT = "com.kat.bridge.WIDGET_CHAT";

    public void onUpdate(Context c, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) {
            try { mgr.updateAppWidget(id, build(c)); }
            catch (Exception ignored) {}
        }
    }
    public void onEnabled(Context c) {
        try {
            AppWidgetManager mgr = AppWidgetManager.getInstance(c);
            int[] ids = mgr.getAppWidgetIds(new android.content.ComponentName(
                c, KatChatBubbleWidget.class));
            onUpdate(c, mgr, ids);
        } catch (Exception ignored) {}
    }

    static RemoteViews build(Context c) {
        RemoteViews v = new RemoteViews(c.getPackageName(),
            id(c, "layout", "widget_chat_bubble"));
        v.setImageViewBitmap(id(c, "id", "bubble_img"), render(c));
        Intent i = new Intent(c, KatWidgetActionReceiver.class)
            .setAction(ACTION_CHAT);
        PendingIntent pi = PendingIntent.getBroadcast(c, 905, i,
            PendingIntent.FLAG_UPDATE_CURRENT
                | PendingIntent.FLAG_IMMUTABLE);
        v.setOnClickPendingIntent(id(c, "id", "bubble_root"), pi);
        v.setOnClickPendingIntent(id(c, "id", "bubble_img"), pi);
        return v;
    }

    // 240x240 bitmap — far under RemoteViews limits (v4.7 lesson).
    static Bitmap render(Context c) {
        int s = 240;
        Bitmap bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cx = s / 2f, cy = s / 2f, r = s * 0.44f;
        // Black disc + sprite + emerald ring + gold hairline.
        p.setColor(Color.BLACK);
        cv.drawCircle(cx, cy, r, p);
        CatSprites.drawCircular(cv, c, CatSprites.WAVE, cx, cy, r, p);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(Color.rgb(108, 92, 231));
        p.setStrokeWidth(7f);
        cv.drawCircle(cx, cy, r - 4f, p);
        p.setColor(Color.argb(200, 139, 127, 240));
        p.setStrokeWidth(2.5f);
        cv.drawCircle(cx, cy, r + 3f, p);
        p.setStyle(Paint.Style.FILL);
        // Presence dot (top-right) + emerald chat badge (bottom-left).
        p.setColor(Color.rgb(34, 197, 94));
        cv.drawCircle(cx + r * 0.72f, cy - r * 0.72f, 15f, p);
        p.setColor(Color.BLACK);
        cv.drawCircle(cx + r * 0.72f, cy - r * 0.72f, 15f,
            strokePaint(Color.BLACK, 5f));
        float bx = cx - r * 0.68f, by = cy + r * 0.68f;
        p.setColor(Color.rgb(5, 150, 105));
        cv.drawCircle(bx, by, 30f, p);
        cv.drawCircle(bx, by, 30f, strokePaint(Color.argb(220, 139, 127, 240), 3f));
        p.setColor(Color.WHITE);
        p.setTextSize(34f);
        p.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = p.getFontMetrics();
        cv.drawText("✎", bx, by - (fm.ascent + fm.descent) / 2f, p);
        return bmp;
    }

    static int id(Context c, String type, String name) {
        return c.getResources().getIdentifier(name, type, c.getPackageName());
    }

    static Paint strokePaint(int color, float width) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setColor(color);
        p.setStrokeWidth(width);
        return p;
    }
}
