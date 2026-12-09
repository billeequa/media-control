package com.jack.bigphoneplayer;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.LinearLayout;
import java.util.function.IntConsumer;

/** Full-width source gestures with native taps on the picker button. */
final class SourceHeader extends LinearLayout {
    private final IntConsumer cycleSource;
    private final int touchSlop, swipeDistance;
    private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float downX, downY, hintAlpha;
    private boolean tapCancelled, multiplePointers;
    private ValueAnimator hintAnimation;

    SourceHeader(Context context, AppPalette palette, IntConsumer cycleSource) {
        super(context);
        this.cycleSource = cycleSource;
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(20), dp(10), dp(20), 0);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        swipeDistance = Math.max(dp(28), touchSlop);
        hintPaint.setColor(palette.accent);
        hintPaint.setStyle(Paint.Style.STROKE);
        hintPaint.setStrokeWidth(dp(2));
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            downX = event.getX();
            downY = event.getY();
            tapCancelled = multiplePointers = false;
        } else if (action != MotionEvent.ACTION_CANCEL) {
            float dx = event.getX() - downX;
            float dy = event.getY() - downY;
            if (action == MotionEvent.ACTION_POINTER_DOWN) multiplePointers = true;
            if (!tapCancelled && (multiplePointers || Math.abs(dx) > touchSlop || Math.abs(dy) > touchSlop)) {
                // Clear any pressed child before the finger can turn the drag into a click.
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
                tapCancelled = true;
            }
            if (action == MotionEvent.ACTION_UP && !multiplePointers
                    && Math.abs(dx) >= swipeDistance && Math.abs(dx) > Math.abs(dy)) {
                cycleSource.accept(dx < 0 ? 1 : -1);
                return true;
            }
        }
        if (!tapCancelled) super.dispatchTouchEvent(event);
        return true;
    }

    private void showTouchHint() {
        if (hintAnimation != null) hintAnimation.cancel();
        hintAlpha = ValueAnimator.areAnimatorsEnabled() ? 1 : 0;
        invalidate();
        if (hintAlpha == 0) return;
        hintAnimation = ValueAnimator.ofFloat(1, 0);
        hintAnimation.setStartDelay(300);
        hintAnimation.setDuration(1000);
        hintAnimation.addUpdateListener(frame -> {
            hintAlpha = (float) frame.getAnimatedValue();
            invalidate();
        });
        hintAnimation.start();
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (hintAlpha <= 0) return;
        hintPaint.setAlpha(Math.round(155 * hintAlpha));
        float inset = hintPaint.getStrokeWidth() / 2;
        int radius = dp(12);
        canvas.drawRoundRect(inset, inset, getWidth() - inset, getHeight() - inset, radius, radius, hintPaint);
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) {
            showTouchHint();
        } else if (hintAnimation != null) {
            hintAnimation.cancel();
            hintAlpha = 0;
            invalidate();
        }
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
}
