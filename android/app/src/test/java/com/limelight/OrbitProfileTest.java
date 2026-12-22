package com.limelight;

import android.content.Context;
import android.util.AtomicFile;

import androidx.test.core.app.ApplicationProvider;

import org.junit.Test;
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

    @Test public void readsLegacyKeyAndOnlyReplacesItForTheCurrentConnection() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        String previous = "0123456789ABCDEF".repeat(4);
        String current = "FEDCBA9876543210".repeat(4);
        File legacy = new File(context.getNoBackupFilesDir(), "direct-v1");
        try (DataOutputStream output = new DataOutputStream(new FileOutputStream(legacy))) {
            output.writeUTF(previous);
        }
        assertEquals(previous, OrbitVpnService.saved(context));
        try (MockedStatic<OrbitVpnService> vpn = mockStatic(OrbitVpnService.class, CALLS_REAL_METHODS)) {
            vpn.when(() -> OrbitVpnService.activeFor(current)).thenReturn(false, true);
            assertFalse(OrbitVpnService.markReachable(context, current));
            assertEquals(previous, OrbitVpnService.saved(context));
            assertTrue(OrbitVpnService.markReachable(context, current));
            assertEquals(current, OrbitVpnService.saved(context));
            OrbitVpnService.forget(context);
            assertNull(OrbitVpnService.saved(context));
        }
    }
}
