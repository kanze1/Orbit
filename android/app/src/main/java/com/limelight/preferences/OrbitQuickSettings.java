package com.limelight.preferences;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.limelight.EditProfileActivity;
import com.limelight.OrbitArt;
import com.limelight.OrbitInputBar;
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
import java.util.HashMap;
import java.util.List;

/** Manual, LAN and direct configurations are independent drafts until Apply. */
public final class OrbitQuickSettings {
    private final Activity activity;
    private final View panel;
    private final Screen screen;
    private final PreferenceConfiguration base;
    private final Route previewRoute;
    private final RadioGroup sections;
    private final Spinner resolution, fps, pacing, motion, touch;
    private final SwitchMaterial gestures, back, floating, bar;
    private final boolean wasBar;
    private final int wasTouch;
    private final EditText bitrate, metered;
    private final List<String> resolutions = new ArrayList<>(), rates = new ArrayList<>(), modes = new ArrayList<>();
    private final SettingsProfile profile;
    private final RadioGroup display;
    private final boolean wasAutomatic, wasVirtual;
    private final EnumMap<Route, Values> original = new EnumMap<>(Route.class);
    private final EnumMap<Route, Values> drafts = new EnumMap<>(Route.class);
    private Route editing;

    private OrbitQuickSettings(Activity activity, String host, View panel) {
        this.activity = activity;
        this.panel = panel;
        previewRoute = host == null ? null : Route.forHost(host);
        sections = panel.findViewById(R.id.quick_sections);
        sections.check(R.id.quick_nav_display);
        sections.setOnCheckedChangeListener((group, id) -> {
            showSection();
            if (OrbitArt.requestedFps(activity, true) == 0) return;
            View section = panel.findViewById(id == R.id.quick_nav_input ? R.id.quick_input_page
                    : id == R.id.quick_nav_quality ? R.id.quick_quality_page : R.id.quick_display_page);
            section.animate().cancel();
            section.setAlpha(.5f);
            section.animate().alpha(1f)
                    .setDuration(activity.getResources().getInteger(android.R.integer.config_shortAnimTime)).start();
        });
        ProfilesManager profiles = ProfilesManager.getInstance();
        profile = profiles.getActive();
        SharedPreferences prefs = profiles.getOverlayingSharedPreferences(activity);
        base = PreferenceConfiguration.readPreferences(activity, prefs);
        screen = Screen.read(activity);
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
        display.setOnCheckedChangeListener((group, id) -> {
            base.useVirtualDisplay = id == R.id.quick_virtual;
            displayHint.setText(base.useVirtualDisplay
                    ? "电脑会多出一块可移入鼠标和窗口的区域。请先在电脑端「管理设置 → 桌面与虚拟屏」添加临时虚拟桌面。切换前请结束原会话。"
                    : "保留当前显示布局，电脑上也能看到你的操作。切换前请结束原会话。");
            if (editing != null) previewRecommendation();
        });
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
        touch = panel.findViewById(R.id.quick_touch);
        wasTouch = OrbitMouseMode.read(prefs);
        List<String> labels = new ArrayList<>();
        for (String mode : activity.getResources().getStringArray(R.array.mouse_mode_values)) {
            labels.add(OrbitMouseMode.shortLabel(Integer.parseInt(mode)));
        }
        choices(touch, labels);
        touch.setSelection(wasTouch);
        gestures = panel.findViewById(R.id.quick_gestures);
        back = panel.findViewById(R.id.quick_back);
        floating = panel.findViewById(R.id.quick_floating);
        gestures.setChecked(base.enableMultiTouchGestures);
        back.setChecked(base.enableBackMenu);
        floating.setChecked(base.enableFloatingButton);
        bar = panel.findViewById(R.id.quick_bar);
        wasBar = prefs.getBoolean(OrbitInputBar.SHOW_ON_CONNECT, false);
        bar.setChecked(wasBar);
        panel.findViewById(R.id.quick_try_bar).setOnClickListener(
                v -> OrbitInputBar.preview(activity, touch.getSelectedItemPosition()));
        touch.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                describeInput();
            }
            @Override public void onNothingSelected(AdapterView<?> parent) {}
        });
        gestures.setOnCheckedChangeListener((v, checked) -> describeInput());
        back.setOnCheckedChangeListener((v, checked) -> describeInput());
        describeInput();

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
                fill(new Values(full, screen.standardRate(), "balanced", 45000, 15000)));
        panel.findViewById(R.id.quick_economy).setOnClickListener(v ->
                fill(new Values(half, "30", "balanced", 8000, 4000)));
    }

    private void describeInput() {
        int mode = touch.getSelectedItemPosition();
        gestures.setVisibility(mode == OrbitMouseMode.TOUCH ? View.VISIBLE : View.GONE);
        floating.setEnabled(back.isChecked());
        TextView hint = panel.findViewById(R.id.quick_gesture_hint);
        String text;
        if (mode == OrbitMouseMode.OFF) text = "触摸已关闭。请使用外接键鼠，或通过串流菜单切换模式。";
        else if (mode == OrbitMouseMode.TOUCH && !gestures.isChecked()) text = "多指操作交给电脑处理。开启后可用三指和四指轻点呼出键盘。";
        else text = "三指轻点切换系统软键盘，四指轻点切换虚拟全键盘。"
                + (back.isChecked() ? "五指轻点打开串流菜单。" : "");
        if (mode == OrbitMouseMode.TRACKPAD) text = "单指移动指针，轻点左键，双指轻点右键、滑动滚动，双击后拖动窗口。" + text;
        if (mode == OrbitMouseMode.POINT) text = "点按左键，长按右键，按住移动可拖动。" + text;
        if (mode == OrbitMouseMode.GAMING) text = "长按后拖动可移动窗口。" + text;
        if (mode == OrbitMouseMode.SWAPPED) text = "单点指向鼠标，左右键互换。" + text;
        hint.setText(text);
    }

    private void showSection() {
        boolean wide = sections.getVisibility() == View.VISIBLE;
        int id = sections.getCheckedRadioButtonId();
        panel.findViewById(R.id.quick_display_page).setVisibility(!wide || id == R.id.quick_nav_display ? View.VISIBLE : View.GONE);
        panel.findViewById(R.id.quick_quality_page).setVisibility(!wide || id == R.id.quick_nav_quality ? View.VISIBLE : View.GONE);
        panel.findViewById(R.id.quick_input_page).setVisibility(!wide || id == R.id.quick_nav_input ? View.VISIBLE : View.GONE);
        panel.findViewById(R.id.quick_scroll).scrollTo(0, 0);
    }

    private void layout(Window window) {
        float density = activity.getResources().getDisplayMetrics().density;
        int width = activity.getResources().getConfiguration().screenWidthDp;
        window.setLayout(Math.round(Math.min(width, 900) * density), ViewGroup.LayoutParams.WRAP_CONTENT);
        ScrollView scroll = panel.findViewById(R.id.quick_scroll);
        // Use available dialog width, including in split screen. Only reflow at the breakpoint.
        View body = panel.findViewById(R.id.quick_body);
        body.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            boolean wide = right - left >= 660 * density && activity.getResources().getConfiguration().screenHeightDp >= 440;
            if (wide == (sections.getVisibility() == View.VISIBLE)) return;
            sections.setVisibility(wide ? View.VISIBLE : View.GONE);
            ViewGroup.LayoutParams params = scroll.getLayoutParams();
            params.height = wide ? Math.round(Math.min(480,
                    activity.getResources().getConfiguration().screenHeightDp - 216) * density)
                    : ViewGroup.LayoutParams.WRAP_CONTENT;
            scroll.setLayoutParams(params);
            showSection();
        });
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
        TextView hint = panel.findViewById(R.id.quick_route_hint);
        hint.setText(route == Route.MANUAL ? "手动方案用于所有连接。自动切换时会保留这份设置。"
                : "正在编辑" + route.label + "方案。连接时自动选档，高级设置中的手动画质不生效。");
        previewRecommendation();
    }

    private void previewRecommendation() {
        OrbitQuality.Recommendation recommendation =
                OrbitQuality.recommend(activity, editing, screen, base, previewRoute);
        Values values = recommendation.values;
        TextView preview = panel.findViewById(R.id.quick_preview);
        TextView reason = panel.findViewById(R.id.quick_reason);
        preview.setText(activity.getString(R.string.orbit_recommend_summary,
                values.size.replace("x", " × "), values.fps, OrbitQuality.mbps(values.kbps),
                OrbitQuality.mbps(values.metered), "latency".equals(values.pacing) ? "延迟优先" : "均衡"));
        reason.setText(recommendation.reason + " 未测速，仅供参考。");
        panel.findViewById(R.id.quick_recommend).setOnClickListener(v -> {
            fill(values);
            v.announceForAccessibility("已填入当前方案，点应用保存");
        });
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
            sections.check(R.id.quick_nav_quality);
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

    private void writeChanges(SharedPreferences.Editor editor) {
        boolean automatic = editing != Route.MANUAL;
        boolean virtual = display.getCheckedRadioButtonId() == R.id.quick_virtual;
        if (virtual != wasVirtual) editor.putBoolean(PreferenceConfiguration.USE_VIRTUAL_DISPLAY_PREF_STRING, virtual);
        if (automatic != wasAutomatic) editor.putBoolean(OrbitQuality.AUTO, automatic);
        for (Route route : Route.values()) drafts.get(route).writeChanges(editor, route, original.get(route));
        if (touch.getSelectedItemPosition() != wasTouch)
            editor.putString(OrbitMouseMode.KEY, String.valueOf(touch.getSelectedItemPosition()));
        if (gestures.isChecked() != base.enableMultiTouchGestures)
            editor.putBoolean("checkbox_multi_touch_gestures", gestures.isChecked());
        if (back.isChecked() != base.enableBackMenu)
            editor.putBoolean("checkbox_enable_quit_dialog", back.isChecked());
        if (bar.isChecked() != wasBar)
            editor.putBoolean(OrbitInputBar.SHOW_ON_CONNECT, bar.isChecked());
        if (floating.isChecked() != base.enableFloatingButton)
            editor.putBoolean("checkbox_enable_floating_button", floating.isChecked());
    }

    private boolean hasChanges() {
        SharedPreferences changes = new EditProfileActivity.InMemorySharedPreferences(new HashMap<>());
        SharedPreferences.Editor editor = changes.edit();
        writeChanges(editor);
        editor.apply();
        return !changes.getAll().isEmpty() || motion.getSelectedItemPosition() != OrbitArt.motionMode(activity);
    }

    private void apply(Runnable refresh) {
        OrbitQuality.edit(activity, profile, this::writeChanges);
        int selected = motion.getSelectedItemPosition();
        if (selected != OrbitArt.motionMode(activity)) OrbitArt.setMotionMode(activity, selected);
        refresh.run();
    }

    private void openAdvanced(AlertDialog dialog) {
        dialog.dismiss();
        Intent intent = profile == null ? new Intent(activity, StreamSettings.class)
                : new Intent(activity, EditProfileActivity.class).putExtra("profileUuid", profile.getUuid().toString());
        activity.startActivity(intent);
    }

    public static AlertDialog show(Activity activity, String host, Runnable refresh) {
        View panel = activity.getLayoutInflater().inflate(R.layout.orbit_quick, null);
        OrbitQuickSettings controls = new OrbitQuickSettings(activity, host, panel);
        AlertDialog dialog = new MaterialAlertDialogBuilder(activity)
                .setView(panel)
                .setNegativeButton("取消", null)
                .setPositiveButton("应用", null)
                .setNeutralButton("高级设置", null)
                .show();
        controls.layout(dialog.getWindow());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(activity.getColor(R.color.orbit_setting_ink));
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(activity.getColor(R.color.orbit_muted));
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(activity.getColor(R.color.orbit_title));
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!controls.capture()) return;
            controls.apply(refresh);
            dialog.dismiss();
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
            if (!controls.capture()) return;
            if (!controls.hasChanges()) {
                controls.openAdvanced(dialog);
                return;
            }
            new MaterialAlertDialogBuilder(activity)
                    .setTitle("进入高级设置前应用更改？")
                    .setPositiveButton("应用并进入", (d, which) -> {
                        controls.apply(refresh);
                        controls.openAdvanced(dialog);
                    })
                    .setNegativeButton("继续编辑", null)
                    .setNeutralButton("放弃更改", (d, which) -> controls.openAdvanced(dialog))
                    .show();
        });
        return dialog;
    }
}
