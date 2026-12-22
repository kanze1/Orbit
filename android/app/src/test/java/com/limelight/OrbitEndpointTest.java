package com.limelight;

import org.junit.Test;
import static org.junit.Assert.*;

public class OrbitEndpointTest {
    @Test public void acceptsOnlyOneNonLocalEndpoint() {
        assertEquals("", OrbitEndpoint.parse(""));
        assertEquals("udp://home.example:11010", OrbitEndpoint.parse("UDP://Home.Example:11010"));
        assertEquals("tcp://192.168.1.10:65535", OrbitEndpoint.parse("tcp://192.168.1.10:65535"));
        for (String bad : new String[]{"udp://127.0.0.1:1", "tcp://1.2.3.4:0", "udp://home.localhost:99",
                "udp://a.b:70000", "tcp://host.example:99\n[flags]", "tcp://a.b:80/path",
                "tcp://dreamlife.indevs.in:11010", "tcp://us01.225284.xyz:11010", "tcp://169.254.1.2:99"})
            assertNull(bad, OrbitEndpoint.parse(bad));
    }
}
