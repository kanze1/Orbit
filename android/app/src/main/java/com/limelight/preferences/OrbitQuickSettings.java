package com.limelight.preferences;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.limelight.EditProfileActivity;
import com.limelight.OrbitArt;
import com.limelight.R;
import com.limelight.preferences.OrbitQuality.Route;
import com.limelight.preferences.OrbitQuality.Screen;
import com.limelight.preferences.OrbitQuality.Values;
import com.limelight.profiles.ProfilesManager;
import com.limelight.profiles.SettingsProfile;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;

/** Manual, LAN and direct configurations are independent drafts until Apply. */
public final class OrbitQuickSettings {
    private final Spinner resolution, fps, pacing, motion;
    private final EditText bitrate, metered;
    private final List<String> resolutions = new ArrayList<>(), rates = new ArrayList<>(), modes = new ArrayList<>();
    private final SettingsProfile profile;
    private final RadioGroup display;
    private final boolean wasAutomatic, wasVirtual;
    private final EnumMap<Route, Values> original = new EnumMap<>(Route.class);
    private final EnumMap<Route, Values> drafts = new EnumMap<>(Route.class);
    private Route editing;

    private OrbitQuickSettings(Activity activity, String host, View panel) {
        ProfilesManager profiles = ProfilesManager.getInstance();
        profile = profiles.getActive();
        SharedPreferences prefs = profiles.getOverlayingSharedPreferences(activity);
        PreferenceConfiguration base = PreferenceConfiguration.readPreferences(activity, prefs);
        Screen screen = Screen.read(activity);
        wasAutomatic = prefs.getBoolean(OrbitQuality.AUTO, false);
        for (Route route : Route.values()) {
            original.put(route, Values.read(prefs, route, screen, base));
        }
        drafts.putAll(original);

        TextView target = panel.findViewById(R.id.quick_target);
        target.setText(activity.getString(R.string.orbit_target, profile == null ? "默认配置" : profile.getName()));
        // Both routes share one desktop session. Network changes must never change its output.
        wasVirtual = base.useVirtualDisplay;
        display = panel.findViewById(R.id.quick_display);
        TextView displayHint = panel.findViewById(R.id.quick_display_hint);
        display.setOnCheckedChangeListener((group, id) -> displayHint.setText(id == R.id.quick_virtual
                ? "电脑会多出一块可移入鼠标和窗口的区域。请先在电脑端「管理设置」启用 Orbit Virtual Desktop。切换前请结束原会话。"
                : "保留当前显示布局，电脑上也能看到你的操作。切换前请结束原会话。"));
        display.check(wasVirtual ? R.id.quick_virtual : R.id.quick_shared);
        TextView codec = panel.findViewById(R.id.quick_codec);
        codec.setText(activity.getString(R.string.orbit_codec_hint, codecLabel(base.videoFormat)));
        resolution = panel.findViewById(R.id.quick_resolution);
        fps = panel.findViewById(R.id.quick_fps);
        pacing = panel.findViewById(R.id.quick_pacing);
        motion = panel.findViewById(R.id.quick_motion);
        bitrate = panel.findViewById(R.id.quick_bitrate);
        metered = panel.findViewById(R.id.quick_metered);

        String full = screen.nativeSize;
        String medium = screen.scaled(.75f);
        String half = screen.scaled(.5f);
        for (String size : Arrays.asList(full, medium, half)) addChoice(resolutions, size);
        for (String rate : activity.getResources().getStringArray(R.array.fps_values)) {
            if (base.unlockFps || Integer.parseInt(rate) <= screen.maxFps) rates.add(rate);
        }
        addChoice(rates, String.valueOf(screen.maxFps));
        modes.addAll(Arrays.asList(activity.getResources().getStringArray(R.array.video_frame_pacing_values)));
        List<String> pacingLabels = new ArrayList<>(Arrays.asList(
                activity.getResources().getStringArray(R.array.orbit_pacing_names)));
        for (Values active : original.values()) {
            addChoice(resolutions, active.size);
            addChoice(rates, active.fps);
            if (!modes.contains(active.pacing)) {
                modes.add(active.pacing);
                pacingLabels.add(active.pacing);
            }
        }
        List<String> sizes = new ArrayList<>();
        for (String size : resolutions) {
            sizes.add(size.replace("x", " × ") + (size.equals(full) ? "  原生" : ""));
        }
        List<String> frameLabels = new ArrayList<>();
        for (String rate : rates) frameLabels.add(rate + " FPS");
        choices(resolution, sizes);
        choices(fps, frameLabels);
        choices(pacing, pacingLabels);
        choices(motion, Arrays.asList(activity.getResources().getStringArray(R.array.orbit_motion_modes)));
        motion.setSelection(OrbitArt.motionMode(activity));

        SwitchMaterial automatic = panel.findViewById(R.id.quick_auto);
        RadioGroup routes = panel.findViewById(R.id.quick_routes);
        automatic.setChecked(wasAutomatic);
        routes.setVisibility(wasAutomatic ? View.VISIBLE : View.GONE);
        Route current = Route.forHost(host);
        routes.check(current == Route.DIRECT ? R.id.quick_direct : R.id.quick_lan);
        editRoute(wasAutomatic ? current : Route.MANUAL);
        automatic.setOnClickListener(v -> {
            if (!capture()) {
                automatic.setChecked(!automatic.isChecked());
                return;
            }
            routes.setVisibility(automatic.isChecked() ? View.VISIBLE : View.GONE);
            Route selected = routes.getCheckedRadioButtonId() == R.id.quick_direct ? Route.DIRECT : Route.LAN;
            editRoute(automatic.isChecked() ? selected : Route.MANUAL);
        });
        routes.setOnCheckedChangeListener((group, id) -> {
            Route selected = id == R.id.quick_direct ? Route.DIRECT : Route.LAN;
            if (selected == editing) return;
            if (capture()) editRoute(selected);
            else routes.check(editing == Route.DIRECT ? R.id.quick_direct : R.id.quick_lan);
        });

        panel.findViewById(R.id.quick_latency).setOnClickListener(v ->
                fill(new Values(medium, screen.fastRate, "latency", 24000, 12000)));
        panel.findViewById(R.id.quick_quality).setOnClickListener(v ->
                fill(new Values(full, "60", "balanced", 45000, 15000)));
        panel.findViewById(R.id.quick_economy).setOnClickListener(v ->
                fill(new Values(half, "30", "balanced", 8000, 4000)));
    }

    private static String codecLabel(PreferenceConfiguration.FormatOption format) {
        switch (format) {
            case FORCE_AV1: return " AV1";
            case FORCE_HEVC: return " HEVC";
            case FORCE_H264: return " H.264";
            default: return "自动";
        }
    }

    private static void addChoice(List<String> values, String value) {
        if (!values.contains(value)) values.add(value);
    }

    private static void choices(Spinner spinner, List<String> labels) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(spinner.getContext(),
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
    }

    private void editRoute(Route route) {
        editing = route;
        fill(drafts.get(route));
    }

    private void fill(Values values) {
        resolution.setSelection(resolutions.indexOf(values.size));
        fps.setSelection(rates.indexOf(values.fps));
        pacing.setSelection(modes.indexOf(values.pacing));
        bitrate.setText(OrbitQuality.mbps(values.kbps));
        metered.setText(OrbitQuality.mbps(values.metered));
        bitrate.setError(null);
        metered.setError(null);
    }

    static int kbps(String input, boolean allowAuto) {
        try {
            int value = new BigDecimal(input.replace(',', '.')).movePointRight(3).intValueExact();
            if (allowAuto && value == 0) return 0;
            return value >= 500 && value <= 300000 ? value : -1;
        } catch (NumberFormatException | ArithmeticException invalid) {
            return -1;
        }
    }

    private boolean capture() {
        int normal = kbps(bitrate.getText().toString(), false);
        int limited = kbps(metered.getText().toString(), true);
        if (normal < 0 || limited < 0) {
            EditText field = normal < 0 ? bitrate : metered;
            field.requestFocus();
            field.setError(normal < 0 ? "请输入 0.5 至 300 Mbps" : "请输入 0 或 0.5 至 300 Mbps");
            return false;
        }

        drafts.put(editing, new Values(resolutions.get(resolution.getSelectedItemPosition()),
                rates.get(fps.getSelectedItemPosition()), modes.get(pacing.getSelectedItemPosition()),
                normal, limited));
        return true;
    }

    private boolean apply(Context context) {
        if (!capture()) return false;
        boolean automatic = editing != Route.MANUAL;
        boolean virtual = display.getCheckedRadioButtonId() == R.id.quick_virtual;
        OrbitQuality.edit(context, profile, editor -> {
            if (virtual != wasVirtual) editor.putBoolean(PreferenceConfiguration.USE_VIRTUAL_DISPLAY_PREF_STRING, virtual);
            if (automatic != wasAutomatic) editor.putBoolean(OrbitQuality.AUTO, automatic);
            if (automatic) {
                drafts.get(Route.LAN).writeChanges(editor, Route.LAN, original.get(Route.LAN));
                drafts.get(Route.DIRECT).writeChanges(editor, Route.DIRECT, original.get(Route.DIRECT));
            } else {
                drafts.get(Route.MANUAL).writeChanges(editor, Route.MANUAL, original.get(Route.MANUAL));
            }
        });
        int selected = motion.getSelectedItemPosition();
        if (selected != OrbitArt.motionMode(context)) OrbitArt.setMotionMode(context, selected);
        return true;
    }

    public static AlertDialog show(Activity activity, String host, Runnable refresh) {
        View panel = activity.getLayoutInflater().inflate(R.layout.orbit_quick, null);
        OrbitQuickSettings controls = new OrbitQuickSettings(activity, host, panel);
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(panel)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用", null)
                .setNeutralButton("完整设置", (d, which) -> {
                    Intent intent = controls.profile == null ? new Intent(activity, StreamSettings.class)
                            : new Intent(activity, EditProfileActivity.class)
                                    .putExtra("profileUuid", controls.profile.getUuid().toString());
                    activity.startActivity(intent);
                })
                .show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!controls.apply(activity)) return;
            dialog.dismiss();
            refresh.run();
        });
        return dialog;
    }
}
