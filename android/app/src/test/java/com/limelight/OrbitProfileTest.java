package com.limelight;

import android.content.Context;
import android.content.ContextWrapper;
import android.util.AtomicFile;

import androidx.test.core.app.ApplicationProvider;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.PairingManager.PairState;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.cert.X509Certificate;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, shadows = OrbitProfileTest.AndroidRename.class)
public class OrbitProfileTest {
    // Android rename(2) replaces the destination. Robolectric delegates
    // File.renameTo to the host JVM, which refuses replacement on Windows.
    @Implements(AtomicFile.class)
    public static class AndroidRename {
        @Implementation protected static void rename(File from, File to) throws IOException {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static final String FIRST = "0123456789ABCDEF".repeat(4);
    private static final String SECOND = "FEDCBA9876543210".repeat(4);
    @Rule public TemporaryFolder folder = new TemporaryFolder();
    private final Context context = new ContextWrapper(ApplicationProvider.getApplicationContext()) {
        @Override public File getNoBackupFilesDir() { return folder.getRoot(); }
    };

    @After public void release() {
        OrbitVpnService.forget(context);
    }

    private static ComputerDetails paired(String id) {
        ComputerDetails pc = new ComputerDetails();
        pc.uuid = id;
        pc.serverCert = mock(X509Certificate.class);
        pc.activeAddress = new ComputerDetails.AddressTuple(OrbitVpnService.HOST, 47989);
        pc.manualAddress = pc.activeAddress;
        pc.pairState = PairState.PAIRED;
        return pc;
    }

    @Test public void legacyIsUnboundUntilThePairedIdentityIsVerified() throws Exception {
        File legacy = new File(folder.getRoot(), "direct-v1");
        try (DataOutputStream output = new DataOutputStream(new FileOutputStream(legacy))) {
            output.writeUTF(FIRST);
        }
        OrbitDirectProfiles profiles = OrbitDirectProfiles.get(context);
        assertEquals(FIRST, profiles.managedKey(null));
        assertNull(profiles.ownerOf(FIRST));
        assertNull(OrbitVpnService.saved(context, "A"));
        assertThrows(IOException.class, () -> OrbitRecoveryClient.send(context, paired("A"), OrbitRecoveryClient.CHECK, true));
        try (MockedStatic<OrbitVpnService> vpn = mockStatic(OrbitVpnService.class, CALLS_REAL_METHODS)) {
            vpn.when(() -> OrbitVpnService.activeFor(FIRST)).thenReturn(true);
            assertTrue(OrbitVpnService.markReachable(context, FIRST));
            assertNull(OrbitVpnService.saved(context, "A"));
            assertTrue(legacy.isFile());
            assertTrue(OrbitVpnService.saveVerified(context, FIRST, paired("A")));
            assertFalse(legacy.exists());
            assertEquals(FIRST, new OrbitDirectProfiles(folder.getRoot()).keyFor("A"));
        }
    }

    @Test public void portResponseStaleTunnelWrongAddressOrUnpairedHostCannotOverwrite() throws Exception {
        assertTrue(OrbitDirectProfiles.get(context).bind("A", FIRST));
        try (MockedStatic<OrbitVpnService> vpn = mockStatic(OrbitVpnService.class, CALLS_REAL_METHODS)) {
            assertFalse(OrbitVpnService.markReachable(context, SECOND));
            vpn.when(() -> OrbitVpnService.activeFor(SECOND)).thenReturn(true);
            assertTrue(OrbitVpnService.markReachable(context, SECOND));
            assertEquals(FIRST, OrbitVpnService.saved(context, "A"));
            ComputerDetails pc = paired("A");
            pc.pairState = PairState.NOT_PAIRED;
            assertFalse(OrbitVpnService.saveVerified(context, SECOND, pc));
            pc = paired("A");
            pc.serverCert = null;
            assertFalse(OrbitVpnService.saveVerified(context, SECOND, pc));
            pc = paired("A");
            pc.activeAddress = new ComputerDetails.AddressTuple("192.0.2.10", 47989);
            assertFalse(OrbitVpnService.saveVerified(context, SECOND, pc));
            vpn.when(() -> OrbitVpnService.activeFor(SECOND)).thenReturn(false);
            assertFalse(OrbitVpnService.saveVerified(context, SECOND, paired("A")));
            assertEquals(FIRST, new OrbitDirectProfiles(folder.getRoot()).keyFor("A"));
        }
    }

    @Test public void hostSelectionRotationAndDeletionStayIndependent() throws Exception {
        OrbitDirectProfiles profiles = OrbitDirectProfiles.get(context);
        assertTrue(profiles.bind("A", FIRST));
        assertFalse(profiles.bind("B", FIRST));
        assertTrue(profiles.bind("B", SECOND));
        assertNull(profiles.managedKey(null));
        assertEquals("B", profiles.ownerOf(profiles.managedKey(SECOND)));
        assertEquals(FIRST, OrbitVpnService.saved(context, "A"));
        assertEquals(SECOND, OrbitVpnService.saved(context, "B"));
        assertNull(OrbitVpnService.saved(context, "C"));
        assertThrows(IOException.class, () -> OrbitRecoveryClient.send(context, paired("C"), OrbitRecoveryClient.CHECK, true));
        OrbitVpnService.forget(context, "B");
        OrbitDirectProfiles reopened = new OrbitDirectProfiles(folder.getRoot());
        assertEquals(FIRST, reopened.managedKey(null));
        assertNull(reopened.keyFor("B"));
        assertTrue(profiles.bind("A", SECOND));
        assertEquals(SECOND, new OrbitDirectProfiles(folder.getRoot()).keyFor("A"));
        OrbitVpnService.forget(context);
        assertFalse(new OrbitDirectProfiles(folder.getRoot()).hasAny());
    }

    @Test public void cancellingOrForgettingRejectsLateVerification() throws Exception {
        try (MockedStatic<OrbitVpnService> vpn = mockStatic(OrbitVpnService.class, CALLS_REAL_METHODS)) {
            vpn.when(() -> OrbitVpnService.activeFor(FIRST)).thenReturn(true);
            assertTrue(OrbitVpnService.markReachable(context, FIRST));
            OrbitVpnService.disconnect(context);
            assertFalse(OrbitVpnService.saveVerified(context, FIRST, paired("A")));
            assertTrue(OrbitVpnService.markReachable(context, FIRST));
            assertTrue(OrbitVpnService.saveVerified(context, FIRST, paired("A")));
            OrbitVpnService.forget(context, "A");
            assertFalse(OrbitVpnService.saveVerified(context, FIRST, paired("A")));
            assertNull(OrbitVpnService.saved(context, "A"));
        }
    }

    @Test public void aTruncatedProfileIsNeverPartiallyLoadedOrSilentlyOverwritten() throws Exception {
        File file = new File(folder.getRoot(), "direct-v2");
        try (DataOutputStream output = new DataOutputStream(new FileOutputStream(file))) {
            output.writeInt(2);
            output.writeUTF("A");
            output.writeUTF(FIRST);
        }
        OrbitDirectProfiles profiles = OrbitDirectProfiles.get(context);
        assertNull(profiles.keyFor("A"));
        byte[] original = Files.readAllBytes(file.toPath());
        assertThrows(IOException.class, () -> profiles.bind("C", SECOND));
        assertArrayEquals(original, Files.readAllBytes(file.toPath()));
        assertTrue(profiles.clear());
        assertTrue(profiles.bind("C", SECOND));
    }
}
