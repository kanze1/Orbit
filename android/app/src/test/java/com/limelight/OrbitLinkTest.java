package com.limelight;

import org.junit.Test;

import static org.junit.Assert.*;

public class OrbitLinkTest {
    @Test public void onlyTheVerifiedHostDisplaysProbeStatistics() {
        long[] host = {OrbitVpnService.DIRECT, 12340, 2, 1, 5, 6};
        String text = OrbitLink.describe(host, true);
        assertTrue(text.contains("P2P UDP / IPv6"));
        assertTrue(text.contains("12.34 ms"));
        assertTrue(text.contains("探测丢包 2%"));
        assertTrue(text.contains("电脑 NAT 端口受限"));
        assertFalse(OrbitLink.describe(host, false).contains("RTT"));
        assertFalse(OrbitLink.describe(host, false).contains("IPv6"));
        host[5] = 4;
        assertTrue(OrbitLink.describe(host, true).contains("P2P UDP / IPv4"));
        host[0] = OrbitVpnService.PUNCHING;
        assertFalse(OrbitLink.describe(host, true).contains("RTT"));
        host[0] = OrbitVpnService.WAITING_FOR_HOST;
        assertFalse(OrbitLink.describe(host, true).contains("NAT"));
    }

    @Test public void missingSamplesDoNotImplyZeroLatencyOrLoss() {
        String text = OrbitLink.describe(new long[]{OrbitVpnService.DIRECT, -1, -1, -1, 0, -1}, true);
        assertFalse(text.contains("%"));
        assertFalse(text.contains("ms"));
        assertTrue(text.contains("协议未知"));
        assertFalse(text.contains("IPv"));
        assertTrue(text.contains("NAT 未知"));
    }

    @Test public void idleTimerStartsAtGameStopAndCanBeDisabled() {
        long stopped = 2000;
        long end = stopped + 5 * 60_000L;
        assertFalse(OrbitLink.idleExpired(-1, 5, end));
        assertFalse(OrbitLink.idleExpired(stopped, 0, end));
        assertFalse(OrbitLink.idleExpired(stopped, 5, end - 1));
        assertTrue(OrbitLink.idleExpired(stopped, 5, end));
    }
}
