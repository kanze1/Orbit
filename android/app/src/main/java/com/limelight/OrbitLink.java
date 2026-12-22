package com.limelight;

import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** Presentation of a single native host snapshot. No discovery-node statistics. */
final class OrbitLink {
    // Values from EasyTier common.proto NatType, for the desktop's UDP network.
    private static final String[] NAT = {"未知", "开放", "无端口转换", "完全锥形", "受限锥形",
            "端口受限", "对称", "对称防火墙", "对称递增", "对称递减"};

    // network/src/lib.rs Report = [stage, RTT microseconds, loss percent, protocol, NAT, IP version].
    static String describe(long[] report, boolean verified) {
        if (report == null) return "连接状态未知";
        int nat = (int) report[4];
        String host = "电脑 NAT " + (nat >= 0 && nat < NAT.length ? NAT[nat] : "未知");
        switch ((int) report[0]) {
            case OrbitVpnService.STARTING: return "正在启动 VPN";
            case OrbitVpnService.DISCOVERING: return "正在连接发现节点";
            case OrbitVpnService.WAITING_FOR_HOST: return "等待电脑上线";
            case OrbitVpnService.PUNCHING: return "正在建立直连 · " + host;
            case OrbitVpnService.DIRECT:
                if (!verified) return "正在检查串流服务 · " + host;
                String protocol = report[3] == 1 ? "UDP" : report[3] == 2 ? "TCP" : "协议未知";
                if (report[5] == 4 || report[5] == 6) protocol += " / IPv" + report[5];
                String rtt = report[1] <= 0 ? "未知" : String.format(Locale.ROOT, "%.2f ms", report[1] / 1000d);
                String loss = report[2] < 0 ? "未知" : report[2] + "%";
                return "P2P " + protocol + " · RTT " + rtt + " · 探测丢包 " + loss + "\n" + host;
            default: return "直连服务不可用";
        }
    }

    static boolean idleExpired(long stoppedAt, int minutes, long now) {
        return minutes > 0 && stoppedAt >= 0 && now - stoppedAt >= TimeUnit.MINUTES.toMillis(minutes);
    }
}
