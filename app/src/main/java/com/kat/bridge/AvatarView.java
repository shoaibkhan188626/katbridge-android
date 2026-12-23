package com.kat.bridge;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import java.util.Random;

// Catherine's animated avatar (v4.5): polished 3D sprite frames
// (CatSprites, Muse-app style — dark hair, black glasses, navy blazer
// on black) inside a premium emerald/gold ring with presence dot; the
// disc behind her is black so it blends seamlessly with the sprite bg.
// Idle by default; blinks every ~3-4s (150ms), occasional look/wink/
// laugh, a brief wave every ~20s and on tap (with her voice clip —
// the tap handlers play it). Frames crossfade; gentle bob + breathing
// scale. Bitmaps decode once (shared cache), ~30fps max, and the loop
// stops when the view detaches or is hidden. Used in the app Home
// header and as the floating home-screen avatar.
public class AvatarView extends View {
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint bmpPaint = new Paint(Paint.ANTI_ALIAS_FLAG
        | Paint.FILTER_BITMAP_FLAG);
    int sizeDp = 104;
    final Handler handler = new Handler(Looper.getMainLooper());
    final Random rnd = new Random();
    boolean attached = false, animating = false;

    // Frame state machine (all times are System.currentTimeMillis).
    int current = CatSprites.IDLE, previous = CatSprites.IDLE;
    long transitionAt = 0;
    long waveUntil = 0, nextWaveAt = 0;
    long blinkUntil = 0, nextBlinkAt = 0;
    int expression = CatSprites.IDLE;
    long expressionUntil = 0, nextExpressionAt = 0;

    // Cached shaders, rebuilt only when the view size changes.
    int shaderSize = -1;
    Shader backdropShader, ringShader, sheenShader;

    final Runnable tick = new Runnable() {
        public void run() {
            if (!animating) return;
            invalidate();
            handler.postDelayed(this, 33); // ~30fps cap
        }
    };

    public AvatarView(Context c) { this(c, 104); }
    public AvatarView(Context c, int sizeDp) {
        super(c);
        this.sizeDp = sizeDp;
        // Warm the shared sprite cache off the draw path.
        CatSprites.frame(c, CatSprites.IDLE);
    }

    protected void onMeasure(int w, int h) {
        float d = getResources().getDisplayMetrics().density;
        int s = Math.round(sizeDp * d);
        setMeasuredDimension(s, s);
    }

    // She waves (used on tap, alongside the voice clip, and by the
    // floating avatar's Speak menu item).
    public void wave() {
        long now = System.currentTimeMillis();
        waveUntil = now + 1600;
        nextWaveAt = now + 19000 + rnd.nextInt(3000);
        invalidate();
    }
    public boolean performClick() {
        wave();
        return super.performClick();
    }

    void resetSchedule(long now) {
        nextBlinkAt = now + 2800 + rnd.nextInt(1200);   // ~3-4s
        nextExpressionAt = now + 6000 + rnd.nextInt(5000);
        nextWaveAt = now + 19000 + rnd.nextInt(3000);   // ~20s
        waveUntil = blinkUntil = expressionUntil = 0;
        expression = CatSprites.IDLE;
        current = previous = CatSprites.IDLE;
        transitionAt = now;
    }
    void startLoop() {
        if (!attached || animating || getVisibility() != VISIBLE) return;
        animating = true;
        handler.post(tick);
    }
    void stopLoop() {
        animating = false;
        handler.removeCallbacks(tick);
    }
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        resetSchedule(System.currentTimeMillis());
        startLoop();
    }
    protected void onDetachedFromWindow() {
        attached = false;
        stopLoop();
        super.onDetachedFromWindow();
    }
    protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (visibility == VISIBLE) {
            resetSchedule(System.currentTimeMillis());
            startLoop();
        } else stopLoop();
    }
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) startLoop(); else stopLoop();
    }

    // Which frame should be on screen right now.
    int frameAt(long now) {
        if (now >= nextWaveAt && nextWaveAt != 0) {
            waveUntil = now + 1400; // brief greeting wave ~every 20s
            nextWaveAt = now + 19000 + rnd.nextInt(3000);
        }
        if (now < waveUntil) return CatSprites.WAVE;
        if (now >= nextExpressionAt && nextExpressionAt != 0) {
            int pick = rnd.nextInt(100);
            if (pick < 45) {          // look around
                expression = CatSprites.LOOK;
                expressionUntil = now + 1100;
            } else if (pick < 75) {   // wink
                expression = CatSprites.WINK;
                expressionUntil = now + 750;
            } else {                  // laugh, the rarest
                expression = CatSprites.LAUGH;
                expressionUntil = now + 1250;
            }
            nextExpressionAt = now + 7000 + rnd.nextInt(7000);
        }
        if (now < expressionUntil) return expression;
        if (now >= nextBlinkAt && nextBlinkAt != 0) {
            blinkUntil = now + 150;
            nextBlinkAt = now + 3000 + rnd.nextInt(1000); // every ~3-4s
        }
        if (now < blinkUntil) return CatSprites.BLINK;
        return CatSprites.IDLE;
    }

    protected void onDraw(Canvas canvas) {
        float d = getResources().getDisplayMetrics().density;
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0) return;
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        long now = System.currentTimeMillis();
        double pulsePhase = (now % 2400) / 2400.0 * Math.PI * 2;
        float pulse = 0.5f + 0.5f * (float) Math.sin(pulsePhase);
        float outerR = size / 2f - 2 * d;
        float ringR = outerR - 5 * d;

        if (shaderSize != (int) size) {
            shaderSize = (int) size;
            // Black disc, faint navy lift at top — blends with the
            // sprite's black background.
            backdropShader = new RadialGradient(cx, cy - ringR * 0.55f,
                ringR * 1.7f,
                new int[]{Color.parseColor("#101623"),
                          Color.parseColor("#05070D"),
                          Color.parseColor("#000000")},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            ringShader = new LinearGradient(cx - ringR, cy - ringR,
                cx + ringR, cy + ringR,
                new int[]{Color.parseColor("#A79BFF"),
                          Shadcn.PRIMARY,
                          Shadcn.EMERALD,
                          Color.parseColor("#241D52")},
                null, Shader.TileMode.CLAMP);
            sheenShader = new LinearGradient(cx, cy - ringR, cx,
                cy + ringR,
                new int[]{Color.argb(22, 255, 255, 255),
                          Color.argb(0, 255, 255, 255),
                          Color.argb(26, 0, 0, 0)},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP);
        }

        // Soft emerald glow.
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(Color.argb((int) (52 + 54 * pulse), 16, 185, 129));
        canvas.drawCircle(cx, cy, outerR, paint);

        // Black backdrop disc (also the decode-failure fallback; the
        // sprite's own black bg covers it in normal use).
        paint.setAlpha(255);
        paint.setShader(backdropShader);
        canvas.drawCircle(cx, cy, ringR, paint);
        paint.setShader(null);

        // Catherine sprite, circular-clipped, crossfading between frames
        // with a gentle bob + breathing scale (drawn a touch oversize so
        // the bob never exposes the disc edge).
        int target = frameAt(now);
        if (target != current) {
            previous = current;
            current = target;
            transitionAt = now;
        }
        float fade = Math.min(1f, (now - transitionAt) / 180f);
        float breath = 1.03f + 0.012f
            * (float) Math.sin(now / 1500.0 * Math.PI);
        float bobY = ringR * 0.012f
            * (float) Math.sin(now / 1500.0 * Math.PI + 0.6);
        canvas.save();
        Path clip = new Path();
        clip.addCircle(cx, cy, ringR, Path.Direction.CW);
        canvas.clipPath(clip);
        if (fade < 1f && previous != current)
            CatSprites.drawInCircle(canvas,
                CatSprites.frame(getContext(), previous),
                cx, cy + bobY, ringR * breath, 255, bmpPaint);
        CatSprites.drawInCircle(canvas,
            CatSprites.frame(getContext(), current),
            cx, cy + bobY, ringR * breath,
            Math.round(255 * fade), bmpPaint);
        // Gentle top sheen.
        paint.setAlpha(255);
        paint.setShader(sheenShader);
        canvas.drawCircle(cx, cy, ringR, paint);
        paint.setShader(null);
        canvas.restore();

        // Emerald -> gold ring + rotating shimmer.
        paint.setAlpha(255);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.8f * d);
        paint.setShader(ringShader);
        canvas.drawCircle(cx, cy, ringR, paint);
        paint.setShader(null);
        float shimmerStart = (now % 6000) / 6000f * 360f;
        paint.setStrokeWidth(3.6f * d);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(Color.argb(215, 255, 240, 200));
        canvas.drawArc(new RectF(cx - ringR, cy - ringR, cx + ringR,
            cy + ringR), shimmerStart, 46, false, paint);
        paint.setStrokeCap(Paint.Cap.BUTT);

        // Presence dot (dark separator matches the black disc).
        float dotR = 7 * d;
        float dotX = cx + ringR * 0.72f, dotY = cy + ringR * 0.72f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.argb((int) (90 + 70 * pulse), 48, 209, 88));
        canvas.drawCircle(dotX, dotY, dotR + 3 * d * pulse, paint);
        paint.setAlpha(255);
        paint.setColor(Color.parseColor("#05070D"));
        canvas.drawCircle(dotX, dotY, dotR + 1.6f * d, paint);
        paint.setColor(Shadcn.SUCCESS);
        canvas.drawCircle(dotX, dotY, dotR, paint);
    }
}
