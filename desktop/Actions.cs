using System;
using System.Diagnostics;
using System.IO;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using Orbit.Engine;

namespace Orbit;

public partial class MainWindow
{
    void Licenses(object sender, RoutedEventArgs args)
    {
        const string notice = "Orbit  © 2026 kanze1\n\n本程序按 GNU GPL 第 3 版分发，允许按许可修改和再分发，不提供担保。第三方组件保留各自许可。\n\n源码与构建说明\nhttps://github.com/kanze1/Orbit\n\n打开本机许可文件夹？";
        if (MessageBox.Show(this, notice, "Orbit · 开源许可", MessageBoxButton.YesNo,
            MessageBoxImage.Information) != MessageBoxResult.Yes) return;
        var folder = Path.Combine(AppContext.BaseDirectory, "Notices");
        if (!Directory.Exists(folder)) { Say("当前目录缺少安装包的 Notices 文件夹，请查看源码仓库。"); return; }
        try { Process.Start(new ProcessStartInfo(folder) { UseShellExecute = true })?.Dispose(); }
        catch (System.ComponentModel.Win32Exception ex) { Say(ex.Message); }
    }

    async void Act(object sender, RoutedEventArgs args) => await Run(async () =>
    {
        if (status.State == ApolloState.Offline && !ApolloSetup.Installed)
        {
            if (!Confirm("安装 Apollo 0.4.6 并启用开机服务？\n\n首次使用将从 GitHub 的 ClassicOldSong/Apollo 下载约 17 MB。官方安装程序未签名，运行前会核对 SHA-256。它会安装 SudoVDA 虚拟显示驱动及其受信任根、发布者证书，运行虚拟手柄安装脚本，并修改 PATH 和防火墙。\n\nOrbit 将管理页限制到本机，串流仅允许私网来源。取消可保持现状。")) return;
            Say("正在准备串流引擎，请完成 Windows 权限和驱动提示并等待下载校验。");
            await App.Elevated("--install-apollo");
            Say("引擎安装完成。若服务正在启动，请稍后刷新。");
        }
        else if (status.State == ApolloState.Offline && ServiceStatus.Read("ApolloService").Stopped)
        {
            if (!Confirm("启动 Apollo 服务，允许已配对设备重新连接这台电脑？")) return;
            await App.Elevated("--start-apollo");
            Say("已启动 Apollo，串流引擎正在准备。");
        }
        else if (status.State == ApolloState.SetupRequired)
        {
            await client.InitializeAsync();
            Say("已生成本机凭据。配对前请确认二维码仅对可信设备可见。");
        }
        else if (status.State == ApolloState.LoginRequired)
        {
            await client.LoginAsync(UserName.Text, Password.Password);
            Password.Clear(); Say("本机管理账户已连接。");
        }
        else if (status.State == ApolloState.Ready && direct && !DirectNetwork.Online)
        {
            if (!Confirm("启用 Orbit Direct 自动启动服务及 Wintun 虚拟网卡？\n\n缺少组件时将从 GitHub 的 EasyTier/EasyTier 下载约 33 MB，校验后只提取服务程序、命令行工具和 Wintun。将连接公共发现节点 dreamlife.indevs.in 和 us01.225284.xyz，节点可见连接元数据。视频只走直连。专用网段为 10.126.126.0/24。重置密钥后需要重新扫码。")) return;
            Say("正在准备直连组件，请等待下载和校验完成。");
            await App.Elevated("--enable-direct");
            Say("正在等待虚拟网卡就绪…");
            Say(await DirectNetwork.WaitForAddressAsync() ? "网卡已就绪，可以生成配对码。" : "服务已启动，尚未获得虚拟地址。请检查后台与电源。");
        }
        else if (status.State == ApolloState.Ready && (direct || selected != null))
        {
            HideCode();
            ShowCode(await client.CreatePairingAsync(direct ? DirectNetwork.Host : selected!));
            return;
        }
        await LoadStatus();
    });

    void SwitchMode(object sender, RoutedEventArgs args) => SelectMode(sender == Wan);
    internal void SelectMode(bool remote)
    {
        if (direct == remote || !Body.IsEnabled) return;
        bool hadCode = expires != null;
        direct = remote;
        HideCode(); Render();
        Say(hadCode ? "切换方式不撤销已生成的口令。生成新口令会让旧口令失效。" : "视频在设备之间直接传输。");
    }
    async void Refresh(object sender, RoutedEventArgs args) => await Run(async () => { await LoadStatus(); Say("已刷新主机和设备状态。"); });
    async void DisableDirect(object sender, RoutedEventArgs args)
    {
        if (!Confirm("停止并卸载 Orbit Direct 服务、删除本机组网密钥？所有已接入平板都需要重新配置异地直连。")) return;
        await Run(async () => { HideCode(); await App.Elevated("--disable-direct"); await LoadStatus(); Say("直连已关闭。再次开启时将生成新密钥。"); });
    }
    void SelectAddress(object sender, RoutedEventArgs args)
    {
        var menu = new ContextMenu { PlacementTarget = ChangeIp };
        foreach (var addr in addresses)
        {
            var entry = new MenuItem { Header = $"{addr.label}   {addr.ip}", IsChecked = selected == addr.ip };
            entry.Click += (_, _) => { selected = addr.ip; HideCode(); Render(); };
            menu.Items.Add(entry);
        }
        menu.IsOpen = true;
    }
    void ToggleAnimation(object sender, RoutedEventArgs args)
    {
        ApplyMotion(!Drawing.Paused ? MotionMode.Still :
            shell?.Options.Motion == MotionMode.Economy ? MotionMode.Economy : MotionMode.Smooth);
    }
    internal void ApplyMotion(MotionMode motion)
    {
        Drawing.FramesPerSecond = motion == MotionMode.Economy ? 30 : 60;
        Drawing.Paused = motion == MotionMode.Still;
        Pause.Content = Drawing.Paused ? "▷" : "Ⅱ"; Pause.ToolTip = Drawing.Paused ? "播放轨迹" : "暂停轨迹";
    }
    void Settings(object sender, RoutedEventArgs args)
    {
        if (busy) return;
        var dialog = BuildSettings();
        CancelObservation();
        dialog.ShowDialog();
    }
    internal ManagementWindow BuildSettings()
    {
        var dialog = new ManagementWindow(shell?.Options ?? WindowOptions.Load(), status.State,
            topology, ConnectedCount) { Owner = this };
        dialog.Save.Click += (_, _) =>
        {
            var updated = dialog.SelectedOptions;
            try
            {
                updated.Save(dialog.Login.IsChecked == true);
                if (shell != null) shell.Options = updated;
                ApplyMotion(updated.Motion);
                dialog.Close();
                Say("已保存任务栏与窗口设置。");
            }
            catch (Exception ex) when (ex is UnauthorizedAccessException or IOException or System.Security.SecurityException)
            { MessageBox.Show(dialog, ex.Message, "Orbit · 未能保存设置"); }
        };
        dialog.Discovery.Click += (_, _) => { dialog.Close(); DiscoverySettings(); };
        dialog.Screens.Click += (_, _) => { dialog.Close(); OpenDisplaySettings(); };
        dialog.Web.Click += async (_, _) =>
        {
            dialog.Close();
            await Run(() =>
            {
                Process.Start(new ProcessStartInfo("https://localhost:47990/") { UseShellExecute = true });
                return Task.CompletedTask;
            });
        };
        dialog.Encoder.Click += (_, _) => { dialog.Close(); OpenEncoderOptions(); };
        dialog.Reveal.Click += (_, _) =>
        {
            if (dialog.Credentials.Visibility == Visibility.Visible) { dialog.Conceal(); return; }
            if (MessageBox.Show(dialog, "将明文显示 Apollo 管理账户和密码。请确保无人旁观，并先停止共享屏幕。继续显示？",
                "Orbit · 管理凭据", MessageBoxButton.YesNo, MessageBoxImage.Warning, MessageBoxResult.No) != MessageBoxResult.Yes) return;
            try
            {
                var account = client.ReadCredentials();
                if (account == null) { dialog.Reveal.Content = "还没有保存的凭据"; return; }
                dialog.Credentials.Text = account.Value.Username + Environment.NewLine + account.Value.Password;
                dialog.Credentials.Visibility = Visibility.Visible;
                dialog.Reveal.Content = "隐藏管理凭据";
                dialog.Credentials.BringIntoView();
            }
            catch (Exception ex) when (App.Recoverable(ex)) { MessageBox.Show(dialog, ex.Message, "Orbit"); }
        };
        return dialog;
    }

    async void DiscoverySettings()
    {
        DirectOptions? current = null;
        await Run(() => { current = DirectNetwork.CurrentOptions; return Task.CompletedTask; });
        if (current == null) return;
        var box = new StackPanel { Margin = new Thickness(26) };
        var dialog = SettingsLayout.Create(this, "发现节点", 492, box);
        box.Children.Add(new TextBlock { Text = "发现节点与隧道 MTU", FontSize = 21, FontWeight = FontWeights.SemiBold });
        box.Children.Add(new TextBlock { Text = "内置   dreamlife.indevs.in   /   us01.225284.xyz\n两端同时使用。节点可见连接元数据，视频只走 P2P。",
            LineHeight = 24, Margin = new Thickness(0,12,0,18) });
        box.Children.Add(new TextBlock { Text = "自定义备用节点  ·  选填", FontWeight = FontWeights.SemiBold });
        var input = new TextBox { Text = current.Endpoint, Padding = new Thickness(8), Margin = new Thickness(0,8,0,10) };
        box.Children.Add(input);
        var hint = new TextBlock { LineHeight = 22, Text = DirectNetwork.Configured
            ? "格式为 tcp://主机:端口 或 udp://主机:端口。平板需填写相同地址。保存会重启直连服务并中断当前异地串流，留空可清除。"
            : "请先启用异地直连，再添加自定义节点。" };
        box.Children.Add(hint);
        box.Children.Add(new TextBlock { Text = "电脑隧道 MTU", FontWeight = FontWeights.SemiBold, Margin = new Thickness(0,18,0,8) });
        var size = new ComboBox { ItemsSource = DirectOptions.Sizes, SelectedValue = current.Mtu, Padding = new Thickness(8) };
        box.Children.Add(size);
        box.Children.Add(new TextBlock { Text = "默认 1380。热点下持续丢包时，可在两端调低至相同值后对比。",
            LineHeight = 22, Margin = new Thickness(0,8,0,0) });
        var save = new Button { Content = "保存并重启直连", Style = (Style)FindResource("primary"), IsEnabled = DirectNetwork.Configured, Margin = new Thickness(0,18,0,0) };
        save.Click += (_, _) =>
        {
            try { input.Text = DirectNetwork.Endpoint(input.Text.Trim()); dialog.DialogResult = true; }
            catch (InvalidDataException ex) { hint.Text = ex.Message; }
        };
        box.Children.Add(save);
        if (dialog.ShowDialog() != true || size.SelectedValue is not string mtu ||
            current == new DirectOptions(input.Text, mtu)) return;
        await Run(async () =>
        {
            HideCode();
            await App.Elevated("--direct-settings", input.Text, mtu);
            Say(await DirectNetwork.WaitForAddressAsync() ? "直连设置已更新，网卡已就绪。" : "已保存，网卡尚未就绪。");
            await LoadStatus();
        });
    }
}
