package com.limelight;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.ComputerDetails.AddressTuple;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;

/** A directly attached private IPv4 network. Never use DNS or the default VPN route. */
public final class LanAddress {
    public final Network network;
    public final InetAddress broadcast;

    private LanAddress(Network network, InetAddress broadcast) {
        this.network = network;
        this.broadcast = broadcast;
    }

    private static byte[] hostBytes(AddressTuple endpoint) {
        // The entire Orbit Direct subnet is reserved for virtual adapters.
        return endpoint == null ? null : hostBytes(endpoint.address);
    }

    private static byte[] hostBytes(String host) {
        return host == null || host.startsWith("10.126.126.") ? null : OrbitInvite.privateV4(host);
    }

    public static boolean isLanHost(String host) {
        return hostBytes(host) != null;
    }

    public static boolean isLanEndpoint(AddressTuple endpoint) {
        return hostBytes(endpoint) != null;
    }

    public static AddressTuple of(ComputerDetails computer) {
        AddressTuple local = computer.localAddress;
        return isLanEndpoint(local) ? local : null;
    }

    static InetAddress broadcastFor(int host, InetAddress local, int prefix) throws UnknownHostException {
        // /31 and /32 have no directed broadcast. A broader prefix than /8
        // cannot be contained within any private IPv4 range.
        if (!(local instanceof Inet4Address) || !local.isSiteLocalAddress() || prefix < 8 || prefix > 30) {
            return null;
        }
        int address = ByteBuffer.wrap(local.getAddress()).getInt();
        int mask = -1 << (32 - prefix);
        int subnet = address & mask;
        int broadcast = subnet | ~mask;
        if ((host & mask) != subnet || host == address || host == subnet || host == broadcast) return null;
        InetAddress result = InetAddress.getByAddress(ByteBuffer.allocate(4).putInt(broadcast).array());
        return result.isSiteLocalAddress() ? result : null;
    }

    // One-shot snapshot at the user's request. The default network can be Orbit's
    // VPN even while a Wi-Fi network reaches the PC directly.
    @SuppressWarnings("deprecation")
    public static LanAddress resolve(Context context, AddressTuple endpoint) throws IOException {
        byte[] target = hostBytes(endpoint);
        if (target == null) throw new IOException("请先在家通过局域网连接一次电脑。");
        int host = ByteBuffer.wrap(target).getInt();
        ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
        if (manager == null) throw new IOException("未能读取系统网络状态。");
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                    || caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                    || !(caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                         || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) continue;
            LinkProperties link = manager.getLinkProperties(network);
            if (link == null) continue;
            for (LinkAddress local : link.getLinkAddresses()) {
                InetAddress broadcast = broadcastFor(host, local.getAddress(), local.getPrefixLength());
                if (broadcast != null) return new LanAddress(network, broadcast);
            }
        }
        throw new IOException("当前网络与电脑不在同一网段，请连接家里的 Wi-Fi 或有线网络。");
    }
}
