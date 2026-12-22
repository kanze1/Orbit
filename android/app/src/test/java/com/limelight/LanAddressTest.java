package com.limelight;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.ComputerDetails.AddressTuple;

import org.junit.Test;

import java.net.InetAddress;
import java.nio.ByteBuffer;

import static org.junit.Assert.*;

public class LanAddressTest {
    @Test public void acceptsOnlyLocalNumericAddressesIndependentOfMac() {
        ComputerDetails pc = new ComputerDetails();
        pc.remoteAddress = pc.manualAddress = pc.activeAddress = new AddressTuple("192.168.2.20", 47989);
        assertNull(LanAddress.of(pc));
        for (String ip : new String[]{"10.126.126.1", "10.126.126.99", "localhost", "home.lan",
                "8.8.8.8", "192.168.02.20", "192.168.2.-1", "192.168.2.3a", "192.168.2.256", "::1"}) {
            pc.localAddress = new AddressTuple(ip, 47989);
            assertNull(ip, LanAddress.of(pc));
        }
        pc.localAddress = new AddressTuple("192.168.2.20", 47989);
        assertSame(pc.localAddress, LanAddress.of(pc));
    }

    @Test public void derivesOnlyPrivateOnLinkDirectedBroadcastFromActualPrefix() throws Exception {
        InetAddress local = InetAddress.getByName("192.168.20.66");
        int host = ByteBuffer.wrap(OrbitInvite.privateV4("192.168.20.80")).getInt();
        assertEquals("192.168.21.255", LanAddress.broadcastFor(host, local, 23).getHostAddress());
        assertEquals("192.168.20.127", LanAddress.broadcastFor(host, local, 26).getHostAddress());
        for (int prefix : new int[]{0, 8, 15, 28, 31, 32}) {
            assertNull(LanAddress.broadcastFor(host, local, prefix));
        }
        for (String ip : new String[]{"192.168.20.64", "192.168.20.66", "192.168.20.127",
                "192.168.20.128", "192.168.21.70"}) {
            assertNull(LanAddress.broadcastFor(ByteBuffer.wrap(OrbitInvite.privateV4(ip)).getInt(), local, 26));
        }
    }
}
