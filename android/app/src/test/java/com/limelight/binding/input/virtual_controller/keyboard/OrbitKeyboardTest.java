package com.limelight.binding.input.virtual_controller.keyboard;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.shadows.ShadowGameManager;
import com.limelight.shadows.ShadowMoonBridge;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=33, qualifiers="w1000dp-h620dp-land", shadows={ShadowGameManager.class, ShadowMoonBridge.class})
public class OrbitKeyboardTest {
    private Activity activity;
    private KeyBoardController controller;
    private KeyBoardTouchPadButton.DigitalButtonListener listener;

    @Before public void setup() {
        activity = Robolectric.buildActivity(Activity.class).setup().get();
        controller = mock(KeyBoardController.class);
        when(controller.getHandler()).thenReturn(new Handler(Looper.getMainLooper()));
        listener = mock(KeyBoardTouchPadButton.DigitalButtonListener.class);
    }

    private KeyBoardTouchPadButton pad(String id) {
        KeyBoardTouchPadButton pad = new KeyBoardTouchPadButton(controller, id, 1, activity);
        pad.addDigitalButtonListener(listener);
        pad.layout(0, 0, 500, 400);
        return pad;
    }

    private MotionEvent event(int action, long time, float x) {
        return MotionEvent.obtain(1000, 1000+time, action, x, 20, 0);
    }

    @Test public void cancelledTapAndFastSwipeNeverGenerateClick() {
        KeyBoardTouchPadButton pad = pad("m_10");
        pad.onElementTouchEvent(event(MotionEvent.ACTION_DOWN,0,10));
        pad.onElementTouchEvent(event(MotionEvent.ACTION_CANCEL,70,10));
        verifyNoInteractions(listener);
        pad.onElementTouchEvent(event(MotionEvent.ACTION_DOWN,0,10));
        pad.onElementTouchEvent(event(MotionEvent.ACTION_MOVE,30,240));
        pad.onElementTouchEvent(event(MotionEvent.ACTION_UP,60,240));
        verify(listener).onMove(anyInt(), anyInt());
        verifyNoMoreInteractions(listener);
    }

    @Test public void tapAndCancelledDragEachProduceOneBalancedPair() {
        KeyBoardTouchPadButton pad = pad("m_11");
        pad.onElementTouchEvent(event(MotionEvent.ACTION_DOWN,0,10));
        pad.onElementTouchEvent(event(MotionEvent.ACTION_UP,70,10));
        pad.onElementTouchEvent(event(MotionEvent.ACTION_DOWN,0,10));
        pad.onElementTouchEvent(event(MotionEvent.ACTION_MOVE,115,280));
        pad.onElementTouchEvent(event(MotionEvent.ACTION_CANCEL,135,280));
        pad.cancelPress();
        verify(listener, times(2)).onClick();
        verify(listener, times(2)).onRelease();
        assertFalse(pad.isPressed());
    }

    @Test public void hidingKeyboardReleasesStickyKeyAndCancelsPendingLongPress() {
        FrameLayout frame = new FrameLayout(activity);
        activity.setContentView(frame);
        PreferenceConfiguration config = PreferenceConfiguration.readPreferences(activity);
        config.stickyModifierKey = true;
        List<Integer> actions = new ArrayList<>();
        KeyBoardLayoutController keyboard = new KeyBoardLayoutController(frame, activity, config) {
            @Override public void sendKeyEvent(KeyEvent event) { actions.add(event.getAction()); }
        };
        keyboard.refreshLayout();
        keyboard.show();
        View ctrl = frame.findViewWithTag(String.valueOf(KeyEvent.KEYCODE_CTRL_LEFT));
        assertNotNull(ctrl);
        ctrl.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN,0,10));
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        assertTrue(keyboard.isModifierKeyPressed(KeyEvent.KEYCODE_CTRL_LEFT));
        ctrl.dispatchTouchEvent(event(MotionEvent.ACTION_UP,1030,10));
        keyboard.hide();
        keyboard.show();
        ctrl.dispatchTouchEvent(event(MotionEvent.ACTION_DOWN,0,10));
        keyboard.hide();
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1));
        keyboard.releaseKeys();
        assertFalse(keyboard.isModifierKeyPressed(KeyEvent.KEYCODE_CTRL_LEFT));
        assertEquals(Arrays.asList(0,1,0,1), actions);
    }
}
