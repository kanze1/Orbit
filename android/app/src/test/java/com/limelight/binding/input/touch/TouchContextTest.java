package com.limelight.binding.input.touch;

import android.os.Looper;
import android.view.View;

import com.limelight.nvstream.NvConnection;
import com.limelight.preferences.PreferenceConfiguration;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.InOrder;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.Duration;

import static com.limelight.nvstream.input.MouseButtonPacket.BUTTON_LEFT;
import static com.limelight.nvstream.input.MouseButtonPacket.BUTTON_RIGHT;
import static org.mockito.Mockito.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class TouchContextTest {
    private NvConnection conn;
    private View view;

    @Before public void setup() {
        conn = mock(NvConnection.class);
        view = new View(RuntimeEnvironment.getApplication());
        view.layout(0, 0, 1280, 720);
    }

    private void tap(TouchContext context, long time) {
        context.setPointerCount(1);
        context.touchDownEvent(100, 100, time, true);
        context.touchUpEvent(100, 100, time + 20);
        context.setPointerCount(0);
    }

    private void advance(long millis) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis));
    }

    private void verifyDoubleTap(TouchContext context) {
        tap(context, 1000);
        advance(40);
        tap(context, 1040);
        advance(700);
        InOrder order = inOrder(conn);
        for (int i = 0; i < 2; i++) {
            order.verify(conn).sendMouseButtonDown(BUTTON_LEFT);
            order.verify(conn).sendMouseButtonUp(BUTTON_LEFT);
        }
        order.verifyNoMoreInteractions();
    }

    @Test public void quickAbsoluteDoubleTapKeepsBothClicks() {
        verifyDoubleTap(new AbsoluteTouchContext(conn, 0, view, false));
    }

    @Test public void quickRelativeDoubleTapKeepsBothClicks() {
        verifyDoubleTap(new RelativeTouchContext(conn, 0, 1280, 720, view, new PreferenceConfiguration()));
    }

    @Test public void naturalDoubleTapDoesNotArmAnExtraClick() {
        TrackpadContext pad = new TrackpadContext(conn, 0);
        verifyDoubleTap(pad);
        clearInvocations(conn);
        tap(pad, 2000);
        advance(300);
        verify(conn).sendMouseButtonDown(BUTTON_LEFT);
        verify(conn).sendMouseButtonUp(BUTTON_LEFT);
        verifyNoMoreInteractions(conn);
    }

    @Test public void addingAFingerDuringDragReleasesOriginalButtonExactlyOnce() {
        TrackpadContext pad = new TrackpadContext(conn, 0);
        tap(pad, 1000);
        pad.setPointerCount(1);
        pad.touchDownEvent(100, 100, 1050, true);
        pad.touchMoveEvent(101, 100, 1060);
        pad.setPointerCount(2);
        pad.cancelTouch();
        pad.setPointerCount(0);
        pad.cancelTouch();
        advance(700);
        verify(conn).sendMouseButtonDown(BUTTON_LEFT);
        verify(conn).sendMouseButtonUp(BUTTON_LEFT);
        verify(conn, never()).sendMouseButtonUp(BUTTON_RIGHT);
    }

    @Test public void modeChangeDrainsPendingTapWithoutReleasingNextGesture() {
        TouchContext[] modes = {
                new AbsoluteTouchContext(conn, 0, view, false),
                new RelativeTouchContext(conn, 0, 1280, 720, view, new PreferenceConfiguration()),
                new TrackpadContext(conn, 0)
        };
        for (TouchContext mode : modes) {
            tap(mode, 1000);
            mode.cancelTouch();
            verify(conn).sendMouseButtonUp(BUTTON_LEFT);
            clearInvocations(conn);
            mode.cancelTouch();
            advance(700);
            verifyNoInteractions(conn);
        }
    }

    @Test public void cancelBeforeOrAfterLongPressCannotLeaveButtonHeld() {
        TouchContext relative = new RelativeTouchContext(conn, 0, 1280, 720, view, new PreferenceConfiguration());
        relative.setPointerCount(1);
        relative.touchDownEvent(100, 100, 1000, true);
        relative.cancelTouch();
        advance(700);
        verifyNoInteractions(conn);

        relative.touchDownEvent(100, 100, 2000, true);
        advance(700);
        relative.cancelTouch();
        relative.touchUpEvent(100, 100, 2800);
        relative.cancelTouch();
        verify(conn).sendMouseButtonDown(BUTTON_LEFT);
        verify(conn).sendMouseButtonUp(BUTTON_LEFT);
        verifyNoMoreInteractions(conn);
    }

    @Test public void swappedAbsoluteLongPressReleasesOnlyTheActiveButton() {
        TouchContext absolute = new AbsoluteTouchContext(conn, 0, view, true);
        absolute.touchDownEvent(100, 100, 1000, true);
        advance(700);
        absolute.cancelTouch();
        absolute.cancelTouch();
        InOrder order = inOrder(conn);
        order.verify(conn).sendMouseButtonDown(BUTTON_RIGHT);
        order.verify(conn).sendMouseButtonUp(BUTTON_RIGHT);
        order.verify(conn).sendMouseButtonDown(BUTTON_LEFT);
        order.verify(conn).sendMouseButtonUp(BUTTON_LEFT);
        order.verifyNoMoreInteractions();
    }

    @Test public void secondFingerEndsExistingRelativeDrag() {
        TouchContext relative = new RelativeTouchContext(conn, 0, 1280, 720, view, new PreferenceConfiguration());
        relative.setPointerCount(1);
        relative.touchDownEvent(100, 100, 1000, true);
        advance(700);
        relative.setPointerCount(2);
        verify(conn).sendMouseButtonDown(BUTTON_LEFT);
        verify(conn).sendMouseButtonUp(BUTTON_LEFT);
        relative.cancelTouch();
        verifyNoMoreInteractions(conn);
    }
}
