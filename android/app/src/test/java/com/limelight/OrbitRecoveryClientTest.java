package com.limelight;

import com.limelight.nvstream.http.ComputerDetails;

import org.bouncycastle.asn1.x500.X500Name;
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javax.net.SocketFactory;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

import static org.junit.Assert.*;

/** Loopback only. Ephemeral certificates, no installed services or power operations. */
public class OrbitRecoveryClientTest {
    private static SSLContext server;
    private static KeyPair client;
    private static X509Certificate clientCert, serverCert;

    private static X509Certificate certificate(KeyPair pair, String name) throws Exception {
        X500Name subject = new X500Name("CN=" + name);
        long now = System.currentTimeMillis();
        return new JcaX509CertificateConverter().getCertificate(new JcaX509v3CertificateBuilder(
                subject, BigInteger.ONE, new Date(now - 60000), new Date(now + 3600000), subject, pair.getPublic())
                .build(new JcaContentSignerBuilder("SHA256withRSA").build(pair.getPrivate())));
    }

    @BeforeClass public static void setUp() throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        client = generator.generateKeyPair();
        clientCert = certificate(client, "Tablet");
        KeyPair host = generator.generateKeyPair();
        serverCert = certificate(host, "Desktop");
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null);
        store.setKeyEntry("test", host.getPrivate(), new char[0], new X509Certificate[]{serverCert});
        store.setCertificateEntry("tablet", clientCert);
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, new char[0]);
        TrustManagerFactory trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        server = SSLContext.getInstance("TLS");
        server.init(keys.getKeyManagers(), trust.getTrustManagers(), null);
    }

    private static IOException roundTrip(int action, X509Certificate pin, boolean mutual,
                                         String hello, String reply) throws Exception {
        try (SSLServerSocket listener = (SSLServerSocket) server.getServerSocketFactory()
                .createServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            listener.setNeedClientAuth(mutual);
            listener.setSoTimeout(5000);
            FutureTask<Void> host = new FutureTask<>(() -> {
                try (SSLSocket socket = (SSLSocket) listener.accept()) {
                    socket.setSoTimeout(5000);
                    if (!pin.equals(serverCert)) {
                        assertThrows(IOException.class, socket::startHandshake);
                        return null;
                    }
                    socket.startHandshake();
                    DataInputStream input = new DataInputStream(socket.getInputStream());
                    if (mutual) {
                        assertEquals(clientCert, socket.getSession().getPeerCertificates()[0]);
                        socket.getOutputStream().write(hello.getBytes(StandardCharsets.US_ASCII));
                        if ("ORB1?".equals(hello)) {
                            byte[] frame = new byte[5];
                            input.readFully(frame);
                            assertArrayEquals(new byte[]{'O', 'R', 'B', '1', (byte) action}, frame);
                            if (reply == null) return null;
                            socket.getOutputStream().write(reply.getBytes(StandardCharsets.US_ASCII));
                        }
                    }
                    assertEquals("no further requests", -1, input.read());
                }
                return null;
            });
            new Thread(host, "Test recovery peer").start();
            IOException failure = null;
            try {
                OrbitRecoveryClient.exchange(SocketFactory.getDefault(),
                        (InetSocketAddress) listener.getLocalSocketAddress(), pin, clientCert, client.getPrivate(), action);
            } catch (IOException e) {
                failure = e;
            }
            host.get(10, TimeUnit.SECONDS);
            return failure;
        }
    }

    @Test public void acceptsOnlyExplicitSuccessForEachAction() throws Exception {
        for (int action = 0; action <= 2; action++) {
            assertNull(roundTrip(action, serverCert, true, "ORB1?", "ORB1\0"));
        }
    }

    @Test public void requiresExactHostAndClientAuthentication() throws Exception {
        assertNotNull(roundTrip(1, clientCert, true, "ORB1?", null));
        assertNotNull(roundTrip(1, serverCert, false, "ORB1?", null));
    }

    @Test public void refusesWrongGreetingAndInvalidActions() throws Exception {
        assertNotNull(roundTrip(1, serverCert, true, "ORB2?", null));
        assertNotNull(roundTrip(1, serverCert, true, "ORB1!", null));
        assertThrows(IOException.class, () -> OrbitRecoveryClient.exchange(null, null,
                serverCert, clientCert, client.getPrivate(), 257));
    }

    @Test public void reportsRefusalAndOperatingSystemFailure() throws Exception {
        assertTrue(roundTrip(1, serverCert, true, "ORB1?", "ORB1\1").getMessage().contains("拒绝"));
        assertTrue(roundTrip(2, serverCert, true, "ORB1?", "ORB1\2").getMessage().contains("Windows"));
        assertNotNull(roundTrip(0, serverCert, true, "ORB1?", "ORB1\3"));
    }

    @Test public void noSuccessOrRetryOnLostOrInvalidAcknowledgement() throws Exception {
        for (String reply : new String[]{null, "ORB2\0"}) {
            assertTrue(roundTrip(1, serverCert, true, "ORB1?", reply).getMessage().contains("结果未知"));
        }
    }

    @Test public void rejectsUnpairedOrMissingRoutesBeforeNetworkAccess() {
        ComputerDetails pc = new ComputerDetails();
        assertThrows(IOException.class, () -> OrbitRecoveryClient.send(null, pc, 1, false));
        pc.serverCert = serverCert;
        pc.localAddress = new ComputerDetails.AddressTuple("10.126.126.1", 47989);
        assertThrows(IOException.class, () -> OrbitRecoveryClient.send(null, pc, 1, false));
        pc.manualAddress = new ComputerDetails.AddressTuple("192.168.50.10", 47989);
        assertThrows(IOException.class, () -> OrbitRecoveryClient.send(null, pc, 1, true));
    }
}
