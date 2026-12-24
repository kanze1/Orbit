package com.limelight;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.RouteInfo;
import android.os.Build;
import android.os.Process;

import com.limelight.binding.PlatformBinding;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.LimelightCryptoProvider;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import javax.net.SocketFactory;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509KeyManager;
import javax.net.ssl.X509TrustManager;

/** One mutually authenticated request on the selected network. Run off the UI thread. */
final class OrbitRecoveryClient {
    static final int PORT = 47995;
    static final int CHECK = 0, RESTART = 1, FORCE_RESTART = 2;
    private static final int CONNECT_MS = 3000, IO_MS = 5000;

    private OrbitRecoveryClient() {}

    static void send(Context context, ComputerDetails computer, int action, boolean direct) throws IOException {
        X509Certificate pin = computer.serverCert;
        if (pin == null) throw new IOException("请先与这台电脑配对。");
        try {
            Network network;
            String host;
            if (direct) {
                if (computer.manualAddress == null || !OrbitVpnService.HOST.equals(computer.manualAddress.address)) {
                    throw new IOException("这台电脑还没有保存异地直连地址。");
                }
                String key = OrbitVpnService.saved(context, computer.uuid);
                if (key == null || OrbitVpnService.stageFor(key) != OrbitVpnService.DIRECT) {
                    throw new IOException("尚未建立与电脑的 P2P 直连。");
                }
                network = directNetwork(context, key);
                host = OrbitVpnService.HOST;
            } else {
                ComputerDetails.AddressTuple endpoint = LanAddress.of(computer);
                network = LanAddress.resolve(context, endpoint).network;
                host = endpoint.address;
            }
            InetAddress address = InetAddress.getByAddress(OrbitInvite.privateV4(host));
            LimelightCryptoProvider client = PlatformBinding.getCryptoProvider(context);
            exchange(network.getSocketFactory(), new InetSocketAddress(address, PORT), pin,
                    client.getClientCertificate(), client.getClientPrivateKey(), action);
        } catch (SecurityException e) {
            throw new IOException("系统未允许 Orbit 使用所选网络。", e);
        }
    }

    // P2P may still be punching a hole when the first probe creates demand.
    // Bind even probes to this session's TUN. Never fall back to a default route.
    @SuppressWarnings("deprecation")
    static Network directNetwork(Context context, String key) throws IOException {
        String local = OrbitVpnService.localAddressFor(key);
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (local == null || manager == null) throw new IOException("Orbit VPN 尚未启动。");
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            // Android 11+ reports the owner UID to the VPN app itself.
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || (Build.VERSION.SDK_INT >= 30 && caps.getOwnerUid() != Process.myUid())) continue;
            LinkProperties link = manager.getLinkProperties(network);
            if (link == null) continue;
            for (LinkAddress address : link.getLinkAddresses()) {
                if (address.getPrefixLength() != 32 || !local.equals(address.getAddress().getHostAddress())) continue;
                for (RouteInfo route : link.getRoutes()) {
                    // API 33+ can also return exclusion and unreachable routes.
                    if (Build.VERSION.SDK_INT >= 33 && route.getType() != RouteInfo.RTN_UNICAST) continue;
                    if (route.getDestination().getPrefixLength() == 32 &&
                            OrbitVpnService.HOST.equals(route.getDestination().getAddress().getHostAddress())) {
                        return network;
                    }
                }
            }
        }
        throw new IOException("找不到 Orbit 的直连路由，请重新建立异地直连。");
    }

    static void exchange(SocketFactory network, InetSocketAddress address, X509Certificate pin,
                         X509Certificate client, PrivateKey key, int action) throws IOException {
        if (action != CHECK && action != RESTART && action != FORCE_RESTART) {
            throw new IOException("未知的恢复操作。");
        }
        if (client == null || key == null || pin == null) throw new IOException("配对凭据不完整，请重新配对。");
        SSLContext tls = tlsContext(pin, client, key);
        int status;
        boolean submitted = false;
        try (Socket tcp = network.createSocket()) {
            tcp.connect(address, CONNECT_MS);
            tcp.setSoTimeout(IO_MS);
            try (SSLSocket socket = (SSLSocket) tls.getSocketFactory().createSocket(
                    tcp, address.getAddress().getHostAddress(), address.getPort(), true)) {
                socket.setSoTimeout(IO_MS);
                socket.startHandshake();
                Certificate[] sent = socket.getSession().getLocalCertificates();
                if (sent == null || sent.length == 0 || !client.equals(sent[0])) {
                    throw new SSLException("恢复服务未请求配对证书。");
                }
                DataInputStream input = new DataInputStream(socket.getInputStream());
                if (readFrame(input) != '?') throw new IOException("无效的恢复服务问候帧。");
                OutputStream output = socket.getOutputStream();
                submitted = true;
                output.write(new byte[] {'O', 'R', 'B', '1', (byte) action});
                output.flush();
                status = readFrame(input);
            }
        } catch (IOException e) {
            if (submitted && action != CHECK) {
                throw new IOException("重启结果未知，请先检查电脑状态，避免重复操作。", e);
            }
            if (e instanceof SSLException) throw new IOException("未通过双向认证，请核对电脑与平板的配对和权限。", e);
            throw new IOException("电脑恢复服务未响应，请检查网络和电脑端的恢复设置。", e);
        }
        switch (status) {
            case 0: return;
            case 1: throw new IOException("电脑拒绝了请求，请检查这台平板的恢复权限。");
            case 2: throw new IOException("Windows 未能接受重启请求。");
            default: throw new IOException("恢复服务返回未知状态，请先检查电脑状态。");
        }
    }

    private static int readFrame(DataInputStream input) throws IOException {
        byte[] frame = new byte[5];
        input.readFully(frame);
        if (frame[0] != 'O' || frame[1] != 'R' || frame[2] != 'B' || frame[3] != '1') {
            throw new IOException("恢复协议不匹配。");
        }
        return frame[4] & 0xff;
    }

    private static SSLContext tlsContext(X509Certificate pin, X509Certificate client, PrivateKey key) throws IOException {
        // The pairing identity is self-signed. The system CA list is irrelevant on both sides.
        X509KeyManager identity = new X509KeyManager() {
            public String chooseClientAlias(String[] types, Principal[] issuers, Socket socket) { return "Orbit"; }
            public String chooseServerAlias(String type, Principal[] issuers, Socket socket) { return null; }
            public String[] getClientAliases(String type, Principal[] issuers) { return new String[]{"Orbit"}; }
            public String[] getServerAliases(String type, Principal[] issuers) { return null; }
            public X509Certificate[] getCertificateChain(String alias) { return new X509Certificate[]{client}; }
            public PrivateKey getPrivateKey(String alias) { return key; }
        };
        X509TrustManager trust = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException("Client only");
            }
            public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0 || !pin.equals(chain[0])) {
                    throw new CertificateException("Pairing certificate mismatch");
                }
                pin.checkValidity();
            }
        };
        try {
            SSLContext tls = SSLContext.getInstance("TLS");
            tls.init(new KeyManager[]{identity}, new TrustManager[]{trust}, null);
            return tls;
        } catch (GeneralSecurityException e) {
            throw new IOException("无法初始化恢复服务的安全连接。", e);
        }
    }
}
