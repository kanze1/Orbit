package com.limelight;

import android.os.Looper;
import android.view.InputDevice;
import android.view.MotionEvent;

import com.limelight.binding.input.capture.InputCaptureProvider;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.OrbitMouseMode;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.ui.StreamView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;

import java.time.Duration;

import static android.view.MotionEvent.*;
import static com.limelight.nvstream.input.MouseButtonPacket.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class GameTouchInputTest {
    public static class Owner extends Game {
        int keyboards;
        @Override public void toggleKeyboard() { keyboards++; }
    }

    private Owner game;
    private StreamView view;
    private NvConnection conn;
    private PreferenceConfiguration prefs;

    @Before public void setup() {
        game = Robolectric.buildActivity(Owner.class).get();
        conn = game.conn = mock(NvConnection.class);
        view = new StreamView(game);
        view.layout(0, 0, 1280, 720);
        prefs = new PreferenceConfiguration();
        prefs.trackpadDragDropThreshold = 400;
        InputCaptureProvider capture = new InputCaptureProvider() {};
        capture.enableCapture();
        ReflectionHelpers.setField(game, "prefConfig", prefs);
        ReflectionHelpers.setField(game, "streamView", view);
        ReflectionHelpers.setField(game, "inputCaptureProvider", capture);
    }

    private void mode(int id) {
        ReflectionHelpers.callInstanceMethod(game, "applyMouseMode",
                ReflectionHelpers.ClassParameter.from(int.class, id));
    }

    private void input(int source, int action, int count, long time, int flags) {
        PointerProperties[] properties = new PointerProperties[count];
        PointerCoords[] positions = new PointerCoords[count];
        for (int i = 0; i < count; i++) {
            properties[i] = new PointerProperties();
            properties[i].id = i;
            properties[i].toolType = TOOL_TYPE_FINGER;
            positions[i] = new PointerCoords();
            positions[i].x = 120 + i * 50;
            positions[i].y = 100;
        }
        MotionEvent event = MotionEvent.obtain(1000, time, action, count, properties, positions,
                0, 0, 1, 1, 0, 0, source, flags);
        try {
            assertTrue(game.handleMotionEvent(view, event));
        } finally {
            event.recycle();
        }
    }

    private void screen(int action, int count, long time) {
        input(InputDevice.SOURCE_TOUCHSCREEN, action, count, time, 0);
    }

    @Test public void stationaryHoldEndingWithUpCannotStartSyntheticDrag() {
        input(InputDevice.SOURCE_MOUSE, ACTION_DOWN, 1, 1000, 0);
        input(InputDevice.SOURCE_MOUSE, ACTION_UP, 1, 1500, 0);
        verifyNoInteractions(conn);
    }

    @Test public void cancellingSyntheticMouseDragReleasesEvenIfHostSupportsPen() {
        input(InputDevice.SOURCE_MOUSE, ACTION_DOWN, 1, 1000, 0);
        input(InputDevice.SOURCE_MOUSE, ACTION_MOVE, 1, 1500, 0);
        input(InputDevice.SOURCE_MOUSE, ACTION_CANCEL, 1, 1600, 0);
        verify(conn).sendMouseButtonDown(BUTTON_LEFT);
        verify(conn).sendMouseButtonUp(BUTTON_LEFT);
        verifyNoMoreInteractions(conn);
    }

    @Test public void bothTrackpadModesRecognizeRightTapInEitherLiftOrder() {
        for (int id : new int[] { OrbitMouseMode.TRACKPAD, OrbitMouseMode.GAMING }) {
            for (int lifted = 0; lifted < 2; lifted++) {
                mode(id);
                screen(ACTION_DOWN, 1, 1000);
                screen(ACTION_POINTER_DOWN | (1 << ACTION_POINTER_INDEX_SHIFT), 2, 1010);
                screen(ACTION_POINTER_UP | (lifted << ACTION_POINTER_INDEX_SHIFT), 2, 1030);
                screen(ACTION_UP, 1, 1040);
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
                verify(conn).sendMouseButtonDown(BUTTON_RIGHT);
                verify(conn).sendMouseButtonUp(BUTTON_RIGHT);
                verifyNoMoreInteractions(conn);
                clearInvocations(conn);
            }
        }
    }

    @Test public void thirdFingerOwnsGestureUntilAllPointersAreUp() {
        mode(OrbitMouseMode.TRACKPAD);
        screen(ACTION_DOWN, 1, 1000);
        screen(ACTION_POINTER_DOWN | (1 << ACTION_POINTER_INDEX_SHIFT), 2, 1010);
        screen(ACTION_POINTER_DOWN | (2 << ACTION_POINTER_INDEX_SHIFT), 3, 1020);
        screen(ACTION_POINTER_UP | (2 << ACTION_POINTER_INDEX_SHIFT), 3, 1030);
        screen(ACTION_POINTER_UP | (1 << ACTION_POINTER_INDEX_SHIFT), 2, 1040);
        screen(ACTION_UP, 1, 1050);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertEquals(1, game.keyboards);
        verifyNoInteractions(conn);
    }

    @Test public void quickLeftTapClosesPreviousTwoFingerClickFirst() {
        mode(OrbitMouseMode.TRACKPAD);
        screen(ACTION_DOWN, 1, 1000);
        screen(ACTION_POINTER_DOWN | (1 << ACTION_POINTER_INDEX_SHIFT), 2, 1010);
        screen(ACTION_POINTER_UP | (1 << ACTION_POINTER_INDEX_SHIFT), 2, 1030);
        screen(ACTION_UP, 1, 1040);
        screen(ACTION_DOWN, 1, 1080);
        screen(ACTION_UP, 1, 1100);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        org.mockito.InOrder order = inOrder(conn);
        order.verify(conn).sendMouseButtonDown(BUTTON_RIGHT);
        order.verify(conn).sendMouseButtonUp(BUTTON_RIGHT);
        order.verify(conn).sendMouseButtonDown(BUTTON_LEFT);
        order.verify(conn).sendMouseButtonUp(BUTTON_LEFT);
        order.verifyNoMoreInteractions();
    }

    @Test public void cancelledShortcutIsNotATap() {
        mode(OrbitMouseMode.GAMING);
        screen(ACTION_DOWN, 1, 1000);
        screen(ACTION_POINTER_DOWN | (1 << ACTION_POINTER_INDEX_SHIFT), 2, 1010);
        screen(ACTION_POINTER_DOWN | (2 << ACTION_POINTER_INDEX_SHIFT), 3, 1020);
        input(InputDevice.SOURCE_TOUCHSCREEN, ACTION_POINTER_UP | (2 << ACTION_POINTER_INDEX_SHIFT),
                3, 1030, FLAG_CANCELED);
        screen(ACTION_CANCEL, 2, 1040);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertEquals(0, game.keyboards);
        verifyNoInteractions(conn);
    }

    @Test public void modeSwitchCancelsNativeTouchAndDropsTrailingUp() {
        mode(OrbitMouseMode.TOUCH);
        screen(ACTION_DOWN, 1, 1000);
        mode(OrbitMouseMode.POINT);
        screen(ACTION_UP, 1, 1050);
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        verify(conn).sendTouchEvent(eq(MoonBridge.LI_TOUCH_EVENT_DOWN), eq(0), anyFloat(), anyFloat(),
                anyFloat(), anyFloat(), anyFloat(), anyShort());
        verify(conn).sendTouchEvent(MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL, 0, 0, 0, 0, 0, 0, MoonBridge.LI_ROT_UNKNOWN);
        verifyNoMoreInteractions(conn);
    }
}
