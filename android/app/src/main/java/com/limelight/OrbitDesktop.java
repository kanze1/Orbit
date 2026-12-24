package com.limelight;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.computers.ComputerManagerService;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import com.limelight.nvstream.http.PairingManager.PairState;

import java.util.List;
import java.util.Objects;

import javax.net.ssl.SSLPeerUnverifiedException;

/** Decisions for the one-tap path. Never pick an arbitrary app or cancel a running one. */
public final class OrbitDesktop {
    // Public app identifier, not a credential. The host checks the local app receipt.
    public static final String EXTENDED = "Orbit Virtual Desktop";
    public static final String EXTENDED_UUID = "1651D83D-2F4D-4C2F-97E4-11D9FCCB756A";

    enum Action { START, CONFIRM_RESUME, CONFLICT, MISSING, DRIVER, AMBIGUOUS }
    final Action action;
    final NvApp app;

    private OrbitDesktop(Action action, NvApp app) {
        this.action = action;
        this.app = app;
    }

    static ComputerDetails verified(ComputerDetails saved, ComputerDetails live)
            throws SSLPeerUnverifiedException {
        if (saved.serverCert == null || saved.activeAddress == null || saved.uuid == null ||
                !saved.uuid.equals(live.uuid) || live.pairState != PairState.PAIRED) {
            throw new SSLPeerUnverifiedException("Host identity or pairing changed");
        }
        // The response's LocalIP can describe another adapter. Launch only at the verified endpoint.
        live.serverCert = saved.serverCert;
        return ComputerManagerService.fromRoute(live, saved.activeAddress);
    }

    // Older Apollo clients can receive a zero-width sort prefix (zwpad.h).
    private static String title(NvApp app) {
        String s = app.getAppName();
        if (s == null) return "";
        int i = 0;
        while (i < s.length() && (s.charAt(i) == '\u200b' || s.charAt(i) == '\u200c')) i++;
        return s.substring(i);
    }

    static boolean isDesktop(NvApp app) {
        return "Desktop".equalsIgnoreCase(title(app)) || EXTENDED.equalsIgnoreCase(title(app))
                || EXTENDED_UUID.equalsIgnoreCase(app.getAppUUID());
    }

    static OrbitDesktop choose(ComputerDetails pc, List<NvApp> apps, boolean extended) {
        if (extended && (!pc.vDisplaySupported || !pc.vDisplayDriverReady)) {
            return new OrbitDesktop(Action.DRIVER, null);
        }
        NvApp selected = null;
        for (NvApp candidate : apps) {
            boolean name = (extended ? EXTENDED : "Desktop").equalsIgnoreCase(title(candidate));
            boolean managed = EXTENDED_UUID.equalsIgnoreCase(candidate.getAppUUID());
            if (extended && name != managed || !extended && name && managed) {
                return new OrbitDesktop(Action.AMBIGUOUS, null);
            }
            if (!name) continue;
            if (selected != null || !candidate.isInitialized() || candidate.getAppId() == 0) {
                return new OrbitDesktop(Action.AMBIGUOUS, null);
            }
            selected = candidate;
        }
        if (selected == null) return new OrbitDesktop(Action.MISSING, null);
        if (!running(pc)) return new OrbitDesktop(Action.START, selected);
        if (!matches(pc, selected)) return new OrbitDesktop(Action.CONFLICT, null);
        // Apollo cannot tell us whether an ordinary Desktop was started virtually by an older client.
        return new OrbitDesktop(extended ? Action.START : Action.CONFIRM_RESUME, selected);
    }

    public static boolean running(ComputerDetails pc) {
        return pc.runningGameId != 0 || (pc.runningGameUUID != null && !pc.runningGameUUID.isEmpty());
    }

    public static boolean needsReplacement(ComputerDetails pc, NvApp target) {
        return running(pc) && !matches(pc, target) && !NvApp.REMOTE_INPUT_UUID.equals(target.getAppUUID());
    }

    public static boolean matches(ComputerDetails pc, NvApp app) {
        boolean hasUuid = pc.runningGameUUID != null && !pc.runningGameUUID.isEmpty();
        boolean appHasUuid = app.getAppUUID() != null && !app.getAppUUID().isEmpty();
        if (hasUuid && appHasUuid) return pc.runningGameUUID.equalsIgnoreCase(app.getAppUUID());
        return pc.runningGameId != 0 && pc.runningGameId == app.getAppId();
    }

    // Launcher shortcuts can specify just the host's UUID or numeric app ID.
    // Use the live identifiers for the final strict recheck, never the display name.
    public static boolean quitLaunched(NvHTTP http, String host, NvApp launched)
            throws IOException, XmlPullParserException {
        ComputerDetails live = current(http, host);
        if (!running(live)) return true;
        if (!matches(live, launched)) throw new IOException("运行中的应用已变化，已保留当前会话。");
        return http.quitApp();
    }

    public interface QuitCheck { boolean allowed(); }

    public static boolean quitIfCurrent(NvHTTP http, String host, int id, String uuid)
            throws IOException, XmlPullParserException {
        return quitIfCurrent(http, host, id, uuid, () -> true);
    }

    // Apollo /cancel has no compare-and-swap. Revalidate just before sending it.
    public static boolean quitIfCurrent(NvHTTP http, String host, int id, String uuid, QuitCheck check)
            throws IOException, XmlPullParserException {
        ComputerDetails live = current(http, host);
        if (!running(live)) return true;
        if (!sameSession(live, id, uuid)) {
            throw new IOException("运行中的应用已变化，已保留当前会话。");
        }
        return check.allowed() && http.quitApp();
    }

    private static ComputerDetails current(NvHTTP http, String host)
            throws IOException, XmlPullParserException {
        ComputerDetails live = http.getPinnedComputerDetails();
        if (host == null || host.isEmpty() || !host.equals(live.uuid) || live.pairState != PairState.PAIRED) {
            throw new SSLPeerUnverifiedException("电脑身份或配对已变化，已停止操作。");
        }
        return live;
    }

    public static boolean sameSession(ComputerDetails live, int id, String uuid) {
        return live.runningGameId == id && Objects.equals(
                live.runningGameUUID == null ? "" : live.runningGameUUID, uuid == null ? "" : uuid);
    }
}
