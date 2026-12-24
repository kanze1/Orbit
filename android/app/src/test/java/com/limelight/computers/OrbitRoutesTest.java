package com.limelight.computers;

import android.app.Application;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.test.core.app.ApplicationProvider;

import com.limelight.LanAddress;
import com.limelight.OrbitVpnService;
import com.limelight.binding.crypto.AndroidCryptoProvider;
import com.limelight.discovery.DiscoveryService;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.ComputerDetails.AddressTuple;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.http.PairingManager.PairState;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;

import java.io.IOException;
import java.net.InetAddress;
import java.util.Collections;

import javax.net.ssl.SSLPeerUnverifiedException;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33)
public class OrbitRoutesTest {
    private static final AddressTuple LAN = new AddressTuple("192.168.20.5", 47989);
    private static final AddressTuple VPN = new AddressTuple(OrbitVpnService.HOST, 47989);

    @Test public void invalidServerFieldsCannotEscapeAsUncheckedExceptions() throws Exception {
        NvHTTP http = new NvHTTP(LAN, 47984, "test", null,
                new AndroidCryptoProvider(ApplicationProvider.getApplicationContext()));
        assertThrows(org.xmlpull.v1.XmlPullParserException.class, () -> http.getComputerDetails("<root/>"));
        assertThrows(org.xmlpull.v1.XmlPullParserException.class, () ->
                http.getServerCodecModeSupport("<root status_code='200'><ServerCodecModeSupport>?</ServerCodecModeSupport></root>"));
        assertEquals(47984, http.getHttpsPort("<root status_code='200'/>"));
        assertEquals(47989, http.getExternalPort("<root status_code='200'/>"));
        assertEquals(65535, http.getHttpsPort("<root status_code='200'><HttpsPort>65535</HttpsPort></root>"));
        for (String value : new String[]{"invalid", "0", "-1", "65536"}) {
            assertThrows(IOException.class, () -> http.getHttpsPort("<root status_code='200'><HttpsPort>" + value + "</HttpsPort></root>"));
            assertThrows(IOException.class, () -> http.getExternalPort("<root status_code='200'><ExternalPort>" + value + "</ExternalPort></root>"));
        }
        assertThrows(org.xmlpull.v1.XmlPullParserException.class, () ->
                http.getCurrentGame("<root status_code='200'><state>SUNSHINE_SERVER_BUSY</state><currentgame>?</currentgame></root>"));
    }

    @Test public void preferVerifiedTunnelAndNeverPollOverlayAsLan() {
        ComputerDetails pc = new ComputerDetails();
        pc.localAddress = LAN;
        pc.manualAddress = VPN;
        assertArrayEquals(new AddressTuple[]{LAN, null}, ComputerManagerService.pollAddresses(pc, false));
        assertArrayEquals(new AddressTuple[]{VPN, LAN}, ComputerManagerService.pollAddresses(pc, true));
        pc.localAddress = VPN;
        assertArrayEquals(new AddressTuple[]{null, null}, ComputerManagerService.pollAddresses(pc, false));
        assertArrayEquals(new AddressTuple[]{VPN, null}, ComputerManagerService.pollAddresses(pc, true));
    }

    @Test public void recoveryUsesOnlyPhysicalNetworkOnMatchingLan() throws Exception {
        Context context = mock(Context.class);
        ConnectivityManager manager = mock(ConnectivityManager.class);
        when(context.getSystemService(ConnectivityManager.class)).thenReturn(manager);
        Network network = mock(Network.class);
        when(manager.getAllNetworks()).thenReturn(new Network[]{network});
        NetworkCapabilities caps = mock(NetworkCapabilities.class);
        when(manager.getNetworkCapabilities(network)).thenReturn(caps);
        when(caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)).thenReturn(true);
        when(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)).thenReturn(true);
        LinkProperties links = mock(LinkProperties.class);
        when(manager.getLinkProperties(network)).thenReturn(links);
        LinkAddress local = mock(LinkAddress.class);
        when(local.getAddress()).thenReturn(InetAddress.getByName("192.168.20.8"));
        when(local.getPrefixLength()).thenReturn(24);
        when(links.getLinkAddresses()).thenReturn(Collections.singletonList(local));
        LanAddress result = LanAddress.resolve(context, LAN);
        assertSame(network, result.network);
        assertEquals("192.168.20.255", result.broadcast.getHostAddress());
        assertThrows(IOException.class, () -> LanAddress.resolve(context, VPN));
        assertThrows(IOException.class, () -> LanAddress.resolve(context, new AddressTuple("192.168.21.4", 47989)));
        when(caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)).thenReturn(true);
        assertThrows(IOException.class, () -> LanAddress.resolve(context, LAN));
        when(caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)).thenReturn(false);
        when(caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)).thenReturn(true);
        assertThrows(IOException.class, () -> LanAddress.resolve(context, LAN));
    }

    @Test public void onlyPairedPhysicalAdapterUpdatesWakeMac() {
        ComputerDetails pc = new ComputerDetails();
        ComputerDetails response = new ComputerDetails();
        response.pairState = PairState.NOT_PAIRED;
        response.macAddress = "02:33:44:55:66:77";
        pc.update(ComputerManagerService.fromRoute(response, LAN));
        assertNull(pc.macAddress);
        response.pairState = PairState.PAIRED;
        response.macAddress = "02:01:02:03:04:05";
        pc.update(ComputerManagerService.fromRoute(response, LAN));
        assertEquals("02:01:02:03:04:05", pc.macAddress);
        response.macAddress = "02:33:44:55:66:77";
        pc.update(ComputerManagerService.fromRoute(response, VPN));
        assertEquals(VPN, pc.activeAddress);
        assertEquals("02:01:02:03:04:05", pc.macAddress);
    }

    @Test public void reconnectAddsOnlyAuthenticatedRouteToLanPairing() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        ComputerDetails lan = new ComputerDetails();
        lan.name = "Original";
        lan.uuid = "26770973-9437-4047-845e-53f628b91542";
        lan.localAddress = LAN;
        lan.macAddress = "02:01:02:03:04:05";
        lan.serverCert = new AndroidCryptoProvider(context).getClientCertificate();
        ComputerDatabaseManager db = new ComputerDatabaseManager(context);
        assertTrue(db.updateComputer(lan));
        db.close();

        var discovery = Robolectric.buildService(DiscoveryService.class).create();
        Shadows.shadowOf((Application) context).setComponentNameAndServiceForBindService(
                new ComponentName(context, DiscoveryService.class), discovery.get().onBind(new Intent()));
        var service = Robolectric.buildService(ComputerManagerService.class).create();
        var binder = (ComputerManagerService.ComputerManagerBinder) service.get().onBind(new Intent());
        ComputerDetails hint = new ComputerDetails();
        hint.uuid = lan.uuid;
        hint.httpsPort = 47984;
        ComputerDetails authenticated = new ComputerDetails();
        authenticated.name = "Desktop";
        authenticated.uuid = lan.uuid;
        authenticated.state = ComputerDetails.State.ONLINE;
        authenticated.pairState = PairState.NOT_PAIRED;
        authenticated.runningGameId = 1;
        authenticated.macAddress = "02:33:44:55:66:77";
        try (MockedStatic<OrbitVpnService> vpn = mockStatic(OrbitVpnService.class);
             MockedConstruction<NvHTTP> requests = mockConstruction(NvHTTP.class, (http, init) -> {
                 assertEquals(VPN, init.arguments().get(0));
                 if (init.arguments().get(3) == null) {
                     when(http.getComputerDetails(false)).thenReturn(hint);
                 } else {
                     assertEquals(lan.serverCert, init.arguments().get(3));
                     if (init.getCount() == 2) {
                         when(http.getPinnedComputerDetails()).thenThrow(new SSLPeerUnverifiedException("Different certificate"));
                     } else {
                         when(http.getPinnedComputerDetails()).thenReturn(authenticated);
                     }
                 }
             })) {
            vpn.when(OrbitVpnService::isDirectReady).thenReturn(true);
            assertThrows(SSLPeerUnverifiedException.class, () -> binder.restorePairedDirect(null));
            assertNull(binder.getComputer(lan.uuid).manualAddress);
            assertNull(binder.restorePairedDirect(null));
            authenticated.pairState = PairState.PAIRED;
            authenticated.uuid = "different-host";
            assertNull(binder.restorePairedDirect(null));
            assertNull(binder.getComputer(lan.uuid).manualAddress);
            authenticated.uuid = lan.uuid;
            assertThrows(java.io.IOException.class, () -> binder.restorePairedDirect("different-pc"));
            assertNull(binder.getComputer(lan.uuid).manualAddress);
            ComputerDetails linked = binder.restorePairedDirect(lan.uuid);
            assertEquals(VPN, linked.activeAddress);
            assertEquals(1, linked.runningGameId);
            for (NvHTTP http : requests.constructed()) verify(http, never()).getPairingManager();
        } finally {
            service.destroy();
            discovery.destroy();
        }
        db = new ComputerDatabaseManager(context);
        ComputerDetails saved = db.getComputerByUUID(lan.uuid);
        assertEquals(1, db.getAllComputers().size());
        assertEquals(VPN, saved.manualAddress);
        assertEquals(LAN, saved.localAddress);
        assertEquals(lan.macAddress, saved.macAddress);
        assertEquals(lan.serverCert, saved.serverCert);
        db.close();
    }
}
