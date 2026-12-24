package com.limelight;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.VpnService;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Spinner;
import android.view.View;
import java.util.Arrays;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;

/** A permission request and its pending pair are owned by the initiating activity. */
final class OrbitDirect {
    static final String HOST = "10.126.126.1";
    private static final int GRANT = 6192;
    static final long CONNECT_WINDOW_MS = 45000;
    static final int STATUS_INTERVAL_MS = 500;
    private static final int APOLLO_TIMEOUT_MS = 1000;
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final ExecutorService probes = Executors.newSingleThreadExecutor();
    private static final WeakHashMap<Activity, OrbitDirect> pending = new WeakHashMap<>();
    private final String secret;
    private final Runnable connected;
    private final boolean recovery;
    private boolean ownsTunnel;
    private AlertDialog dialog;
    private long deadline;

    private OrbitDirect(String key, Runnable ready, boolean recovery) {
        secret = key;
        connected = ready;
        this.recovery = recovery;
    }

    static void connect(Activity activity, String key, Runnable ready) {
        connect(activity, key, ready, false);
    }

    static void connectRecovery(Activity activity, String key, Runnable ready) {
        connect(activity, key, ready, true);
    }

    private static void connect(Activity activity, String key, Runnable ready, boolean recovery) {
        if (pending.containsKey(activity)) return;
        OrbitDirect op = new OrbitDirect(key, ready, recovery);
        pending.put(activity, op);
        Intent ask = VpnService.prepare(activity);
        if (ask != null) activity.startActivityForResult(ask, GRANT);
        else op.start(activity);
    }

    static boolean onResult(Activity activity, int request, int result) {
        if (request != GRANT) return false;
        OrbitDirect op = pending.get(activity);
        if (op == null) return true;
        if (result == Activity.RESULT_OK) op.start(activity);
        else {
            close(activity);
            show(activity, "未获 VPN 授权，可继续使用局域网连接");
        }
        return true;
    }

    static void close(Activity activity) {
        OrbitDirect op = pending.remove(activity);
        if (op != null && op.dialog != null) op.dialog.dismiss();
    }

    static void abandon(Activity activity) {
        OrbitDirect op = pending.get(activity);
        if (op != null && op.dialog != null) op.cancel(activity);
        else close(activity);
    }

    private void start(Activity activity) {
        ownsTunnel = !OrbitVpnService.activeFor(secret);
        OrbitVpnService.connect(activity, secret);
        dialog = new AlertDialog.Builder(activity).setTitle("正在建立直连")
            .setMessage("正在启动 Orbit VPN…")
            .setNegativeButton("取消连接", (d, which) -> cancel(activity))
            .setOnCancelListener(d -> cancel(activity)).show();
        deadline = SystemClock.elapsedRealtime() + CONNECT_WINDOW_MS;
        probe(activity);
    }

    private void cancel(Activity a) {
        if (pending.get(a) != this) return;
        close(a);
        if (ownsTunnel) OrbitVpnService.disconnect(a);
    }

    private static String describe(int stage, boolean timeout) {
        switch (stage) {
            case OrbitVpnService.STARTING:
                return timeout ? "虚拟网卡启动超时。请检查系统 VPN 权限。" : "正在启动 Orbit VPN";
            case OrbitVpnService.DISCOVERING:
                return timeout ? "未能连接发现节点。请检查网络和备用节点设置，内置节点使用 TCP 11010 端口。"
                        : "正在连接发现节点";
            case OrbitVpnService.WAITING_FOR_HOST:
                return timeout ? "已连接发现节点，未找到电脑。请确认电脑已开机并启用异地直连。若重置过密钥，请重新扫码。"
                        : "已连接发现节点，正在寻找电脑";
            case OrbitVpnService.PUNCHING:
                return timeout ? "已发现电脑，但未建立 P2P 直连。请检查两端网络是否允许 UDP 通信。"
                        : "已发现电脑，正在建立 P2P 连接";
            case OrbitVpnService.DIRECT:
                return timeout ? "P2P 已连通，电脑串流服务未响应。请检查 Apollo 服务和私网防火墙。"
                        : "P2P 已连通，正在检查电脑串流服务";
            default:
                return "Orbit VPN 启动失败或已断开。请检查 VPN 授权与虚拟网卡。";
        }
    }

    static boolean probeHost(String secret) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, 47989), APOLLO_TIMEOUT_MS);
            return OrbitVpnService.stageFor(secret) == OrbitVpnService.DIRECT;
        } catch (IOException unreachable) {
            return false;
        }
    }

    // Apollo may have crashed. Signal traffic demand to EasyTier using only
    // the recovery port, then let the authenticated client check the service.
    private boolean recoveryRoute(Activity activity, int stage) {
        if (stage == OrbitVpnService.PUNCHING) {
            try (Socket socket = OrbitRecoveryClient.directNetwork(activity, secret).getSocketFactory().createSocket()) {
                socket.connect(new InetSocketAddress(HOST, OrbitRecoveryClient.PORT), APOLLO_TIMEOUT_MS);
            } catch (IOException offline) {
                return false;
            }
        }
        return OrbitVpnService.stageFor(secret) == OrbitVpnService.DIRECT;
    }

    private void probe(Activity activity) {
        if (pending.get(activity) != this) return;
        probes.execute(() -> {
            int stage = OrbitVpnService.stageFor(secret);
            // The first TCP SYN after discovery signals demand to EasyTier.
            // P2P-only blocks forwarding before the route is direct. Confirm
            // the actual route again after connect, even for an existing VPN.
            boolean ready = (stage == OrbitVpnService.PUNCHING || stage == OrbitVpnService.DIRECT)
                    && (recovery ? recoveryRoute(activity, stage) : probeHost(secret));
            ui.post(() -> {
                if (pending.get(activity) != this) return;
                long left = deadline - SystemClock.elapsedRealtime();
                if (ready && (recovery ? OrbitVpnService.activeFor(secret) : OrbitVpnService.markReachable(activity, secret))) {
                    close(activity);
                    connected.run();
                } else if (stage == OrbitVpnService.FAILED || left <= 0) {
                    cancel(activity);
                    new AlertDialog.Builder(activity).setTitle("未能连接电脑")
                        .setMessage(describe(stage, true) + (recovery ? "\n\n未发送重启请求。请确认电脑仍在运行，且 Orbit Direct 已启动。" :
                            "\n\n在家可直接点「我的电脑」下的「连接桌面」。首次配对请扫「01 局域网」码。"))
                        .setPositiveButton("知道了", null).show();
                } else {
                    dialog.setMessage(describe(stage, false) + "   ·   " + ((left + 999) / 1000)
                            + " 秒\n\n在家可直接点已配对的电脑，无需 VPN。");
                    ui.postDelayed(() -> probe(activity), Math.min(left, STATUS_INTERVAL_MS));
                }
            });
        });
    }

    static void manage(PcView activity, BiConsumer<String, String> onReady) {
        OrbitDirectProfiles profiles = OrbitDirectProfiles.get(activity);
        boolean active = OrbitVpnService.isStarted();
        String key = profiles.managedKey(OrbitVpnService.currentNetwork());
        String expected = profiles.ownerOf(key);
        Runnable verify = () -> onReady.accept(expected, key);
        AlertDialog.Builder b = new AlertDialog.Builder(activity).setTitle("异地直连")
            .setNeutralButton("连接设置", (d, w) -> settings(activity))
            .setNegativeButton("关闭", null);
        if (active) {
            b.setMessage("正在读取电脑链路…")
                .setNegativeButton("断开", (d, w) -> OrbitVpnService.disconnect(activity));
            if (key != null) b.setPositiveButton("重新检测", (d, w) -> connect(activity, key, verify));
        } else if (key != null) {
            String action = expected == null ? "验证旧版网络" : "连接";
            String intro = expected == null ? "旧版网络需先核对电脑的配对身份，验证后即可点对应卡片连接。" : "使用这台电脑已保存的网络。";
            b.setMessage(intro + "公共节点只协助发现，视频只走 P2P。系统 VPN 将切换为 Orbit，仅路由本应用到这台电脑的流量。")
                .setPositiveButton(action, (d, w) -> connect(activity, key, verify));
        } else if (profiles.hasAny()) {
            b.setMessage("请在「我的电脑」中点击要连接的那台电脑。每台电脑仅使用自己的直连网络。");
        } else {
            b.setMessage("在电脑端开启「异地直连」，再用平板扫描直连二维码。公共节点只协助发现，无法直连时不转发视频。");
        }
        AlertDialog dialog = b.show();
        if (active) {
            Runnable unsubscribe = OrbitVpnService.observeStatus(text -> {
                if (dialog.isShowing()) dialog.setMessage(text + "\n\n重新检测可核对已配对电脑的身份。");
            });
            dialog.setOnDismissListener(d -> unsubscribe.run());
        }
    }

    private static void settings(PcView activity) {
        View panel = activity.getLayoutInflater().inflate(R.layout.orbit_link, null);
        Spinner idle = panel.findViewById(R.id.link_idle);
        Spinner mtu = panel.findViewById(R.id.link_mtu);
        EditText endpoint = panel.findViewById(R.id.link_endpoint);
        if (android.os.Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            View notify = panel.findViewById(R.id.link_notify);
            notify.setVisibility(View.VISIBLE);
            notify.setOnClickListener(v -> {
                Intent intent = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, activity.getPackageName());
                activity.startActivity(intent);
            });
        }
        Integer[] minutes = {0, 5, 15, 30, 60};
        Integer[] sizes = {1380, 1360, 1320};
        idle.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"保持连接", "5 分钟", "15 分钟", "30 分钟", "60 分钟"}));
        mtu.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_spinner_dropdown_item, sizes));
        idle.setSelection(Arrays.asList(minutes).indexOf(OrbitVpnService.idleMinutes(activity)));
        mtu.setSelection(Arrays.asList(sizes).indexOf(OrbitVpnService.mtu(activity)));
        endpoint.setText(OrbitVpnService.customPeer(activity));
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("连接设置").setView(panel)
                .setNegativeButton("取消", null).setPositiveButton("保存", null).create();
        if (OrbitDirectProfiles.get(activity).hasAny()) dialog.setButton(AlertDialog.BUTTON_NEUTRAL,
            "忘记全部网络", (android.content.DialogInterface.OnClickListener) (d,w) ->
            new AlertDialog.Builder(activity).setTitle("断开并忘记全部直连网络？")
                .setMessage("所有电脑下次使用异地直连都需重新扫码。局域网配对仍保留。")
                .setNegativeButton("取消", null).setPositiveButton("忘记全部", (confirm, which) -> {
                    OrbitVpnService.forget(activity);
                    activity.refreshCards();
                }).show());
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String peer = OrbitEndpoint.parse(endpoint.getText().toString().trim());
            if (peer == null) {
                endpoint.setError("请填写有效且未内置的 tcp://主机:端口 或 udp://主机:端口");
                return;
            }
            OrbitVpnService.setIdleMinutes(activity, minutes[idle.getSelectedItemPosition()]);
            OrbitVpnService.setMtu(activity, sizes[mtu.getSelectedItemPosition()]);
            OrbitVpnService.setCustomPeer(activity, peer);
            dialog.dismiss();
            show(activity, "已保存，MTU 与备用节点在下次连接时生效");
        });
    }

    private static void show(Activity a, String text) {
        Toast.makeText(a, text, Toast.LENGTH_LONG).show();
    }
}

