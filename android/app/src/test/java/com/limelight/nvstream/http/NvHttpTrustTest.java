package com.limelight.nvstream.http;

import org.junit.Test;

import java.lang.reflect.Field;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;

import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSession;
import javax.net.ssl.X509TrustManager;

import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** The application interceptor in these tests runs before DNS, sockets or TLS. */
public class NvHttpTrustTest {
    private static NvHTTP host(X509Certificate pin) throws Exception {
        return new NvHTTP(new ComputerDetails.AddressTuple("127.0.0.1", 47989), 47984,
                "test", pin, mock(LimelightCryptoProvider.class));
    }

    private static Field field(String name) throws Exception {
        Field f = NvHTTP.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static OkHttpClient client(NvHTTP http, String name) throws Exception {
        return (OkHttpClient) field(name).get(http);
    }

    @Test public void pairingInstallsLeafForHandshakeAndHostnameVerification() throws Exception {
        NvHTTP http = host(null);
        X509TrustManager trust = (X509TrustManager) field("trustManager").get(http);
        OkHttpClient requests = client(http, "httpClientLongConnectTimeout");
        X509Certificate leaf = mock(X509Certificate.class), issuer = mock(X509Certificate.class);
        X509Certificate[] chain = {leaf, issuer};
        SSLSession session = mock(SSLSession.class);
        when(session.getPeerCertificates()).thenReturn(chain);
        assertThrows(SSLPeerUnverifiedException.class, () -> http.getPinnedServerInfo(false));
        assertThrows(SSLPeerUnverifiedException.class, () -> http.getPinnedComputerDetails());
        assertThrows(SSLPeerUnverifiedException.class, http::quitApp);
        assertThrows(CertificateException.class, () -> trust.checkServerTrusted(chain, "RSA"));

        http.setServerCert(leaf);
        trust.checkServerTrusted(new X509Certificate[]{leaf}, "RSA");
        trust.checkServerTrusted(chain, "RSA");
        assertTrue(requests.hostnameVerifier().verify("new-route", session));
        assertThrows(CertificateException.class, () -> trust.checkServerTrusted(new X509Certificate[0], "RSA"));

        // A matching issuer higher in the chain is not the paired leaf.
        http.setServerCert(issuer);
        assertThrows(CertificateException.class, () -> trust.checkServerTrusted(chain, "RSA"));
        assertFalse(requests.hostnameVerifier().verify("new-route", session));
    }

    @Test public void onlyDiscoveryCanUseHttpAndTlsFailuresNeverDowngrade() throws Exception {
        NvHTTP http = host(null);
        List<String> protocols = new ArrayList<>();
        for (String name : new String[]{"httpClientShortConnectTimeout", "httpClientLongConnectTimeout"}) {
            OkHttpClient intercepted = client(http, name).newBuilder().addInterceptor(chain -> {
                protocols.add(chain.request().url().scheme());
                if (chain.request().isHttps()) {
                    SSLHandshakeException mismatch = new SSLHandshakeException("Different host");
                    mismatch.initCause(new CertificateException());
                    throw mismatch;
                }
                return new Response.Builder().protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .request(chain.request()).body(ResponseBody.create("discovery", null)).build();
            }).build();
            field(name).set(http, intercepted);
        }
        assertEquals("discovery", http.getServerInfo(false));
        http.setServerCert(mock(X509Certificate.class));
        assertThrows(SSLHandshakeException.class, () -> http.getServerInfo(true));
        assertThrows(SSLHandshakeException.class, () -> http.getPinnedComputerDetails(false));
        assertEquals(java.util.Arrays.asList("http", "https", "https"), protocols);
    }

    @Test public void onlyManualPinEntryWaitsForUserAndRequestsCannotRedirect() throws Exception {
        NvHTTP http = host(null);
        for (String name : new String[]{"sessionClient", "httpClientLongConnectTimeout",
                "httpClientShortConnectTimeout", "manualPinClient"}) {
            OkHttpClient client = client(http, name);
            assertFalse(client.followRedirects());
            assertFalse(client.followSslRedirects());
            assertFalse(client.retryOnConnectionFailure());
            assertTrue(client.connectTimeoutMillis() > 0);
            assertEquals(name.equals("manualPinClient"), client.readTimeoutMillis() == 0);
            assertEquals(name.equals("manualPinClient"), client.callTimeoutMillis() == 0);
        }
    }
}
