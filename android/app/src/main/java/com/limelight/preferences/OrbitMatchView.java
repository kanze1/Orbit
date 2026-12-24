package com.limelight.preferences;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import com.limelight.OrbitArt;
import com.limelight.R;

/** Two paths converge on the selected point. The animation never gates selection. */
public final class OrbitMatchView extends View {
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ValueAnimator transition = ValueAnimator.ofFloat(0, 1);
    private final int ink, accent;
    private float phase = 1;

    public OrbitMatchView(Context context, AttributeSet attrs) {
        super(context, attrs);
        ink = context.getColor(R.color.orbit_title);
        accent = context.getColor(R.color.orbit_setting_ink);
        transition.setDuration(getResources().getInteger(android.R.integer.config_mediumAnimTime));
        transition.addUpdateListener(frame -> {
            phase = frame.getAnimatedFraction();
            invalidate();
        });
    }

    void match() {
        settle();
        if (isShown() && OrbitArt.requestedFps(getContext(), true) > 0) transition.start();
    }

    private void settle() {
        transition.cancel();
        phase = 1;
        invalidate();
    }

    @Override protected void onVisibilityChanged(View changed, int visibility) {
        super.onVisibilityChanged(changed, visibility);
        if (visibility != VISIBLE) settle();
    }

    @Override protected void onDetachedFromWindow() {
        settle();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        float unit = Math.min(getWidth(), getHeight()) / 32f;
        canvas.translate(getWidth() / 2f, getHeight() / 2f);
        canvas.scale(unit, unit);
        pen.setStrokeWidth(1.4f);
        pen.setStyle(Paint.Style.STROKE);
        pen.setColor(ink);
        canvas.drawCircle(0, 0, 12, pen);
        canvas.rotate(-24 + (1 - phase) * 180);
        canvas.drawOval(-15, -6, 15, 6, pen);
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(accent);
        canvas.drawCircle(10.5f, -4.3f, 3.2f, pen);
    }
}
