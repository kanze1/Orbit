/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller.keyboard;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;

import com.limelight.LimeLog;
import com.limelight.preferences.PreferenceConfiguration;

import java.util.ArrayList;
import java.util.List;

/**
 * This is a digital button on screen element. It is used to get click and double click user input.
 */
public class KeyBoardTouchPadButton extends keyBoardVirtualControllerElement {

    /**
     * Listener interface to update registered observers.
     */
    public interface DigitalButtonListener {

        /**
         * onClick event will be fired on button click.
         */
        void onClick();

        /**
         * onLongClick event will be fired on button long click.
         */
        void onLongClick();

        void onMove(int x, int y);

        /**
         * onRelease event will be fired on button unpress.
         */
        void onRelease();
    }

    private List<DigitalButtonListener> listeners = new ArrayList<>();
    private String text = "";
    private int icon = -1;
    private long timerLongClickTimeout = 3000;
    private final Runnable longClickRunnable = new Runnable() {
        @Override
        public void run() {
            onLongClickCallback();
        }
    };

    private final Paint paint = new Paint();
    private final RectF rect = new RectF();

    public KeyBoardTouchPadButton(KeyBoardController controller, String elementId, int layer, Context context) {
        super(controller, context, elementId);
        preferenceConfiguration=PreferenceConfiguration.readPreferences(context);
    }

    public void addDigitalButtonListener(DigitalButtonListener listener) {
        listeners.add(listener);
    }

    public void setText(String text) {
        this.text = text;
        invalidate();
    }

    public void setIcon(int id) {
        this.icon = id;
        invalidate();
    }

    int pressedColor = 0x2BF5F5F9;

    PreferenceConfiguration preferenceConfiguration;

    @Override
    protected void onElementDraw(Canvas canvas) {
        // set transparent background
        canvas.drawColor(Color.TRANSPARENT);

        paint.setTextSize(getPercent(getWidth(), 25));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStrokeWidth(getDefaultStrokeWidth());

        paint.setColor(isPressed() ? pressedColor : getDefaultColor());

        paint.setStyle(isPressed() ? Paint.Style.FILL_AND_STROKE : Paint.Style.STROKE);

        rect.left = rect.top = paint.getStrokeWidth();
        rect.right = getWidth() - rect.left;
        rect.bottom = getHeight() - rect.top;

        canvas.drawRect(rect, paint);

        if (icon != -1) {
            Drawable d = getResources().getDrawable(icon);
            d.setBounds(5, 5, getWidth() - 5, getHeight() - 5);
            d.draw(canvas);
        } else {
            paint.setStyle(Paint.Style.FILL_AND_STROKE);
            paint.setStrokeWidth(getDefaultStrokeWidth() / 2);
            canvas.drawText(text, getPercent(getWidth(), 50), getPercent(getHeight(), 63), paint);
        }
    }

    private void onClickCallback() {
        _DBG("clicked");
        // notify listeners
        for (DigitalButtonListener listener : listeners) {
            listener.onClick();
        }

        virtualController.getHandler().removeCallbacks(longClickRunnable);
        virtualController.getHandler().postDelayed(longClickRunnable, timerLongClickTimeout);
    }

    private void onLongClickCallback() {
        _DBG("long click");
        // notify listeners
        for (DigitalButtonListener listener : listeners) {
            listener.onLongClick();
        }
    }

    private void onMoveCallback(int x, int y) {
        _DBG("long click");
        // notify listeners
        for (DigitalButtonListener listener : listeners) {
            listener.onMove(x, y);
        }
    }

    private void onReleaseCallback() {
        _DBG("released");
        // notify listeners
        for (DigitalButtonListener listener : listeners) {
            listener.onRelease();
        }

        // We may be called for a release without a prior click
        virtualController.getHandler().removeCallbacks(longClickRunnable);
    }

    private int pointer = MotionEvent.INVALID_POINTER_ID;
    private float downX, downY, lastX, lastY, fractionX, fractionY;
    private boolean moved;
    private final int slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();

    void cancelPress() {
        pointer = MotionEvent.INVALID_POINTER_ID;
        if (isPressed()) {
            setPressed(false);
            onReleaseCallback();
        }
    }

    private void press() {
        setPressed(true);
        onClickCallback();
    }

    @Override
    public boolean onElementTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            cancelPress();
            pointer = event.getPointerId(0);
            downX = lastX = event.getX();
            downY = lastY = event.getY();
            fractionX = fractionY = 0;
            moved = false;
            return true;
        }
        int index = event.findPointerIndex(pointer);
        if (action == MotionEvent.ACTION_CANCEL || index < 0 || action == MotionEvent.ACTION_POINTER_DOWN) {
            cancelPress();
            return true;
        }
        float x = event.getX(index), y = event.getY(index);
        moved |= Math.hypot(x - downX, y - downY) > slop;
        if (action == MotionEvent.ACTION_UP) {
            if (!moved && !isPressed() && event.getEventTime() - event.getDownTime()
                    < android.view.ViewConfiguration.getLongPressTimeout()) press();
            cancelPress();
        } else if (action == MotionEvent.ACTION_MOVE && moved && getWidth() > 0 && getHeight() > 0) {
            // m_10 is a cursor pad. The two drag pads own a button only after crossing touch slop.
            if (!isPressed() && ("m_9".equals(elementId) || "m_11".equals(elementId))) press();
            fractionX += (x - lastX) * (1280f / getWidth()) * preferenceConfiguration.touchPadSensitivity / 100f;
            fractionY += (y - lastY) * (720f / getHeight()) * preferenceConfiguration.touchPadYSensitity / 100f;
            int dx = Math.round(fractionX), dy = Math.round(fractionY);
            fractionX -= dx;
            fractionY -= dy;
            lastX = x;
            lastY = y;
            if (dx != 0 || dy != 0) onMoveCallback(dx, dy);
        }
        return true;
    }
}
