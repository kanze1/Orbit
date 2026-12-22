package com.limelight;

import org.junit.Test;
import static org.junit.Assert.*;

public class OrbitInviteTest {
    private static final String QUERY = ":47989?pin=0013&passphrase=0123456789ABCDEF0123456789ABCDEF";

    @Test public void recognizesTrustedNetworkSyntaxAndPreservesLeadingZeros() {
        for (String host : new String[]{"10.126.126.1", "172.16.1.1", "172.31.1.1", "192.168.20.5"}) {
            OrbitInvite result = OrbitInvite.parse("art://" + host + QUERY + "&name=%E4%B8%AD%20PC");
            assertNotNull(result);
            assertEquals(host, result.address);
            assertEquals(47989, result.port);
            assertEquals("0013", result.pin);
            assertEquals("0123456789ABCDEF0123456789ABCDEF", result.passphrase);
        }
        assertNotNull(OrbitInvite.parse("art://10.0.0.1" + QUERY));
    }

    @Test public void requiresDedicatedAddressForDirectNetwork() {
        String secret = "0123456789ABCDEF".repeat(4);
        String suffix = QUERY + "&name=Orbit&direct=" + secret;
        assertEquals(secret, OrbitInvite.parse("art://10.126.126.1" + suffix).direct);
        assertNull(OrbitInvite.parse("art://192.168.1.1" + suffix));
        assertNull(OrbitInvite.parse("art://10.126.126.1" + suffix + "0"));
        assertNull(OrbitInvite.parse("art://10.126.126.1" + suffix.toLowerCase()));
    }

    @Test public void rejectsForeignAndAmbiguousAddresses() {
        for (String host : new String[]{"127.0.0.1", "172.15.255.255", "172.32.0.1", "8.8.8.8",
                "10.0.0.256", "10..0.1", "10.00.0.1", "10.1.1", "10.0.0.1@evil.com", "localhost",
                "[::1]", "10.0.0.1.", "192.168.1.1/..", "10.0.0.1:80/path"}) {
            assertNull(host, OrbitInvite.parse("art://" + host + QUERY));
        }
    }

    @Test public void rejectsNonOrbitCodesAndMalformedSecrets() {
        String good = "art://10.0.0.1" + QUERY;
        for (String bad : new String[]{null, "", good.replace("art:", "https:"), good + "&pin=0001",
                good + "#hi", good.replace("47989", "65536"), good.replace("47989", "0"),
                good.replace("0013", "a123"), good.substring(0, 46), good + "\n", good + "&name=%ZZ",
                good + "&name=" + new String(new char[512]).replace('\0', 'a')}) {
            assertNull(OrbitInvite.parse(bad));
        }
    }
}
