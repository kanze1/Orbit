package com.limelight;

import android.app.AlertDialog;
import android.os.Looper;
import android.widget.TextView;

import com.limelight.binding.video.MediaCodecDecoderRenderer;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.PreferenceConfiguration;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.util.ReflectionHelpers;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class OrbitStreamMenuTest {
    public static class Owner extends Game {
        boolean toggled;
        @Override public void toggleHUD() { toggled = true; }
    }

    @Test public void firstMenuEntryShowsLaunchTargetsAndLiveDecoderWithStatsAction() {
        Owner owner = Robolectric.buildActivity(Owner.class).get();
        owner.connected = true;
        MediaCodecDecoderRenderer renderer = mock(MediaCodecDecoderRenderer.class);
        ReflectionHelpers.setField(owner, "decoderRenderer", renderer);
        ReflectionHelpers.setField(owner, "streamStatus", new OrbitStreamStatus(
                "局域网 · 自动", false, false, 1920, 1080, 120, 60000,
                PreferenceConfiguration.FRAME_PACING_MIN_LATENCY));
        GameMenu menu = new GameMenu(owner);
        menu.showMenu(null);
        AlertDialog list = ShadowAlertDialog.getLatestAlertDialog();
        assertEquals("本次串流 · 局域网 · 自动", list.getListView().getItemAtPosition(0));
        when(renderer.getActiveVideoFormat()).thenReturn(MoonBridge.VIDEO_FORMAT_H265);
        when(renderer.getAverageDecoderLatency()).thenReturn(7);
        shadowOf(list).clickOnItem(0);
        shadowOf(Looper.getMainLooper()).idle();
        AlertDialog details = ShadowAlertDialog.getLatestAlertDialog();
        String message = ((TextView) details.findViewById(android.R.id.message)).getText().toString();
        assertTrue(message.contains("1920 × 1080 · 120 FPS"));
        assertTrue(message.contains("HEVC"));
        assertTrue(message.contains("7 ms"));
        details.getButton(AlertDialog.BUTTON_NEUTRAL).performClick();
        shadowOf(Looper.getMainLooper()).idle();
        assertTrue(owner.toggled);
        assertFalse(menu.isMenuOpen());
    }
}
