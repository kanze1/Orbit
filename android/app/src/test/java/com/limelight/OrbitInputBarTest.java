package com.limelight;

import android.app.Activity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import com.limelight.preferences.OrbitMouseMode;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.shadows.ShadowGameManager;
import com.limelight.shadows.ShadowMoonBridge;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.limelight.binding.input.KeyboardTranslator.*;
import static com.limelight.binding.input.evdev.EvdevListener.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=33, qualifiers="w900dp-h620dp-land", shadows={ShadowGameManager.class, ShadowMoonBridge.class})
public class OrbitInputBarTest {
    private FrameLayout parent;
    private OrbitInputBar bar;
    private OrbitInputBar.Input input;

    @Before public void setup() {
        Activity activity = Robolectric.buildActivity(Activity.class).setup().get();
        parent = new FrameLayout(activity);
        activity.setContentView(parent);
        input = mock(OrbitInputBar.Input.class);
        bar = new OrbitInputBar(parent, true, input);
        bar.toggle(OrbitMouseMode.POINT);
    }

    private Button button(View v, String text) {
        if (v instanceof Button && text.contentEquals(((Button)v).getText())) return (Button)v;
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup)v;
            for (int i=0; i<group.getChildCount(); i++) {
                Button b = button(group.getChildAt(i), text);
                if (b != null) return b;
            }
        }
        return null;
    }

    @Test public void disablingTouchClearsPreviousModeAndDoesNotOverwriteExternalChoice() {
        PreferenceConfiguration config = PreferenceConfiguration.readPreferences(parent.getContext());
        OrbitMouseMode.apply(config, OrbitMouseMode.TOUCH);
        assertTrue(config.enableMultiTouchScreen);
        OrbitMouseMode.apply(config, OrbitMouseMode.OFF);
        assertFalse(config.touchscreenTrackpad);
        assertFalse(config.enableMultiTouchScreen);
        for (int i=0; i<=5; i++) {
            assertEquals(i == 2 || i == 3 || i == 4, OrbitMouseMode.supported(i, true));
            assertTrue(OrbitMouseMode.supported(i, false));
        }
    }

    @Test public void releaseHeldButtonExactlyOnceOnFocusLossOrHide() {
        assertTrue(button(parent,"左键").performLongClick());
        verify(input).mouse(BUTTON_LEFT, true);
        bar.release();
        bar.release();
        verify(input).mouse(BUTTON_LEFT, false);
        assertTrue(button(parent,"右键").performLongClick());
        button(parent, "收起").performClick();
        verify(input).mouse(BUTTON_RIGHT, true);
        verify(input).mouse(BUTTON_RIGHT, false);
        verifyNoMoreInteractions(input);
        assertEquals(0, parent.getChildCount());
    }

    @Test public void commonControlsUseExistingInputBindingsAndAlwaysProvideAnExit() {
        button(parent, "指点鼠标").performClick();
        verify(input).mode();
        bar.updateMode(OrbitMouseMode.TRACKPAD);
        assertNotNull(button(parent, "触控板"));
        button(parent, "全键盘").performClick();
        button(parent, "输入法").performClick();
        button(parent, "Alt Tab").performClick();
        verify(input).keyboard();
        verify(input).ime();
        verify(input).chord((short)VK_LMENU, (short)VK_TAB);
        button(parent,"中键").performClick();
        verify(input).mouse(BUTTON_MIDDLE, true);
        verify(input).mouse(BUTTON_MIDDLE, false);
        button(parent, "换边").performClick();
        button(parent, "收起").performClick();
        assertFalse(bar.isShown());
    }
}
