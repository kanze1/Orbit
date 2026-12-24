using System;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using Orbit.Engine;

namespace Orbit;

public partial class DisplayWindow : Window
{
    internal DisplayWindow(DisplayTopology display, int connected, VirtualDesktopState? state, string? unavailable)
    {
        InitializeComponent();
        MaxHeight = SystemParameters.WorkArea.Height;
        ShowSummary(Summary, display, connected);
        bool enabled = state?.Enabled == true;
        Change.Content = enabled ? "移除临时虚拟桌面" : "添加临时虚拟桌面";
        Badge.Text = state == null ? "未检测" : state.Conflict != null ? "需核对" : enabled ? "已添加" : "未添加";
        string? warning = unavailable ?? state?.Conflict;
        if (warning == null && (state?.Busy == true || connected > 0))
            warning = "仍有活动或暂停的会话。请先在原设备结束串流，再打开此页。";
        Hint.Text = warning ?? "保存会让 Apollo 重新加载应用列表。请在所有设备都已退出串流时操作，期间不要发起连接。";
        if (warning != null) Hint.Foreground = (Brush)FindResource("Accent");
        Change.IsEnabled = state != null && warning == null;
    }

    internal static void ShowSummary(TextBlock label, DisplayTopology display, int connected)
    {
        bool warn = !display.Verified || display.Screens <= 0 || (display.VirtualScreens > 0 && connected <= 0);
        label.Text = display.Describe(connected);
        label.Foreground = (Brush)label.FindResource(warn ? "Accent" : "Soft");
    }

    void Apply(object sender, RoutedEventArgs args) => DialogResult = true;
}

public partial class MainWindow
{
    int ConnectedCount => status.State == ApolloState.Ready ? status.Devices.Count(x => x.Connected) : -1;
    void DisplayStatus(DisplayTopology display, int connected) =>
        DisplayWindow.ShowSummary(DisplaySummary, display, connected);

    void DisplaySettings(object sender, RoutedEventArgs e) => OpenDisplaySettings();

    async void OpenDisplaySettings() => await Run(async () =>
    {
        VirtualDesktopState? state = null;
        string? unavailable = null;
        try
        {
            await LoadStatus();
        }
        catch (Exception ex) when (App.Recoverable(ex))
        {
            HostUnavailable(ex.Message);
            unavailable = ex.Message;
        }
        if (unavailable == null)
        {
            if (status.State == ApolloState.Ready)
            {
                try { state = await client.GetVirtualDesktopAsync(); }
                catch (Exception ex) when (App.Recoverable(ex)) { unavailable = ex.Message; }
            }
            else unavailable = "启动串流服务并登录 Apollo 后即可管理虚拟桌面。";
        }
        var dialog = new DisplayWindow(topology, ConnectedCount, state, unavailable) { Owner = this };
        if (dialog.ShowDialog() != true || state == null) return;
        bool enable = !state.Enabled;
        string action = enable ? "添加" : "移除";
        if (!Confirm($"{action} Apollo 中的「{ApolloClient.VirtualDesktopName}」？\n\n仅修改 Orbit 专用条目，保留现有 Desktop 和显示设置。Apollo 会重新加载应用列表，可能中断此时新发起的串流。请确认所有设备已退出串流，保存期间不发起连接。")) return;
        await client.SetVirtualDesktopAsync(enable);
        Say(enable ? "已添加临时虚拟桌面。可在平板的「画质调节」中选择虚拟扩展屏。" : "已移除 Orbit 专用应用条目。");
        await LoadStatus();
    });
}
