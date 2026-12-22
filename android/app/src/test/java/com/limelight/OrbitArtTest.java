package com.limelight;

import android.content.Context;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class OrbitArtTest {
    @Test public void homeMotionPersistsAndRejectsUnknownModes() {
        Context context = ApplicationProvider.getApplicationContext();
        assertEquals(OrbitArt.SMOOTH, OrbitArt.motionMode(context));
        OrbitArt.setMotionMode(context, OrbitArt.ECO);
        assertEquals(OrbitArt.ECO, OrbitArt.motionMode(context));
        OrbitArt.setMotionMode(context, OrbitArt.STATIC);
        assertThrows(IllegalArgumentException.class, () -> OrbitArt.setMotionMode(context, -1));
        assertEquals(OrbitArt.STATIC, OrbitArt.motionMode(context));
    }

    @Test public void motionPacingUsesWholeDisplayPeriods() {
        for (int hz : new int[]{60, 90, 120, 144}) {
            checkPeriod(hz, 30, hz == 144 ? 5 : hz / 30);
            checkPeriod(hz, 60, hz == 60 ? 1 : 2);
        }
    }

    private static void checkPeriod(int hz, int fps, int vsyncs) {
        double threshold = OrbitArt.frameThreshold(hz, fps);
        assertTrue((vsyncs - 1d) / hz < threshold);
        assertTrue((long) vsyncs * 1_000_000_000L / hz * 1e-9 >= threshold);
    }
}
