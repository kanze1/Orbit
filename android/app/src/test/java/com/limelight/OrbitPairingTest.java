package com.limelight;

import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;

import androidx.test.core.app.ApplicationProvider;

import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.computers.ComputerDatabaseManager;
import com.limelight.computers.ComputerManagerService;
import com.limelight.computers.ComputerManagerService.ComputerManagerBinder;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.ComputerDetails.AddressTuple;
import com.limelight.preferences.AddComputerManually;

import org.junit.Test;
import org.junit.runner.RunWith;
import com.limelight.discovery.DiscoveryService;
import org.robolectric.Shadows;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;

import static org.junit.Assert.*;

@Config(sdk = 33)
@RunWith(RobolectricTestRunner.class)
public class OrbitPairingTest {
    @Test public void identityAndEndpointsSurviveReopeningDatabaseWithoutAnotherPoll() {
        Context context = ApplicationProvider.getApplicationContext();
        ComputerDetails lan = new ComputerDetails();
        lan.name = "Orbit Test";
        lan.uuid = "232fe4b0-3022-4e48-8741-27b66513df74";
        lan.localAddress = new AddressTuple("192.168.1.10", 47989);
        ComputerDatabaseManager db = new ComputerDatabaseManager(context);
        assertTrue(db.updateComputer(lan));
        db.close();

        ServiceController<DiscoveryService> discovery = Robolectric.buildService(DiscoveryService.class).create();
        Shadows.shadowOf((Application) context).setComponentNameAndServiceForBindService(
                new ComponentName(context, DiscoveryService.class), discovery.get().onBind(new Intent()));
        ServiceController<ComputerManagerService> service =
                Robolectric.buildService(ComputerManagerService.class).create();
        ComputerManagerBinder binder = (ComputerManagerBinder) service.get().onBind(new Intent());
        lan.serverCert = new AndroidCryptoProvider(context).getClientCertificate();
        assertTrue(binder.savePairing(lan));
        service.destroy();
        discovery.destroy();

        db = new ComputerDatabaseManager(context);
        ComputerDetails saved = db.getComputerByUUID(lan.uuid);
        assertEquals(lan.serverCert, saved.serverCert);

        // Match the service's addTuple and runPoll merge when the same host is found
        // through the VPN and then rediscovered on a different LAN address.
        ComputerDetails vpn = new ComputerDetails();
        vpn.uuid = lan.uuid;
        vpn.name = lan.name;
        vpn.manualAddress = new AddressTuple(OrbitDirect.HOST, 47989);
        saved.update(vpn);
        assertEquals(lan.localAddress, saved.localAddress);
        ComputerDetails newLan = new ComputerDetails();
        newLan.uuid = lan.uuid;
        newLan.name = lan.name;
        newLan.localAddress = new AddressTuple("192.168.1.25", 47989);
        saved.update(newLan);
        assertTrue(db.updateComputer(saved));
        db.close();

        db = new ComputerDatabaseManager(context);
        ComputerDetails reopened = db.getComputerByUUID(lan.uuid);
        assertEquals(lan.serverCert, reopened.serverCert);
        assertEquals(newLan.localAddress, reopened.localAddress);
        assertEquals(vpn.manualAddress, reopened.manualAddress);
        assertNull(reopened.remoteAddress);
        assertEquals(1, db.getAllComputers().size());
        db.close();
    }

    @Test public void pairingEndpointsArePrivateAndCannotBeBackedUp() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        for (Class<?> activity : new Class<?>[]{OrbitScanActivity.class, AddComputerManually.class}) {
            assertFalse(context.getPackageManager().getActivityInfo(
                    new ComponentName(context, activity), 0).exported);
        }
        assertEquals(0, context.getApplicationInfo().flags & ApplicationInfo.FLAG_ALLOW_BACKUP);
    }
}
