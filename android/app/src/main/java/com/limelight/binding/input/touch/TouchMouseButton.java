package com.limelight.binding.input.touch;

import android.os.Handler;

import com.limelight.nvstream.NvConnection;

/** A touch context owns at most one mouse press, including a delayed tap release. */
final class TouchMouseButton {
    private final NvConnection conn;
    private final Handler handler;
    private final Runnable delayedRelease = this::release;
    private byte held;

    TouchMouseButton(NvConnection conn, Handler handler) {
        this.conn = conn;
        this.handler = handler;
    }

    void press(byte button) {
        release();
        held = button;
        conn.sendMouseButtonDown(button);
    }

    void tap(byte button, int delayMs) {
        press(button);
        handler.postDelayed(delayedRelease, delayMs);
    }

    // A second tap can continue a natural trackpad drag without lifting the button.
    boolean continuePress(byte button) {
        handler.removeCallbacks(delayedRelease);
        if (held == button) return true;
        release();
        return false;
    }

    void release() {
        handler.removeCallbacks(delayedRelease);
        if (held != 0) {
            conn.sendMouseButtonUp(held);
            held = 0;
        }
    }
}
