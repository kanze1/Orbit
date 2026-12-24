package com.limelight.preferences;

import android.content.SharedPreferences;

/** Stable preference IDs follow mouse_mode_names, independent of translations. */
public final class OrbitMouseMode {
    private OrbitMouseMode() {}
    public static final String KEY = "mouse_mode_list";
    public static final int TOUCH = 0, POINT = 1, TRACKPAD = 2, GAMING = 3, OFF = 4, SWAPPED = 5;
    private static final String[] LABELS = {"多点触控", "指点鼠标", "触控板", "游戏触控板", "关闭触摸", "反向指点"};

    public static String shortLabel(int mode) { return LABELS[mode]; }

    public static int read(SharedPreferences preferences) {
        String raw = preferences.getString(KEY, "0");
        if (raw != null && raw.length() == 1 && raw.charAt(0) >= '0' && raw.charAt(0) <= '5') {
            return raw.charAt(0) - '0';
        }
        return TOUCH;
    }

    public static boolean supported(int mode, boolean external) {
        return mode >= TOUCH && mode <= SWAPPED &&
                (!external || mode == TRACKPAD || mode == GAMING || mode == OFF);
    }

    public static void apply(PreferenceConfiguration config, int mode) {
        config.enableMultiTouchScreen = mode == TOUCH;
        config.touchscreenTrackpad = mode == TRACKPAD || mode == GAMING;
    }
}
