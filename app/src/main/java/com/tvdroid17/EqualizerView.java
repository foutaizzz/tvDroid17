package com.tvdroid17;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * The little equalizer of the status bar: three bars of different heights, rounded at the
 * ends, centred on the middle of the icon. They pulse while something is playing.
 *
 * The bars are drawn here rather than loaded from a vector, because the animated vectors of
 * the platform are not drawn by this firmware, and because the pulse is easier to follow
 * when the bars grow and shrink around their own centre.
 */
public class EqualizerView extends View {
    /** The centre and the resting height of each bar, in the 24x24 space of the icon. */
    private static final float[] CENTRES = {5f, 12f, 19f};
    private static final float[] HEIGHTS = {7f, 13f, 9f};
    private static final float STROKE = 2.6f;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;
    private long started;

    public EqualizerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        // Information only: the icon is never a target for the remote.
        setFocusable(false);
        setFocusableInTouchMode(false);
        setClickable(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        started = SystemClock.uptimeMillis();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) started = SystemClock.uptimeMillis();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float scale = getWidth() / 24f;
        if (scale <= 0f) return;
        paint.setStrokeWidth(STROKE * scale);
        float middle = getHeight() / 2f;
        float seconds = (SystemClock.uptimeMillis() - started) / 1000f;
        for (int bar = 0; bar < CENTRES.length; bar++) {
            // Each bar pulses on its own rhythm, between half and full height.
            float wave = (float) Math.sin(seconds * 4.4f + bar * 1.9f);
            float pulse = 0.55f + 0.45f * (wave + 1f) / 2f;
            float half = HEIGHTS[bar] / 2f * scale * pulse;
            float x = CENTRES[bar] * scale;
            canvas.drawLine(x, middle - half, x, middle + half, paint);
        }
        // The bars keep moving as long as the icon is on screen.
        postInvalidateOnAnimation();
    }
}
