using System.Threading.Tasks;
using Orbit.Engine;

namespace Orbit;

public partial class MainWindow
{
    async void OpenEncoderOptions() => await Run(async () =>
    {
        var settings = await client.ReadEncoderAsync();
        var motion = Drawing.Paused ? MotionMode.Still : shell?.Options.Motion ?? MotionMode.Smooth;
        var dialog = new ApolloOptions(settings, motion) { Owner = this };
        if (dialog.ShowDialog() != true || dialog.EncoderSelection is not { } next || next == settings.Current) return;
        var exclusive = next.Exclusive && !settings.Current.Exclusive
            ? "\n\n所有客户端将只保留目标屏。虚拟屏创建失败时，目标可能是物理屏。请在电脑旁验证恢复流程。" : "";
        if (!Confirm($"保存以下 Apollo 配置？\n\n{next.Label}\n{next.HostLabel}{exclusive}\n\n其他设置值会保留，文件注释可能被清除。Orbit 不会自动重启串流服务。")) return;
        await client.SaveEncoderAsync(settings, next);
        Say("编码和显示设置已保存并核对。请在空闲时手动重启 Apollo 后使用。");
    });

    Task GrantOptionsAsync(PairedDevice device) => Run(async () =>
    {
        var current = await client.GetAccessAsync(device.Uuid);
        var dialog = new ApolloOptions(device, current) { Owner = this };
        if (dialog.ShowDialog() != true || dialog.SelectedAccess == current) return;
        await client.SetAccessAsync(device.Uuid, current, dialog.SelectedAccess);
        await LoadStatus();
        Say($"已更新「{device.Name}」的设备权限。");
    });
}
