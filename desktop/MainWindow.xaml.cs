using System;
using System.ComponentModel;
using System.Linq;
using System.Threading;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Threading;
using Orbit.Engine;

namespace Orbit;

public partial class MainWindow : Window
{
    readonly ApolloClient client;
    readonly DispatcherTimer clock = new(DispatcherPriority.Background);
    static readonly TimeSpan PairingInterval = TimeSpan.FromSeconds(1);
    static readonly TimeSpan MonitorInterval = TimeSpan.FromSeconds(5);
    CancellationTokenSource? observation;
    ApolloStatus status = new(ApolloState.Offline, []);
    DisplayTopology topology = new(0, 0, false);
    ApolloStatus? renderedDevices;
    bool direct, busy, closed;
    string? selected;
    DateTimeOffset? expires;
    string? qrTarget;
    (string label, string ip, bool physical)[] addresses = [];
    static Visibility ShowIf(bool show) => show ? Visibility.Visible : Visibility.Collapsed;

    readonly DesktopShell? shell;
    internal bool CanPark => Body.IsEnabled && OwnedWindows.Count == 0;
    public MainWindow() : this(null) { }
    internal MainWindow(DesktopShell? shell)
    {
        this.shell = shell;
        client = shell?.Client ?? new ApolloClient();
        InitializeComponent();
        DpiChanged += (_, e) =>
        {
            if (qrTarget != null) Qr.Source = PairingImage.Render(qrTarget, e.NewDpi.DpiScaleX);
        };
        ApplyMotion(shell?.Options.Motion ?? MotionMode.Smooth);
        Machine.Text = Environment.MachineName;
        Loaded += (_, _) => UpdateMonitoring();
        IsVisibleChanged += (_, _) => UpdateMonitoring();
        Activated += (_, _) => Drawing.Animate();
        Deactivated += (_, _) => Drawing.Animate();
        StateChanged += (_, _) => { Drawing.Animate(); UpdateMonitoring(); };
        Drawing.SizeChanged += (_, _) => Marker.Margin = new Thickness(Drawing.ActualWidth * .5 + Math.Min(Drawing.ActualWidth, Drawing.ActualHeight) * .192, 0, 0, 7);
        Closed += (_, _) => { closed = true; UpdateMonitoring(); HideCode(); if (shell == null) client.Dispose(); };
        Closing += (_, e) => { if (busy && !Body.IsEnabled) e.Cancel = true; };
        clock.Tick += (_, _) => ObserveHost();
    }

    void UpdateMonitoring()
    {
        if (closed || !IsLoaded || !IsVisible || WindowState == WindowState.Minimized)
        {
            clock.Stop();
            CancelObservation();
            return;
        }
        if (clock.IsEnabled) return;
        clock.Interval = expires == null ? MonitorInterval : PairingInterval;
        clock.Start();
        ObserveHost();
    }

    void CancelObservation()
    {
        var current = observation;
        observation = null;
        current?.Cancel();
    }

    // Passive reads never take the foreground operation slot. An explicit
    // click cancels a pending read, so it cannot swallow input or paint stale data.
    async void ObserveHost()
    {
        if (!clock.IsEnabled || closed) return;
        UpdateTime();
        if (busy || observation != null || OwnedWindows.Count != 0) return;
        using var query = new CancellationTokenSource();
        observation = query;
        try { await LoadStatus(query.Token); }
        catch (OperationCanceledException) when (query.IsCancellationRequested) { }
        catch (Exception ex) when (App.Recoverable(ex))
        {
            if (!query.IsCancellationRequested) HostUnavailable(ex.Message);
        }
        finally { if (observation == query) observation = null; }
    }

    void HostUnavailable(string reason)
    {
        HideCode();
        Action.IsEnabled = false;
        Badge.Text = "状态未知";
        Headline.Text = "无法检测串流服务";
        Detail.Text = reason;
        status = new(ApolloState.Offline, []);
        topology = new(0, 0, false);
        DisplayStatus(topology, -1);
        RenderDevices();
    }

    void ToTray(object sender, RoutedEventArgs args) => shell?.Park();

    void ShowPower(object sender, RoutedEventArgs args) => OpenPowerPanel();

    internal void OpenPowerPanel()
    {
        if (OwnedWindows.OfType<PowerWindow>().FirstOrDefault() is { } existing)
        {
            existing.Activate();
            return;
        }
        if (!closed && IsEnabled && Body.IsEnabled)
        {
            CancelObservation();
            new PowerWindow { Owner = this }.ShowDialog();
        }
    }

    void Say(string message, bool error = false)
    {
        Notice.Text = message;
        Notice.Foreground = (Brush)FindResource(error ? "Accent" : "Soft");
    }

    async Task Run(Func<Task> work)
    {
        if (busy || closed) return;
        CancelObservation();
        busy = true;
        Body.IsEnabled = false;
        try { await work(); }
        catch (Win32Exception ex) when (ex.NativeErrorCode == 1223) { Say("已取消管理员授权。"); }
        catch (Exception ex) when (App.Recoverable(ex))
        {
            HideCode();
            Say(ex.Message, true);
            if (!Action.IsEnabled)
            { Headline.Text = "无法检测串流服务"; Detail.Text = "请检查本机 Apollo 服务并刷新。"; }
        }
        finally { busy = false; Body.IsEnabled = true; }
    }

    async Task LoadStatus(CancellationToken ct = default)
    {
        var displays = await Task.Run(DisplayTopology.Read, ct);
        var updated = await client.GetStatusAsync(ct);
        ct.ThrowIfCancellationRequested();
        if (closed) return;
        var added = updated.Devices.ExceptBy(status.Devices.Select(x => x.Uuid), x => x.Uuid).FirstOrDefault();
        if (expires != null && added != null)
        {
            HideCode();
            Say(added.CanControl ? "设备已配对，可以在平板上打开桌面。" : "已配对。要允许控制，请在设备列表中授权。");
        }
        status = updated;
        topology = displays;
        Render();
    }

    void Render()
    {
        var all = DirectNetwork.Addresses();
        bool online = DirectNetwork.OwnService && all.Any(x => x.ip == DirectNetwork.Host);
        addresses = all.Where(x => x.ip != DirectNetwork.Host).ToArray();
        if (!addresses.Any(a => a.ip == selected))
        {
            if (!direct) HideCode();
            selected = addresses.FirstOrDefault().ip;
        }
        if (status.State != ApolloState.Ready || (direct && !online)) HideCode();
        LanRow.Visibility = ShowIf(!direct);
        NetworkHint.Visibility = ShowIf(direct);
        Disable.Visibility = ShowIf(direct && (DirectNetwork.Installed || DirectNetwork.Configured));
        NetworkHint.Text = online ? "网卡已启动   /   " + DirectNetwork.Host + "   ·   双节点发现" : "公共节点协助发现，无法直连时不会中继视频。";
        Ip.Text = selected ?? "未找到局域网地址";
        Adapter.Text = addresses.FirstOrDefault(x => x.ip == selected).label;
        ChangeIp.Visibility = ShowIf(addresses.Length > 1);
        void Tab(Button b, Border line, bool on)
        {
            line.BorderBrush = on ? Brushes.OrangeRed : Brushes.Transparent;
            b.Foreground = (Brush)FindResource(on ? "Ink" : "Soft");
            b.FontWeight = on ? FontWeights.SemiBold : FontWeights.Normal;
        }
        Tab(Lan, LanLine, !direct); Tab(Wan, WanLine, direct);
        Login.Visibility = ShowIf(status.State == ApolloState.LoginRequired);
        bool paired = status.State == ApolloState.Ready;
        Badge.Text = paired ? "主机已就绪" : status.State == ApolloState.Offline ? "等待服务" : "等待登录";
        Action.IsEnabled = true;
        (Headline.Text, Detail.Text, Action.Content) = status.State switch
        {
            ApolloState.Offline when !ApolloSetup.Installed => ("让平板连上这台电脑", "首次启用时从 GitHub 下载 Apollo，校验后安装串流引擎和虚拟显示驱动。安装后即可生成配对码。", "安装串流引擎   →"),
            ApolloState.Offline when ServiceStatus.Read("ApolloService").Stopped =>
                ("串流服务已停止", "启动 Apollo 后，已配对的平板可以重新连接。原配对和组网密钥会保留。", "启动串流服务   →"),
            ApolloState.Offline => ("等待串流服务启动", "已安装 Apollo。请确认 Windows 服务 ApolloService 正在运行，然后重新检测。", "重新检测   →"),
            ApolloState.SetupRequired => ("初始化这台电脑", "自动生成本地管理密码，并用当前 Windows 账户加密保存。可在管理设置中查看。", "初始化并连接   →"),
            ApolloState.LoginRequired => ("连接已有的 Apollo", "使用本机管理账户登录，凭据将由 Windows 加密保存在当前用户下。", "登录   →"),
            _ when direct && !online => ("在外也能直连电脑", "启用 EasyTier 开机服务和专用虚拟网卡。平板扫码后将建立仅供 Orbit 使用的 VPN。", "开启异地直连   →"),
            _ when !direct && selected == null => ("等待网络连接", "请接入家庭网络，或切换到异地直连后开启专用网卡。", "重新检测   →"),
            _ when expires != null => ("用 Orbit 扫码配对", direct ? "二维码包含长期组网密钥，请勿转发。口令仅限本次配对，关闭直连可重置组网密钥。" : "让平板和电脑接入同一个局域网。在平板选择「扫码配对」，核对地址后确认。", "重新生成   ↻"),
            _ => ("添加一台平板", direct ? "用平板扫描直连码并同意 VPN 授权。直连码包含长期网络密钥，请勿转发。" : "让平板和电脑接入同一个局域网，用平板端 Orbit 扫描这台电脑的配对码。", "生成配对码   →")
        };
        DisplayStatus(topology, ConnectedCount);
        RenderDevices();
    }

    void RenderDevices()
    {
        // Keep keyboard focus and pressed buttons on unchanged rows across polls.
        if (renderedDevices != null && renderedDevices.State == status.State &&
            renderedDevices.Devices.SequenceEqual(status.Devices)) return;
        renderedDevices = status;
        bool paired = status.State == ApolloState.Ready;
        Count.Text = paired ? status.Devices.Count.ToString("D2") : "—";
        EmptyText.Visibility = ShowIf(status.Devices.Count == 0);
        EmptyText.Text = paired ? "还没有设备，生成配对码后使用平板扫描。" : "连接串流引擎后可管理设备权限。";
        Devices.Children.Clear();
        foreach (var device in status.Devices) AddDevice(device);
    }

    void AddDevice(PairedDevice item)
    {
        var row = new DockPanel { Margin = new Thickness(0, 3, 0, 3) };
        void Option(string label, Func<Task> action)
        {
            var btn = new Button { Content = label, Padding = new Thickness(14, 7, 14, 7), Margin = new Thickness(8, 0, 0, 0) };
            btn.Click += async (_, _) => await action();
            DockPanel.SetDock(btn, Dock.Right); row.Children.Add(btn);
        }
        Option("移除", () => Run(async () =>
        {
            if (!Confirm($"移除「{item.Name}」的 Apollo 配对？\n如需撤销其组网权限，请同时关闭异地直连并重置密钥。")) return;
            await client.RevokeAsync(item.Uuid);
            await LoadStatus();
        }));
        Option("设备权限", () => GrantOptionsAsync(item));
        if (item.Connected) Option("断开", () => EndStream(item));
        row.Children.Add(new TextBlock
        {
            Text = item.Name + "    ·    " + (item.Connected ? "串流中" : item.CanControl ? "已授权" : "等待授权"),
            TextTrimming = TextTrimming.CharacterEllipsis,
            TextWrapping = TextWrapping.NoWrap,
            ToolTip = item.Uuid
        });
        Devices.Children.Add(row);
    }

    internal Task EndStream(PairedDevice device) => Run(async () =>
    {
        if (!Confirm($"断开「{device.Name}」当前串流？设备配对会保留。")) return;
        await client.DisconnectAsync(device.Uuid);
        await LoadStatus();
        Say($"已请求断开「{device.Name}」的串流。");
    });

    bool Confirm(string text) => MessageBox.Show(this, text, "Orbit", MessageBoxButton.YesNo, MessageBoxImage.Question, MessageBoxResult.No) == MessageBoxResult.Yes;

    void UpdateTime()
    {
        if (expires is not { } end) return;
        var seconds = (int)Math.Ceiling((end - DateTimeOffset.UtcNow).TotalSeconds);
        if (seconds <= 0) { HideCode(); Render(); Say("配对口令已过期，请重新生成。"); return; }
        Countdown.Text = $"{seconds / 60:D2}:{seconds % 60:D2}";
    }

    void ShowCode(PairingCode code)
    {
        var target = direct ? DirectNetwork.AddNetwork(code.Uri) : code.Uri;
        Qr.Source = PairingImage.Render(target, VisualTreeHelper.GetDpi(this).DpiScaleX);
        qrTarget = target;
        expires = code.ExpiresAt;
        Drawing.Visibility = Pause.Visibility = Marker.Visibility = Visibility.Collapsed;
        QrBox.Visibility = Visibility.Visible;
        clock.Interval = PairingInterval;
        UpdateTime();
        Say("配对口令 3 分钟有效。Apollo 会向首台配对设备授予全部权限，请仅让可信设备扫码。");
        Render();
    }

    void HideCode()
    {
        if (expires != null) clock.Interval = MonitorInterval;
        expires = null; qrTarget = null; Qr.Source = null;
        QrBox.Visibility = Visibility.Collapsed;
        Drawing.Visibility = Pause.Visibility = Marker.Visibility = Visibility.Visible;
    }
}
