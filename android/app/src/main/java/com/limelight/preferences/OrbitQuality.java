package com.limelight.preferences;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.view.Display;

import androidx.preference.PreferenceManager;

import com.limelight.EditProfileActivity;
import com.limelight.OrbitVpnService;
import com.limelight.profiles.ProfilesManager;
import com.limelight.profiles.SettingsProfile;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.function.Consumer;

import static com.limelight.preferences.PreferenceConfiguration.*;

/** One snapshot per launch. Changes to network callbacks only affect the next launch. */
public final class OrbitQuality {
    static final String AUTO = "orbit_auto_quality";

    enum Route {
        MANUAL("", "手动", 0, 0),
        LAN("orbit_lan_", "局域网", 60000, 15000),
        DIRECT("orbit_direct_", "异地直连", 25000, 10000);

        final String prefix, label;
        final int defaultKbps, defaultMetered;
        Route(String prefix, String label, int defaultKbps, int defaultMetered) {
            this.prefix = prefix;
            this.label = label;
            this.defaultKbps = defaultKbps;
            this.defaultMetered = defaultMetered;
        }

        static Route forHost(String host) {
            return OrbitVpnService.HOST.equals(host) ? DIRECT : LAN;
        }
    }

    static final class Screen {
        final int width, height, maxFps;
        final String nativeSize, fastRate;

        Screen(int w, int h, int maxFps) {
            width = Math.max(w, h);
            height = Math.min(w, h);
            this.maxFps = maxFps;
            nativeSize = scaled(1f);
            fastRate = maxFps >= 120 ? "120" : maxFps >= 90 ? "90" : standardRate();
        }

        String standardRate() {
            return String.valueOf(Math.min(maxFps, 60));
        }

        static Screen read(Activity activity) {
            Display display = activity.getWindowManager().getDefaultDisplay();
            Display.Mode current = display.getMode();
            int maxFps = Math.round(current.getRefreshRate());
            for (Display.Mode mode : display.getSupportedModes()) {
                if (mode.getPhysicalWidth() == current.getPhysicalWidth()
                        && mode.getPhysicalHeight() == current.getPhysicalHeight()) {
                    maxFps = Math.max(maxFps, Math.round(mode.getRefreshRate()));
                }
            }
            return new Screen(current.getPhysicalWidth(), current.getPhysicalHeight(), maxFps);
        }

        // Preserve tablet aspect and even dimensions for 4:2:0 video.
        String scaled(float factor) {
            return Math.round(width * factor / 2) * 2 + "x" + Math.round(height * factor / 2) * 2;
        }
    }

    static final class Values {
        final String size, fps, pacing;
        final int kbps, metered;

        Values(String size, String fps, String pacing, int kbps, int metered) {
            this.size = size;
            this.fps = fps;
            this.pacing = pacing;
            this.kbps = kbps;
            this.metered = metered;
        }

        static Values read(SharedPreferences prefs, Route route, Screen screen, PreferenceConfiguration base) {
            if (route == Route.MANUAL) {
                return new Values(base.width + "x" + base.height, prefs.getString(FPS_PREF_STRING, DEFAULT_FPS),
                        base.getSelectedFramePacingName(), base.bitrate,
                        prefs.getInt(METERED_BITRATE_PREF_STRING, 0));
            }
            boolean lan = route == Route.LAN;
            String prefix = route.prefix;
            String rate = prefs.getString(prefix + FPS_PREF_STRING, lan ? screen.fastRate : screen.standardRate());
            if (!base.unlockFps && Float.parseFloat(rate) > screen.maxFps) rate = screen.fastRate;
            return new Values(prefs.getString(prefix + RESOLUTION_PREF_STRING, screen.nativeSize), rate,
                    prefs.getString(prefix + FRAME_PACING_PREF_STRING, lan ? "latency" : "balanced"),
                    prefs.getInt(prefix + BITRATE_PREF_STRING, route.defaultKbps),
                    prefs.getInt(prefix + METERED_BITRATE_PREF_STRING, route.defaultMetered));
        }

        void writeChanges(SharedPreferences.Editor editor, Route route, Values before) {
            String prefix = route.prefix;
            if (!size.equals(before.size)) editor.putString(prefix + RESOLUTION_PREF_STRING, size);
            if (!fps.equals(before.fps)) editor.putString(prefix + FPS_PREF_STRING, fps);
            if (!pacing.equals(before.pacing)) editor.putString(prefix + FRAME_PACING_PREF_STRING, pacing);
            if (kbps != before.kbps) editor.putInt(prefix + BITRATE_PREF_STRING, kbps);
            if (metered != before.metered) editor.putInt(prefix + METERED_BITRATE_PREF_STRING, metered);
        }

        void applyTo(PreferenceConfiguration config) {
            // Keep the profile's codec policy and the renderer's hardware checks intact.
            config.setResolution(size);
            config.fps = Float.parseFloat(fps);
            config.setFramePacing(pacing);
            config.bitrate = kbps;
            config.setMeteredBitrate(metered);
        }
    }

    enum Transport {
        WIFI("Wi-Fi"), ETHERNET("有线网络"), MOBILE("移动网络"), UNKNOWN("网络类型未知");

        final String label;
        Transport(String label) { this.label = label; }

        static Transport from(NetworkCapabilities caps) {
            if (caps == null) return UNKNOWN;
            // A VPN may also report its underlying physical transport.
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return MOBILE;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) return ETHERNET;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return WIFI;
            return UNKNOWN;
        }
    }

    static final class Recommendation {
        final Values values;
        final String reason;
        final boolean metered;

        Recommendation(Values values, String reason, boolean metered) {
            this.values = values;
            this.reason = reason;
            this.metered = metered;
        }
    }

    static Recommendation recommend(Activity activity, Route editing, Screen screen,
                                    PreferenceConfiguration base, Route previewRoute) {
        ConnectivityManager manager = activity.getSystemService(ConnectivityManager.class);
        Network active = manager.getActiveNetwork();
        NetworkCapabilities caps = active == null ? null : manager.getNetworkCapabilities(active);
        return suggest(editing, screen, previewRoute, Transport.from(caps),
                active != null && manager.isActiveNetworkMetered(), base.useVirtualDisplay);
    }

    // Only offer a starting point. Never infer available bandwidth or edit a live session.
    static Recommendation suggest(Route editing, Screen screen, Route previewRoute,
                                  Transport transport, boolean metered, boolean virtual) {
        Route target = editing == Route.MANUAL ? previewRoute : editing;
        boolean local = target == Route.LAN && previewRoute == Route.LAN && !metered
                && (transport == Transport.WIFI || transport == Transport.ETHERNET);
        Route budget = local ? Route.LAN : Route.DIRECT;
        String fps = local ? screen.fastRate : screen.standardRate();
        String size = screen.nativeSize;
        // Keep LAN text at native resolution. On constrained paths start from our
        // existing route budgets, using Moonlight's pixel/fps table for scaling.
        boolean conserve = metered || transport == Transport.MOBILE;
        int limit = conserve ? budget.defaultMetered : budget.defaultKbps;
        if (!local && getDefaultBitrate(size, fps) > limit) {
            size = screen.scaled(.75f);
        }
        if (conserve && getDefaultBitrate(size, fps) > limit) {
            size = screen.scaled(.5f);
        }
        int kbps = Math.min(getDefaultBitrate(size, fps), budget.defaultKbps);
        Values values = new Values(size, fps, local ? "latency" : "balanced",
                kbps, Math.min(kbps, budget.defaultMetered));
        String route = previewRoute == null ? "未确认电脑线路" : target != previewRoute
                ? "当前线路与所选档不同" : target.label;
        String reason = route + " · " + transport.label + (metered ? "（计费）" : "")
                + (local ? "，优先原生分辨率和低延迟" : "，优先平稳播放")
                + (virtual ? "。" : "。共享屏比例不同时可能留边。");
        return new Recommendation(values, reason, metered);
    }

    public final PreferenceConfiguration config;
    public final boolean metered;
    private final Route route;

    public static OrbitQuality resolve(Activity activity, String host) {
        SharedPreferences prefs = ProfilesManager.getInstance().getOverlayingSharedPreferences(activity);
        boolean metered = activity.getSystemService(ConnectivityManager.class).isActiveNetworkMetered();
        return new OrbitQuality(prefs, readPreferences(activity, prefs), Screen.read(activity), host, metered);
    }

    OrbitQuality(SharedPreferences prefs, PreferenceConfiguration config, Screen screen, String host, boolean metered) {
        this.config = config;
        this.metered = metered;
        route = prefs.getBoolean(AUTO, false) ? Route.forHost(host) : Route.MANUAL;
        if (route != Route.MANUAL) Values.read(prefs, route, screen, config).applyTo(config);
        if (metered) config.bitrate = config.meteredBitrate;
    }

    public String label() {
        return route.label + (metered ? " · 计费网络" : "");
    }

    public static String mbps(int kbps) {
        return BigDecimal.valueOf(kbps, 3).stripTrailingZeros().toPlainString();
    }

    public String targetMbps() {
        return mbps(config.bitrate);
    }

    // Profile overlays otherwise write through to the base preferences.
    public static void editActive(Context context, Consumer<SharedPreferences.Editor> change) {
        edit(context, ProfilesManager.getInstance().getActive(), change);
    }

    static void edit(Context context, SettingsProfile profile, Consumer<SharedPreferences.Editor> change) {
        SharedPreferences target = profile == null ? PreferenceManager.getDefaultSharedPreferences(context)
                : new EditProfileActivity.InMemorySharedPreferences(profile.getOptions());
        SharedPreferences.Editor editor = target.edit();
        change.accept(editor);
        editor.apply();
        if (profile != null && !target.getAll().equals(profile.getOptions())) {
            profile.setOptions(new HashMap<>(target.getAll()));
            profile.setModifiedUtc(System.currentTimeMillis());
            ProfilesManager.getInstance().update(profile);
        }
    }

    static void disableAutomatic(Context context) {
        ProfilesManager profiles = ProfilesManager.getInstance();
        if (profiles.getOverlayingSharedPreferences(context).getBoolean(AUTO, false)) {
            editActive(context, editor -> editor.putBoolean(AUTO, false));
        }
    }
}
