package com.kat.bridge;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

// Polished 3D Catherine sprite frames (v4.5), sliced from one consistent
// character sheet into res/drawable-nodpi (384x384, black bg,
// Muse-app style): dark hair, black glasses, navy blazer. Decoded once
// per process and shared by AvatarView (floating + in-app), the widgets
// and the toast thumb, so animation never re-decodes.
public class CatSprites {
    public static final int IDLE = 0, BLINK = 1, WAVE = 2,
        LAUGH = 3, LOOK = 4, WINK = 5;
    static final String[] NAMES = {"cat_idle", "cat_blink", "cat_wave",
        "cat_laugh", "cat_look", "cat_wink"};
    static Bitmap[] frames;

    public static synchronized Bitmap frame(Context c, int which) {
        if (frames == null) {
            frames = new Bitmap[NAMES.length];
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inScaled = false; // nodpi: keep the 384px source as-is
            for (int i = 0; i < NAMES.length; i++) {
                try {
                    int res = c.getResources().getIdentifier(
                        NAMES[i], "drawable", c.getPackageName());
                    if (res != 0) frames[i] = BitmapFactory.decodeResource(
                        c.getResources(), res, opts);
                } catch (Exception ignored) {}
            }
        }
        if (which < 0 || which >= frames.length) which = IDLE;
        // Fall back to idle if a frame somehow failed to decode.
        return frames[which] != null ? frames[which] : frames[IDLE];
    }

    // Draw one frame centre-cropped into a circle of radius r at (cx, cy).
    // Caller owns clipping/ring; alpha enables crossfades.
    public static void drawInCircle(Canvas cv, Bitmap bmp, float cx,
                                    float cy, float r, int alpha,
                                    Paint paint) {
        if (bmp == null || alpha <= 0) return;
        paint.setAlpha(Math.min(255, alpha));
        paint.setFilterBitmap(true);
        cv.drawBitmap(bmp, null,
            new RectF(cx - r, cy - r, cx + r, cy + r), paint);
        paint.setAlpha(255);
    }

    // Convenience for still surfaces (widgets): clip + frame in one call.
    public static void drawCircular(Canvas cv, Context c, int which,
                                    float cx, float cy, float r,
                                    Paint paint) {
        cv.save();
        Path clip = new Path();
        clip.addCircle(cx, cy, r, Path.Direction.CW);
        cv.clipPath(clip);
        drawInCircle(cv, frame(c, which), cx, cy, r, 255, paint);
        cv.restore();
    }
}
