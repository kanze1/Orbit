package com.limelight;

import android.content.Context;
import android.os.PowerManager;
import android.provider.Settings;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class OrbitMotionPolicyTest {
    @Test public void temporarySuppressionNeverOverwritesDeviceMotionChoice() {
        Context context = ApplicationProvider.getApplicationContext();
        PowerManager power = context.getSystemService(PowerManager.class);
        OrbitArt.setMotionMode(context, OrbitArt.ECO);
        assertEquals(30, OrbitArt.requestedFps(context, true));
        assertEquals(0, OrbitArt.requestedFps(context, false));
        shadowOf(power).setIsPowerSaveMode(true);
        assertEquals(0, OrbitArt.requestedFps(context, true));
        shadowOf(power).setIsPowerSaveMode(false);
        assertEquals(30, OrbitArt.requestedFps(context, true));
        Settings.Global.putFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 0);
        assertEquals(0, OrbitArt.requestedFps(context, true));
        assertEquals(OrbitArt.ECO, OrbitArt.motionMode(context));
        Settings.Global.putFloat(context.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1);
        OrbitArt.setMotionMode(context, OrbitArt.SMOOTH);
        assertEquals(60, OrbitArt.requestedFps(context, true));
        OrbitArt.setMotionMode(context, OrbitArt.STATIC);
        assertEquals(0, OrbitArt.requestedFps(context, true));
    }
}
