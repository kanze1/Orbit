package com.limelight.nvstream.wol;

import android.content.Context;

import com.limelight.LanAddress;
import com.limelight.nvstream.http.ComputerDetails;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.util.Arrays;

/** Sends one WoL magic packet to the physical LAN's directed broadcast address. */
public final class WakeOnLanSender {
    private static final int WOL_PORT = 9;
    private static final int MAC_BYTES = 6;
    private static final int MAGIC_REPETITIONS = 16;
    private static final String NO_TARGET = "请先在家通过局域网连接一次，保存电脑的网卡信息。";

    private WakeOnLanSender() {}

    public static boolean hasWakeTarget(ComputerDetails computer) {
        return computer.serverCert != null && ComputerDetails.isWakeMac(computer.macAddress)
                && LanAddress.of(computer) != null;
    }

    public static void sendWolPacket(Context context, ComputerDetails computer) throws IOException {
        ComputerDetails.AddressTuple endpoint = LanAddress.of(computer);
        String mac = computer.macAddress;
        if (computer.serverCert == null || endpoint == null || !ComputerDetails.isWakeMac(mac)) {
            throw new IOException(NO_TARGET);
        }
        LanAddress link = LanAddress.resolve(context, endpoint);
        byte[] payload = createWolPayload(mac);
        try (DatagramSocket socket = new DatagramSocket()) {
            link.network.bindSocket(socket);
            socket.setBroadcast(true);
            socket.send(new DatagramPacket(payload, payload.length, link.broadcast, WOL_PORT));
        } catch (IOException | SecurityException failure) {
            throw new IOException("未能发送唤醒包，请检查家庭网络与本地网络访问权限。", failure);
        }
    }

    static byte[] createWolPayload(String mac) {
        byte[] payload = new byte[MAC_BYTES * (1 + MAGIC_REPETITIONS)];
        Arrays.fill(payload, 0, MAC_BYTES, (byte)0xff);
        String[] octets = mac.split(":");
        for (int i = 0; i < MAC_BYTES; ++i) {
            payload[MAC_BYTES + i] = (byte)Integer.parseInt(octets[i], 16);
        }
        for (int i = MAC_BYTES * 2; i < payload.length; i += MAC_BYTES) {
            System.arraycopy(payload, MAC_BYTES, payload, i, MAC_BYTES);
        }
        return payload;
    }
}
