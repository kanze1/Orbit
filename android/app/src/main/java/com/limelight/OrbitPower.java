package com.limelight;

import android.app.AlertDialog;
import android.content.Context;

import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.wol.WakeOnLanSender;

import java.io.IOException;
import java.util.ArrayList;

/** Power controls must work when neither the desktop stream nor Apollo responds. */
final class OrbitPower {
    private final PcView activity;
    private final ComputerDetails computer;

    OrbitPower(PcView activity, ComputerDetails computer) {
        this.activity = activity;
        this.computer = computer;
    }

    void show() {
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        if (computer.serverCert != null && LanAddress.of(computer) != null) {
            labels.add("局域网   ·   检查恢复连接");
            actions.add(() -> request(OrbitRecoveryClient.CHECK, false));
        }
        if (computer.serverCert != null && computer.manualAddress != null &&
                OrbitVpnService.HOST.equals(computer.manualAddress.address) && OrbitVpnService.hasProfile(activity, computer.uuid)) {
            labels.add("异地直连   ·   检查恢复连接");
            actions.add(() -> {
                String key = OrbitVpnService.saved(activity, computer.uuid);
                if (key == null) result("请先完成异地直连配对。");
                else OrbitDirect.connectRecovery(activity, key, () -> request(OrbitRecoveryClient.CHECK, true));
            });
            labels.add("忘记这台电脑的直连网络");
            actions.add(() -> new AlertDialog.Builder(activity)
                    .setTitle("忘记 " + computer.name + " 的直连网络？")
                    .setMessage("将断开这台电脑的直连。下次异地连接需重新扫码，局域网配对和其他电脑不受影响。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("忘记网络", (d, which) -> {
                        OrbitVpnService.forget(activity, computer.uuid);
                        activity.refreshCards();
                    }).show());
        }
        if (computer.state != ComputerDetails.State.ONLINE) {
            labels.add("局域网   ·   唤醒电脑");
            actions.add(this::wake);
        }
        labels.add("无法开机或完全卡死时");
        actions.add(() -> result("电脑端进入「后台与电源 → 平板重启电脑」授权当前平板。局域网或异地直连都可独立于串流检查恢复服务。"
                + "\n\n睡眠时可在同一家庭网络尝试唤醒。若 Windows 完全卡死，需使用独立的硬件复位设备或现场操作。停电后来电自启需在主板固件中设置。"));
        new AlertDialog.Builder(activity).setTitle(computer.name + "  ·  电源与恢复")
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .setNegativeButton("取消", null).show();
    }

    private void wake() {
        if (!WakeOnLanSender.hasWakeTarget(computer)) {
            result("请先在家通过局域网连接一次，保存电脑的网卡信息。");
            return;
        }
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            try {
                WakeOnLanSender.sendWolPacket(app, computer);
                activity.runOnUiThread(() -> result("已发送局域网唤醒包。电脑上线后，点电脑卡片连接。"));
            } catch (IOException e) {
                activity.runOnUiThread(() -> result(e.getMessage()));
            }
        }, "Orbit-Wake").start();
    }

    private boolean active() { return !activity.isFinishing() && !activity.isDestroyed(); }

    private void request(int action, boolean direct) {
        if (!active()) return;
        boolean checking = action == OrbitRecoveryClient.CHECK;
        AlertDialog progress = new AlertDialog.Builder(activity).setTitle(computer.name)
                .setMessage(checking ? "正在核对电脑和本机的重启权限…" : "正在发送重启请求…")
                .setCancelable(checking).show();
        Context app = activity.getApplicationContext();
        new Thread(() -> {
            try {
                OrbitRecoveryClient.send(app, computer, action, direct);
                activity.runOnUiThread(() -> {
                    if (!active() || !progress.isShowing()) return;
                    progress.dismiss();
                    if (checking) choose(direct);
                    else result("Windows 已收到请求。请等待电脑重新上线后再连接。");
                });
            } catch (IOException e) {
                activity.runOnUiThread(() -> {
                    if (!active() || !progress.isShowing()) return;
                    progress.dismiss();
                    result(e.getMessage() + (checking ? "\n\n未发送重启请求。请检查电脑端的「后台与电源 → 平板重启电脑」授权。" : ""));
                });
            }
        }, "Orbit-Recovery").start();
    }

    private void choose(boolean direct) {
        new AlertDialog.Builder(activity).setTitle(computer.name + (direct ? "  ·  异地直连" : "  ·  局域网"))
                .setMessage("已通过恢复服务验证。普通重启允许应用提示保存。仅在应用卡住、普通重启被阻止时使用强制重启。")
                .setPositiveButton("普通重启", (d, w) -> confirm(false, direct))
                .setNeutralButton("强制重启", (d, w) -> confirm(true, direct))
                .setNegativeButton("取消", null).show();
    }

    private void confirm(boolean force, boolean direct) {
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle((force ? "强制重启" : "重启") + "「" + computer.name + "」？")
                .setMessage(force ? "所有应用将被强制关闭，未保存的内容会丢失。确认现在执行？"
                        : "将中断当前串流和电脑上的任务。请先保存工作。")
                .setNegativeButton("取消", null)
                .setPositiveButton("验证身份并重启", (d, w) ->
                        activity.verifyRestart((force ? "强制重启 " : "重启 ") + computer.name,
                            () -> request(force ? OrbitRecoveryClient.FORCE_RESTART : OrbitRecoveryClient.RESTART, direct))).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus();
    }

    private void result(String message) {
        if (active()) new AlertDialog.Builder(activity).setTitle(computer.name + "  ·  电源与恢复")
                .setMessage(message).setPositiveButton("知道了", null).show();
    }
}
