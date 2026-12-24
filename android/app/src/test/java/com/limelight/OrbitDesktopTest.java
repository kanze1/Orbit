package com.limelight;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager.PairState;

import org.junit.Test;
import java.io.IOException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import javax.net.ssl.SSLPeerUnverifiedException;

import static com.limelight.OrbitDesktop.Action.*;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class OrbitDesktopTest {
    private final ComputerDetails pc = new ComputerDetails();
    private final NvApp physical = new NvApp("\u200b\u200cDesktop", "physical", 1, false);
    private final NvApp virtual = new NvApp(OrbitDesktop.EXTENDED, OrbitDesktop.EXTENDED_UUID, 2, false);
    private final NvApp other = new NvApp("Virtual Display", null, 3, false);

    private OrbitDesktop choose(boolean extended, NvApp... apps) {
        return OrbitDesktop.choose(pc, Arrays.asList(apps), extended);
    }

    @Test public void sharedNeverFallsBackToOtherApp() {
        assertEquals(MISSING, choose(false, other, virtual).action);
        assertEquals(AMBIGUOUS, choose(false, physical, physical).action);
        assertSame(physical, choose(false, virtual, other, physical).app);
        assertTrue(OrbitDesktop.isDesktop(physical));
        assertTrue(OrbitDesktop.isDesktop(virtual));
    }

    @Test public void extensionRequiresExactIdentityAndReadyDriver() {
        pc.vDisplaySupported = true;
        assertEquals(DRIVER, choose(true, virtual).action);
        pc.vDisplayDriverReady = true;
        assertEquals(MISSING, choose(true, physical, other).action);
        NvApp copy = new NvApp(OrbitDesktop.EXTENDED, "copy", 4, false);
        assertEquals(AMBIGUOUS, choose(true, copy, virtual).action);
        assertEquals(AMBIGUOUS, choose(true, new NvApp("wrong", OrbitDesktop.EXTENDED_UUID, 2, false)).action);
        assertEquals(START, choose(true, virtual, physical).action);
        assertSame(virtual, choose(true, virtual, physical).app);
    }

    @Test public void ordinaryResumeRequiresExplicitConfirmationAndConflictsArePreserved() {
        pc.runningGameId = 1;
        pc.runningGameUUID = "physical";
        assertEquals(CONFIRM_RESUME, choose(false, physical).action);
        pc.runningGameUUID = "another-app";
        assertEquals(CONFLICT, choose(false, physical).action);
        pc.runningGameUUID = null;
        assertFalse(OrbitDesktop.matches(pc, other));
        assertTrue(OrbitDesktop.matches(pc, physical));
        pc.runningGameId = 3;
        assertEquals(CONFLICT, choose(false, physical, other).action);
    }

    @Test public void launchRequiresPairedIdentityAndKeepsVerifiedRoute() throws Exception {
        ComputerDetails saved = new ComputerDetails();
        saved.serverCert = mock(X509Certificate.class);
        saved.activeAddress = new ComputerDetails.AddressTuple("10.126.126.1", 47989);
        saved.uuid = "first";
        pc.uuid = "second";
        pc.pairState = PairState.PAIRED;
        assertThrows(SSLPeerUnverifiedException.class, () -> OrbitDesktop.verified(saved, pc));
        pc.uuid = saved.uuid;
        pc.pairState = PairState.NOT_PAIRED;
        assertThrows(SSLPeerUnverifiedException.class, () -> OrbitDesktop.verified(saved, pc));
        pc.pairState = PairState.PAIRED;
        pc.macAddress = "02:11:22:33:44:55";
        ComputerDetails checked = OrbitDesktop.verified(saved, pc);
        assertSame(saved.activeAddress, checked.activeAddress);
        assertSame(saved.serverCert, checked.serverCert);
        assertNull(checked.macAddress);
    }

    @Test public void shortcutCannotSkipConfirmationForMissingOrConflictingUuid() {
        pc.runningGameId = 7;
        assertTrue(OrbitDesktop.needsReplacement(pc, other));
        assertFalse(OrbitDesktop.needsReplacement(pc, new NvApp("a", null, 7, false)));
        pc.runningGameUUID = "current";
        assertTrue(OrbitDesktop.needsReplacement(pc, new NvApp("a", "different", 7, false)));
        assertFalse(OrbitDesktop.needsReplacement(pc, new NvApp("a", "current", -1, false)));
    }

    @Test public void shortcutQuitRequiresSameLiveApplication() throws Exception {
        NvHTTP http = mock(NvHTTP.class);
        when(http.getPinnedComputerDetails()).thenReturn(pc);
        pc.uuid = "host";
        pc.pairState = PairState.PAIRED;
        pc.runningGameId = 8;
        pc.runningGameUUID = "current";
        assertThrows(IOException.class, () -> OrbitDesktop.quitLaunched(http, "host", physical));
        verify(http, never()).quitApp();
        when(http.quitApp()).thenReturn(true);
        assertTrue(OrbitDesktop.quitLaunched(http, "host", new NvApp("app", "current", -1, false)));
        verify(http).quitApp();
    }

    @Test public void staleOrCancelledQuitCannotTerminateNewApp() throws Exception {
        NvHTTP http = mock(NvHTTP.class);
        when(http.getPinnedComputerDetails()).thenReturn(pc);
        pc.uuid = "host";
        pc.pairState = PairState.PAIRED;
        assertTrue(OrbitDesktop.quitIfCurrent(http, "host", 1, "old"));
        pc.runningGameId = 1;
        pc.runningGameUUID = "new";
        assertThrows(IOException.class, () -> OrbitDesktop.quitIfCurrent(http, "host", 1, "old"));
        assertThrows(IOException.class, () -> OrbitDesktop.quitIfCurrent(http, "host", 2, "new"));
        assertThrows(SSLPeerUnverifiedException.class, () -> OrbitDesktop.quitIfCurrent(http, "other", 1, "new"));
        assertFalse(OrbitDesktop.quitIfCurrent(http, "host", 1, "new", () -> false));
        verify(http, never()).quitApp();
        when(http.quitApp()).thenReturn(false, true);
        assertFalse(OrbitDesktop.quitIfCurrent(http, "host", 1, "new"));
        assertTrue(OrbitDesktop.quitIfCurrent(http, "host", 1, "new"));
        verify(http, times(2)).quitApp();
    }
}
