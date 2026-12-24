package com.limelight.preferences;

import android.app.Activity;
import android.content.SharedPreferences;
import android.net.NetworkCapabilities;

import androidx.preference.PreferenceManager;

import com.limelight.profiles.ProfilesManager;
import com.limelight.profiles.SettingsProfile;
import com.limelight.shadows.ShadowGameManager;
import com.limelight.shadows.ShadowMoonBridge;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static com.limelight.preferences.OrbitQuality.*;
import static com.limelight.preferences.OrbitQuality.Route.*;
import static com.limelight.preferences.OrbitQuality.Transport.*;
import static com.limelight.preferences.PreferenceConfiguration.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = {ShadowMoonBridge.class, ShadowGameManager.class})
public class OrbitRecommendationTest {
    private final Screen tablet = new Screen(2136, 3200, 144);

    @Test public void onlyConfirmedLocalUnmeteredPathsSuggestNativeHighRefresh() {
        for (Transport transport : new Transport[]{WIFI, ETHERNET}) {
            Values values = suggest(MANUAL, tablet, LAN, transport, false, false).values;
            assertEquals("3200x2136", values.size);
            assertEquals("120", values.fps);
            assertEquals("latency", values.pacing);
            assertEquals(60000, values.kbps);
        }
        assertEquals("60", suggest(LAN, tablet, LAN, UNKNOWN, false, false).values.fps);
        assertEquals("60", suggest(LAN, tablet, null, WIFI, false, false).values.fps);
        Recommendation other = suggest(LAN, tablet, DIRECT, WIFI, false, false);
        assertTrue(other.reason.contains("不同"));
        assertEquals("60", other.values.fps);
        assertEquals("50", suggest(LAN, new Screen(1366, 768, 50), LAN, WIFI, false, false).values.fps);
    }

    @Test public void directAndMeteredBudgetsScaleWithPixelCountAndPreserveAspect() {
        Recommendation direct = suggest(DIRECT, tablet, DIRECT, WIFI, false, true);
        assertEquals("2400x1602", direct.values.size);
        assertEquals("60", direct.values.fps);
        assertEquals("balanced", direct.values.pacing);
        assertEquals(25000, direct.values.kbps);
        assertFalse(direct.metered);
        Recommendation metered = suggest(LAN, tablet, LAN, WIFI, true, false);
        assertTrue(metered.metered);
        assertEquals(10000, metered.values.metered);
        assertEquals("1600x1068", metered.values.size);
        assertEquals("1600x1068", suggest(MANUAL, tablet, DIRECT, MOBILE, false, false).values.size);
        Values small = suggest(MANUAL, new Screen(1280, 720, 60), DIRECT, MOBILE, true, false).values;
        assertEquals("1280x720", small.size);
        assertEquals(10000, small.kbps);
    }

    @Test public void vpnWithoutUnderlyingTransportDoesNotImplyWifi() {
        assertEquals(UNKNOWN, Transport.from(null));
        NetworkCapabilities vpn = org.mockito.Mockito.mock(NetworkCapabilities.class);
        org.mockito.Mockito.when(vpn.hasTransport(NetworkCapabilities.TRANSPORT_VPN)).thenReturn(true);
        assertEquals(UNKNOWN, Transport.from(vpn));
        org.mockito.Mockito.when(vpn.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)).thenReturn(true);
        assertEquals(MOBILE, Transport.from(vpn));
    }

    @Test public void previewNeverAppliesAndActiveEditsDoNotLeakIntoDefaults() {
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        prefs.edit().putInt(BITRATE_PREF_STRING, 27500).putBoolean(AUTO, false).apply();
        PreferenceConfiguration config = readPreferences(activity);
        Map<String, ?> before = prefs.getAll();
        recommend(activity, MANUAL, tablet, config, LAN);
        assertEquals(27500, config.bitrate);
        assertEquals(before, prefs.getAll());
        ProfilesManager manager = ProfilesManager.getInstance();
        SettingsProfile profile = new SettingsProfile(UUID.randomUUID(), "Pad", 0, 0, new HashMap<>());
        profile.getOptions().put("kept", true);
        manager.add(profile);
        manager.setActive(profile.getUuid());
        try {
            editActive(activity, editor -> editor.putBoolean("mouse", true));
            assertEquals(true, profile.getOptions().get("mouse"));
            assertEquals(true, profile.getOptions().get("kept"));
            assertEquals(before, prefs.getAll());
        } finally {
            manager.delete(profile.getUuid());
        }
        editActive(activity, editor -> editor.putBoolean("mouse", true));
        assertTrue(prefs.getBoolean("mouse", false));
    }
}
