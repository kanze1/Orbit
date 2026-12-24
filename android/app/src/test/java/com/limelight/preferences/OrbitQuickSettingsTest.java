package com.limelight.preferences;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.preference.PreferenceManager;

import com.limelight.OrbitArt;
import com.limelight.OrbitVpnService;
import com.limelight.PcView;
import com.limelight.R;
import com.limelight.profiles.ProfilesManager;
import com.limelight.profiles.SettingsProfile;
import com.limelight.shadows.ShadowGameManager;
import com.limelight.shadows.ShadowMoonBridge;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.UUID;

import static com.limelight.preferences.PreferenceConfiguration.*;
import static org.junit.Assert.*;

@Config(sdk = 33, shadows = {ShadowMoonBridge.class, ShadowGameManager.class})
@RunWith(RobolectricTestRunner.class)
public class OrbitQuickSettingsTest {
    @Test public void firstLaunchSharesScreenAndLaterLaunchesRespectAnExplicitOptIn() {
        Activity activity = Robolectric.buildActivity(Activity.class).create().get();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        prefs.edit().clear().apply();
        migrateOrbitDefaults(activity);
        initializeOrbitDefaults(activity);
        assertFalse(readPreferences(activity).useVirtualDisplay);
        assertTrue(prefs.contains(RESOLUTION_PREF_STRING));
        prefs.edit().putBoolean(USE_VIRTUAL_DISPLAY_PREF_STRING, true).remove(RESOLUTION_PREF_STRING).apply();
        migrateOrbitDefaults(activity);
        initializeOrbitDefaults(activity);
        assertTrue(readPreferences(activity).useVirtualDisplay);
        assertFalse(prefs.contains(RESOLUTION_PREF_STRING));
    }

    @Test public void upgradeBeforeLauncherOnlyMigratesTheOrbitBaseOnce() {
        Context context = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().putBoolean("orbit_initialized", true)
                .putBoolean(USE_VIRTUAL_DISPLAY_PREF_STRING, true)
                .putString(RESOLUTION_PREF_STRING, "1920x1080")
                .putInt(BITRATE_PREF_STRING, 38000).putBoolean(OrbitQuality.AUTO, true).apply();
        ProfilesManager manager = ProfilesManager.getInstance();
        SettingsProfile profile = new SettingsProfile(UUID.randomUUID(), "Tablet", 0, 0, new HashMap<>());
        profile.getOptions().put(USE_VIRTUAL_DISPLAY_PREF_STRING, true);
        manager.add(profile);
        manager.setActive(profile.getUuid());
        try {
            migrateOrbitDefaults(context);
            assertFalse(prefs.getBoolean(USE_VIRTUAL_DISPLAY_PREF_STRING, true));
            assertTrue(readPreferences(context).useVirtualDisplay);
            assertEquals("1920x1080", prefs.getString(RESOLUTION_PREF_STRING, ""));
            assertEquals(38000, prefs.getInt(BITRATE_PREF_STRING, 0));
            assertTrue(prefs.getBoolean(OrbitQuality.AUTO, false));
        } finally {
            manager.delete(profile.getUuid());
        }
        assertFalse(readPreferences(context).useVirtualDisplay);
        prefs.edit().putBoolean(USE_VIRTUAL_DISPLAY_PREF_STRING, true).apply();
        migrateOrbitDefaults(context);
        assertTrue(readPreferences(context).useVirtualDisplay);
    }

    @Test public void migrationKeepsNonOrbitPreferencesIntact() {
        Context context = RuntimeEnvironment.getApplication();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().clear().putBoolean(USE_VIRTUAL_DISPLAY_PREF_STRING, true).apply();
        migrateOrbitDefaults(context);
        assertTrue(prefs.getBoolean(USE_VIRTUAL_DISPLAY_PREF_STRING, false));
    }

    @Test public void displayChoiceIsSharedAcrossQualityRoutesAndOnlyAppliedOnSave() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        AlertDialog dialog = OrbitQuickSettings.show(activity, null, () -> {});
        assertTrue(((RadioButton) dialog.findViewById(R.id.quick_shared)).isChecked());
        TextView hint = dialog.findViewById(R.id.quick_display_hint);
        assertTrue(hint.getText().toString().contains("电脑上也能看到"));
        dialog.findViewById(R.id.quick_virtual).performClick();
        assertTrue(hint.getText().toString().contains("管理设置 → 桌面与虚拟屏"));
        assertTrue(hint.getText().toString().contains("添加临时虚拟桌面"));
        dialog.findViewById(R.id.quick_auto).performClick();
        dialog.findViewById(R.id.quick_direct).performClick();
        assertFalse(readPreferences(activity).useVirtualDisplay);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(OrbitQuality.resolve(activity, OrbitVpnService.HOST).config.useVirtualDisplay);
        assertTrue(OrbitQuality.resolve(activity, "192.168.20.5").config.useVirtualDisplay);
        dialog = OrbitQuickSettings.show(activity, OrbitVpnService.HOST, () -> {});
        assertTrue(((RadioButton) dialog.findViewById(R.id.quick_virtual)).isChecked());
        dialog.findViewById(R.id.quick_shared).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertFalse(readPreferences(activity).useVirtualDisplay);
    }

    @Test public void scalingKeepsEvenDimensionsAndRateValidationDoesNotRound() {
        OrbitQuality.Screen screen = new OrbitQuality.Screen(2136, 3200, 120);
        assertEquals("3200x2136", screen.nativeSize);
        assertEquals("2400x1602", screen.scaled(.75f));
        assertEquals("1600x1068", screen.scaled(.5f));
        assertEquals(0, OrbitQuickSettings.kbps("0", true));
        assertEquals(500, OrbitQuickSettings.kbps("0,5", false));
        assertEquals(12345, OrbitQuickSettings.kbps("12.345", false));
        assertEquals(300000, OrbitQuickSettings.kbps("300", false));
        for (String invalid : new String[]{"", "0", "0.499", "300.001", "2.0013", "9..2", "999999999"}) {
            assertEquals(-1, OrbitQuickSettings.kbps(invalid, false));
        }
    }

    @Test public void cancelAndInvalidInputLeaveBaseAlone() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        SharedPreferences base = PreferenceManager.getDefaultSharedPreferences(activity);
        base.edit().putInt(BITRATE_PREF_STRING, 27000).apply();
        AlertDialog dialog = OrbitQuickSettings.show(activity, null, () -> fail("No changes should be applied"));
        assertEquals("取消", dialog.getButton(AlertDialog.BUTTON_NEGATIVE).getText().toString());
        dialog.findViewById(R.id.quick_virtual).performClick();
        dialog.findViewById(R.id.quick_quality).performClick();
        ((EditText) dialog.findViewById(R.id.quick_bitrate)).setText("");
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(dialog.isShowing());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertEquals(27000, base.getInt(BITRATE_PREF_STRING, 0));
        assertFalse(readPreferences(activity).useVirtualDisplay);
    }

    @Test public void applyOnlyChangesSelectedProfileAndDeviceMotion() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        SharedPreferences base = PreferenceManager.getDefaultSharedPreferences(activity);
        base.edit().putInt(BITRATE_PREF_STRING, 27000).putString(FPS_PREF_STRING, "60").apply();
        ProfilesManager manager = ProfilesManager.getInstance();
        SettingsProfile profile = new SettingsProfile(UUID.randomUUID(), "Tablet", 0, 0, new HashMap<>());
        profile.getOptions().put("user-option", true);
        manager.add(profile);
        manager.setActive(profile.getUuid());
        try {
            AlertDialog dialog = OrbitQuickSettings.show(activity, null, () -> {});
            dialog.findViewById(R.id.quick_virtual).performClick();
            dialog.findViewById(R.id.quick_economy).performClick();
            ((Spinner) dialog.findViewById(R.id.quick_touch)).setSelection(OrbitMouseMode.GAMING);
            ((Spinner) dialog.findViewById(R.id.quick_motion)).setSelection(OrbitArt.STATIC);
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertFalse(dialog.isShowing());
            PreferenceConfiguration result = readPreferences(activity);
            assertTrue(result.useVirtualDisplay);
            assertFalse(base.getBoolean(USE_VIRTUAL_DISPLAY_PREF_STRING, false));
            assertEquals(8000, result.bitrate);
            assertEquals(4000, result.meteredBitrate);
            assertEquals(30f, result.fps, 0f);
            assertEquals(FRAME_PACING_BALANCED, result.framePacing);
            assertEquals(OrbitArt.STATIC, OrbitArt.motionMode(activity));
            assertTrue(result.touchscreenTrackpad);
            assertEquals("3", profile.getOptions().get(OrbitMouseMode.KEY));
            assertEquals(OrbitMouseMode.TOUCH, OrbitMouseMode.read(base));
            assertEquals(true, profile.getOptions().get("user-option"));
            assertEquals(27000, base.getInt(BITRATE_PREF_STRING, 0));
            assertEquals("60", base.getString(FPS_PREF_STRING, ""));
        } finally {
            manager.delete(profile.getUuid());
        }
    }

    @Test public void recommendationAndControlsRemainDraftsUntilApply() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        SharedPreferences base = PreferenceManager.getDefaultSharedPreferences(activity);
        base.edit().putInt(BITRATE_PREF_STRING, 27000).putBoolean(OrbitQuality.AUTO, false)
                .putBoolean("checkbox_enable_joyconfix", true).apply();
        assertTrue(readPreferences(activity).enableJoyConFix);
        AlertDialog dialog = OrbitQuickSettings.show(activity, null, () -> {});
        assertTrue(((TextView) dialog.findViewById(R.id.quick_reason)).getText().toString().contains("未测速"));
        dialog.findViewById(R.id.quick_recommend).performClick();
        assertNotEquals("27", ((EditText) dialog.findViewById(R.id.quick_bitrate)).getText().toString());
        dialog.findViewById(R.id.quick_gestures).performClick();
        dialog.findViewById(R.id.quick_bar).performClick();
        dialog.findViewById(R.id.quick_back).performClick();
        assertFalse(dialog.findViewById(R.id.quick_floating).isEnabled());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertFalse(base.getBoolean(com.limelight.OrbitInputBar.SHOW_ON_CONNECT, false));
        PreferenceConfiguration unchanged = readPreferences(activity);
        assertEquals(27000, unchanged.bitrate);
        assertTrue(unchanged.enableBackMenu);
        assertFalse(unchanged.enableMultiTouchGestures);

        dialog = OrbitQuickSettings.show(activity, null, () -> {});
        dialog.findViewById(R.id.quick_gestures).performClick();
        dialog.findViewById(R.id.quick_bar).performClick();
        dialog.findViewById(R.id.quick_floating).performClick();
        dialog.findViewById(R.id.quick_recommend).performClick();
        int chosen = OrbitQuickSettings.kbps(((EditText) dialog.findViewById(R.id.quick_bitrate))
                .getText().toString(), false);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        PreferenceConfiguration applied = readPreferences(activity);
        assertEquals(chosen, applied.bitrate);
        assertTrue(base.getBoolean(com.limelight.OrbitInputBar.SHOW_ON_CONNECT, false));
        assertTrue(applied.enableFloatingButton);
        assertTrue(applied.enableMultiTouchGestures);
    }

    @Test public void applyPersistsEditedDraftsEvenWhenAnotherRouteIsSelected() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        AlertDialog dialog = OrbitQuickSettings.show(activity, null, () -> {});
        EditText field = dialog.findViewById(R.id.quick_bitrate);
        field.setText("31");
        dialog.findViewById(R.id.quick_auto).performClick();
        field.setText("45");
        dialog.findViewById(R.id.quick_manual).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals(31000, prefs.getInt(BITRATE_PREF_STRING, -1));
        assertEquals(45000, prefs.getInt(OrbitQuality.Route.LAN.prefix + BITRATE_PREF_STRING, -1));
        assertFalse(prefs.getBoolean(OrbitQuality.AUTO, false));
    }

    @Test @Config(qualifiers = "w960dp-h720dp")
    public void wideNavigationAndNarrowScrollShareDraftsAndValidation() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        AlertDialog dialog = OrbitQuickSettings.show(activity, null, () -> {});
        float density = activity.getResources().getDisplayMetrics().density;
        View body = dialog.findViewById(R.id.quick_body);
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                dialog.getWindow().getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST);
        body.layout(0, 0, Math.round(800 * density), Math.round(480 * density));
        assertEquals(View.VISIBLE, dialog.findViewById(R.id.quick_sections).getVisibility());
        dialog.findViewById(R.id.quick_nav_quality).performClick();
        EditText field = dialog.findViewById(R.id.quick_bitrate);
        field.requestFocus();
        body.layout(0, 0, Math.round(800 * density), Math.round(200 * density));
        assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT,
                dialog.findViewById(R.id.quick_scroll).getLayoutParams().height);
        assertEquals(View.VISIBLE, dialog.findViewById(R.id.quick_quality_page).getVisibility());
        body.layout(0, 0, Math.round(800 * density), Math.round(480 * density));
        assertEquals(Math.round(480 * density), dialog.findViewById(R.id.quick_scroll).getLayoutParams().height);
        field.setText("");
        dialog.findViewById(R.id.quick_nav_input).performClick();
        assertEquals(View.GONE, dialog.findViewById(R.id.quick_quality_page).getVisibility());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(dialog.isShowing());
        assertEquals(View.VISIBLE, dialog.findViewById(R.id.quick_quality_page).getVisibility());
        assertNotNull(field.getError());
        field.setText("14");
        body.layout(0, 0, Math.round(360 * density), Math.round(440 * density));
        assertEquals(View.GONE, dialog.findViewById(R.id.quick_sections).getVisibility());
        assertEquals(View.VISIBLE, dialog.findViewById(R.id.quick_input_page).getVisibility());
        assertEquals(View.VISIBLE, dialog.findViewById(R.id.quick_display_page).getVisibility());
        assertEquals("14", field.getText().toString());
        dialog.dismiss();
    }

    @Test public void manualMeteredAndRouteSelectionsUseOneLaunchBudget() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        SharedPreferences base = PreferenceManager.getDefaultSharedPreferences(activity);
        base.edit().putInt(BITRATE_PREF_STRING, 30000).putInt(METERED_BITRATE_PREF_STRING, 0)
                .putString(FRAME_PACING_PREF_STRING, "warp2").apply();
        OrbitQuality.Screen screen = new OrbitQuality.Screen(3200, 2136, 144);
        String direct = OrbitVpnService.HOST;
        OrbitQuality manual = new OrbitQuality(base, readPreferences(activity), screen, direct, new OrbitQuality.Link(OrbitQuality.Transport.WIFI, true));
        assertEquals(7500, manual.config.bitrate);
        assertEquals("7.5", manual.targetMbps());
        assertTrue(manual.label().contains("计费网络"));
        assertEquals(4, manual.config.framePacingWarpFactor);
        base.edit().putBoolean(OrbitQuality.AUTO, true).apply();
        OrbitQuality lan = new OrbitQuality(base, readPreferences(activity), screen, "192.168.20.5", new OrbitQuality.Link(OrbitQuality.Transport.WIFI, false));
        assertEquals(60000, lan.config.bitrate);
        assertEquals(3200, lan.config.width);
        assertEquals(2136, lan.config.height);
        assertEquals(120f, lan.config.fps, 0f);
        assertEquals(0, lan.config.framePacingWarpFactor);
        assertEquals("90", new OrbitQuality.Screen(3200, 2136, 90).fastRate);
        assertEquals("60", new OrbitQuality.Screen(3200, 2136, 60).fastRate);
        OrbitQuality remote = new OrbitQuality(base, readPreferences(activity), screen, direct, new OrbitQuality.Link(OrbitQuality.Transport.WIFI, false));
        assertEquals(25000, remote.config.bitrate);
        assertEquals(60f, remote.config.fps, 0f);
        assertEquals(FRAME_PACING_BALANCED, remote.config.framePacing);
        assertEquals("balanced", remote.config.getSelectedFramePacingName());
        assertEquals(manual.config.videoFormat, remote.config.videoFormat);
        assertEquals(30000, readPreferences(activity).bitrate);
    }

    @Test public void routeDraftsAreIndependentAndManualValuesSurviveToggling() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        SharedPreferences base = PreferenceManager.getDefaultSharedPreferences(activity);
        base.edit().putInt(BITRATE_PREF_STRING, 27000).apply();
        AlertDialog dialog = OrbitQuickSettings.show(activity, null, () -> {});
        dialog.findViewById(R.id.quick_auto).performClick();
        EditText kbps = dialog.findViewById(R.id.quick_bitrate);
        assertEquals("60", kbps.getText().toString());
        kbps.setText("48");
        dialog.findViewById(R.id.quick_direct).performClick();
        assertEquals("25", kbps.getText().toString());
        kbps.setText("26");
        ((EditText) dialog.findViewById(R.id.quick_metered)).setText("9.5");
        dialog.findViewById(R.id.quick_lan).performClick();
        assertEquals("48", kbps.getText().toString());
        assertFalse(base.getBoolean(OrbitQuality.AUTO, false));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        OrbitQuality.Screen screen = OrbitQuality.Screen.read(activity);
        assertEquals(48000, new OrbitQuality(base, readPreferences(activity), screen, "192.168.20.5", new OrbitQuality.Link(OrbitQuality.Transport.WIFI, false)).config.bitrate);
        assertEquals(9500, new OrbitQuality(base, readPreferences(activity), screen, OrbitVpnService.HOST, new OrbitQuality.Link(OrbitQuality.Transport.WIFI, true)).config.bitrate);
        dialog = OrbitQuickSettings.show(activity, OrbitVpnService.HOST, () -> {});
        assertEquals("26", ((EditText) dialog.findViewById(R.id.quick_bitrate)).getText().toString());
        dialog.findViewById(R.id.quick_manual).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertFalse(base.getBoolean(OrbitQuality.AUTO, true));
        assertEquals(27000, readPreferences(activity).bitrate);
    }

    @Test public void smartModeRequiresApplyAndNeverOverwritesSavedPlans() {
        PcView activity = Robolectric.buildActivity(PcView.class).create().get();
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(activity);
        String direct = OrbitQuality.Route.DIRECT.prefix + BITRATE_PREF_STRING;
        prefs.edit().putInt(BITRATE_PREF_STRING, 31000).putInt(direct, 21000).apply();
        AlertDialog dialog = OrbitQuickSettings.show(activity, null, () -> {});
        TextView saved = dialog.findViewById(R.id.quick_saved);
        String before = saved.getText().toString();
        assertTrue(before.contains("手动"));
        dialog.findViewById(R.id.quick_match).performClick();
        assertEquals(View.GONE, dialog.findViewById(R.id.quick_editor).getVisibility());
        assertEquals(before, saved.getText().toString());
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        assertEquals(OrbitQuality.Mode.MANUAL, OrbitQuality.Mode.read(prefs));
        dialog = OrbitQuickSettings.show(activity, null, () -> {});
        dialog.findViewById(R.id.quick_match).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals(OrbitQuality.Mode.SMART, OrbitQuality.Mode.read(prefs));
        assertTrue(OrbitQuality.resolve(activity, null).awaitingRoute());
        dialog = OrbitQuickSettings.show(activity, null, () -> {});
        assertTrue(((TextView)dialog.findViewById(R.id.quick_saved)).getText().toString().contains("连接时确定"));
        assertTrue(((RadioButton)dialog.findViewById(R.id.quick_match)).isChecked());
        dialog.findViewById(R.id.quick_auto).performClick();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals(OrbitQuality.Mode.ROUTES, OrbitQuality.Mode.read(prefs));
        assertEquals(31000, prefs.getInt(BITRATE_PREF_STRING, 0));
        assertEquals(21000, prefs.getInt(direct, 0));
    }
}
