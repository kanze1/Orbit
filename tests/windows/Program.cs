using System;
using System.IO;
using System.Reflection;
using System.ServiceProcess;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Orbit;
using Orbit.Engine;
using System.Windows.Threading;

class Checks
{
    static void Assert(bool ok, string label)
    {
        if (!ok) throw new Exception(label);
        Console.WriteLine("PASS " + label);
    }
    [STAThread]
    static void Main(string[] args)
    {
        try
        {
            DirectNetwork.ExtractComponents(new byte[32], Path.Combine(".build", "bad-package"));
            throw new Exception("accepted invalid upstream payload");
        }
        catch (InvalidDataException) { Assert(!Directory.Exists(".build/bad-package"), "reject wrong archive before writing"); }
        if (args is ["--packages"])
        {
            var host = UpstreamPackage.Apollo.Download().GetAwaiter().GetResult();
            ApolloSetup.VerifyInstaller(new MemoryStream(host));
            Assert(true, "download and verify original Apollo installer without executing it");
            var network = UpstreamPackage.EasyTier.Download().GetAwaiter().GetResult();
            var output = Path.Combine(".build", "components-test-" + Guid.NewGuid().ToString("N"));
            DirectNetwork.ExtractComponents(network, output);
            Assert(Directory.GetFiles(output).Length == 3 &&
                File.Exists(Path.Combine(output, "wintun.dll")) &&
                File.Exists(Path.Combine(output, "easytier-core.exe")) &&
                File.Exists(Path.Combine(output, "easytier-cli.exe")), "fetch and extract only verified EasyTier components");
            foreach (var path in Directory.GetFiles(output)) File.Delete(path);
            Directory.Delete(output);
            return;
        }
        string fixture = new string('C', 64);
        var config = DirectNetwork.Render(fixture);
        Assert(DirectNetwork.ReadSecret(config) == fixture, "identical invite and service credentials");
        string ipv4Only = config.Replace("enable_ipv6 = true", "enable_ipv6 = false");
        Assert(ipv4Only != config && config.Contains("listeners = [\"udp://0.0.0.0:0\"]")
            && DirectNetwork.UpgradeProfile(ipv4Only) == config, "add optional dual-stack transport to 0.1.3");
        string single = ipv4Only.Replace("[[peer]]\nuri = \"tcp://us01.225284.xyz:11010\"\n\n", "");
        Assert(single != config && DirectNetwork.UpgradeProfile(single.ReplaceLineEndings("\r\n")) == config, "add independent discovery peer to Windows 0.1.1");
        string legacy = single.Replace("dreamlife.indevs.in", "public.easytier.top");
        Assert(config != legacy && DirectNetwork.UpgradeProfile(legacy) == config, "upgrade discovery without changing keys");
        Assert(DirectNetwork.UpgradeProfile(config) == config, "idempotent profile upgrade");
        string custom = DirectNetwork.Render(fixture, new("udp://home.example:11010"));
        Assert(DirectNetwork.ReadSecret(custom) == fixture && DirectNetwork.UpgradeProfile(custom) == custom, "preserve optional node and key");
        foreach (string mtu in DirectOptions.Sizes)
        {
            string adjusted = DirectNetwork.Render(fixture, new("udp://home.example:11010", mtu));
            Assert(adjusted.Contains("mtu = " + mtu) && DirectNetwork.UpgradeProfile(adjusted) == adjusted &&
                DirectNetwork.UpgradeProfile(adjusted.Replace("enable_ipv6 = true", "enable_ipv6 = false")) == adjusted &&
                DirectNetwork.ReadSecret(adjusted) == fixture, "MTU and backup node survive upgrade at " + mtu);
        }
        try
        {
            DirectNetwork.UpgradeProfile(config.Replace("mtu = 1380", "mtu = 9000"));
            throw new Exception("unexpected MTU accepted");
        }
        catch (InvalidDataException) { Console.WriteLine("PASS reject unsupported MTU"); }
        foreach (var uri in new[]{ "tcp://127.0.0.1:2", "tcp://a.b:70000", "tcp://abc.example:42\n[flags]", "ftp://home.example:9", "tcp://us01.225284.xyz:11010" })
        {
            try { DirectNetwork.Render(fixture, new(uri)); throw new Exception("invalid endpoint accepted"); }
            catch (InvalidDataException) { }
        }
        Assert(HostPower.Read().Id != Guid.Empty, "read AC plan");
        Assert(HostPower.DecodeCrashRestart(1) && !HostPower.DecodeCrashRestart(0), "decode Windows crash restart policy");
        foreach (object value in new object[] { null, "1", 2 })
        {
            try { HostPower.DecodeCrashRestart(value); throw new Exception("invalid crash restart value accepted"); }
            catch (InvalidDataException) { }
        }
        try { ServiceStatus.RequireManaged("Spooler"); throw new Exception("unrelated service accepted"); }
        catch (InvalidOperationException) { Console.WriteLine("PASS reject unrelated service for startup changes"); }
        var root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Orbit");
        static string Quote(string path) => path.Contains(' ') ? $"\"{path}\"" : path;
        string core = Quote(@"\\?\" + Path.Combine(root, "Components", "easytier-core.exe"));
        string command = $"{core} --config-file {Quote(Path.Combine(root, "direct.toml"))} --rpc-portal 127.0.0.1:0 --rpc-portal-whitelist ::1/128";
        Assert(DirectNetwork.MatchesServiceCommand(command) && DirectNetwork.MatchesServiceCommand(command.Replace(@"\\?\", ""))
            && !DirectNetwork.MatchesServiceCommand("other.exe " + command)
            && !DirectNetwork.MatchesServiceCommand(command + " --other")
            && !DirectNetwork.MatchesServiceCommand(null), "verify direct service identity and fixed arguments");
        var original = new PowerPlan(Guid.NewGuid(), 1800, 3600);
        Assert(!original.Awake && original.StayAwake.Awake && original.StayAwake.Id == original.Id && original.SleepSeconds == 1800, "reversible AC policy");
        try
        {
            DirectNetwork.UpgradeProfile(legacy.Replace("p2p_only = true", "p2p_only = false"));
            throw new Exception("changed relay policy accepted during upgrade");
        }
        catch (InvalidDataException) { Console.WriteLine("PASS reject modified legacy profile"); }
        Assert(config.Contains("p2p_only = true") && config.Contains("disable_upnp = true") &&
            config.Contains("disable_relay_data = true") && config.Contains("relay_network_whitelist = \"\"") &&
            config.Contains("enable_encryption = true") && config.Contains("aes-256-gcm"), "no relay, no UPnP, AEAD");
        foreach (string field in new[] { "disable_relay_data", "enable_encryption", "disable_upnp" })
        {
            try
            {
                DirectNetwork.UpgradeProfile(ipv4Only.Replace(field + " = true", field + " = false"));
                throw new Exception("unsafe profile accepted for dual-stack upgrade");
            }
            catch (InvalidDataException) { Console.WriteLine("PASS reject altered " + field); }
        }
        try
        {
            DirectNetwork.ReadSecret(config.Replace("p2p_only = true", "p2p_only = false"));
            throw new Exception("unsafe overlay config accepted");
        }
        catch (InvalidDataException) { Console.WriteLine("PASS reject edited profile"); }
        RecoveryTests.Run(Assert).GetAwaiter().GetResult();
        Assert(NvencSettings.Office is { QualityLevel: "4", Pass: NvencSettings.Single, Aq: false }, "office NVENC preset");
        var app = new App();
        app.InitializeComponent();
        app.ShutdownMode = ShutdownMode.OnExplicitShutdown;
        Directory.CreateDirectory("dist");
        var window = new MainWindow();
        var tree = (FrameworkElement)window.Content;
        var access = BindingFlags.DeclaredOnly | BindingFlags.Instance | BindingFlags.NonPublic;
        void Call(string method, params object[] args) => typeof(MainWindow).GetMethod(method, access).Invoke(window, args);
        void Snapshot(string name, int width, int height, Window secondary = null, int scale = 1)
        {
            var tree = (FrameworkElement)(secondary ?? window).Content;
            if (tree is ScrollViewer scroller) scroller.Background = Brushes.White;
            tree.Measure(new Size(width, height)); tree.Arrange(new Rect(0, 0, width, height)); tree.UpdateLayout();
            var image = new RenderTargetBitmap(width * scale, height * scale, 96 * scale, 96 * scale, PixelFormats.Pbgra32);
            image.Render(tree);
            var png = new PngBitmapEncoder(); png.Frames.Add(BitmapFrame.Create(image));
            using var file = File.Create(name + ".png"); png.Save(file);
            Assert(file.Length > 10000, name + " renders");
        }
        Call("Render");
        window.Machine.Text = "STUDIO";
        window.Ip.Text = "192.168.50.10";
        window.Adapter.Text = "Ethernet";
        Snapshot(".build/offline013", 820, 590);
        var monitor = (DispatcherTimer)typeof(MainWindow).GetField("clock", access).GetValue(window);
        Call("UpdateMonitoring");
        Assert(!monitor.IsEnabled, "a hidden dashboard does not poll Apollo");
        new System.Windows.Interop.WindowInteropHelper(window).EnsureHandle();
        var settings = window.BuildSettings();
        var credentials = settings.Credentials;
        Assert(settings.Screens.Content.Equals("桌面与虚拟屏") && credentials is { Visibility: Visibility.Collapsed, IsUndoEnabled: false },
            "settings expose a display action but keep management credentials hidden");
        Assert(!settings.Encoder.IsEnabled && settings.Summary.Text.Contains("未知"), "unverified host cannot edit encoder");
        SettingsLayout.Constrain(settings, new Size(752, 856), new DpiScale(2, 2));
        Assert(settings.MaxWidth == 376 && settings.MaxHeight == 428, "settings respect monitor work area and 200 percent scaling");
        Snapshot(".build/settings-compact", 360, 386, settings, 2);
        Assert(settings.Viewport.ScrollableHeight > 0 && settings.Viewport.ScrollableWidth == 0 &&
            settings.Screens.ActualWidth > 0 && settings.Save.ActualWidth > 0, "compact settings use vertical scrolling");
        settings.Viewport.ScrollToBottom();
        settings.Viewport.UpdateLayout();
        Assert(settings.Viewport.VerticalOffset == settings.Viewport.ScrollableHeight &&
            settings.Reveal.TranslatePoint(new Point(0, settings.Reveal.ActualHeight), settings.Viewport).Y <= settings.Viewport.ActualHeight,
            "compact settings can reach the last control");
        Snapshot(".build/settings-compact-end", 360, 386, settings, 2);
        credentials.Text = "synthetic";
        credentials.Visibility = Visibility.Visible;
        settings.Close();
        Assert(credentials.Text.Length == 0 && credentials.Visibility == Visibility.Collapsed,
            "closing settings clears revealed credentials");
        using (var background = new System.Threading.CancellationTokenSource())
        {
            typeof(MainWindow).GetField("observation", access).SetValue(window, background);
            bool clicked = false;
            Func<System.Threading.Tasks.Task> click = () => {
                clicked = true;
                return System.Threading.Tasks.Task.CompletedTask;
            };
            Call("Run", click);
            Assert(background.IsCancellationRequested && clicked, "manual action preempts a passive refresh");
        }
        var screen = new DisplayWindow(new(2, 1, true), 0, new(true, true, null), null);
        Assert(screen.Summary.Text.Contains("退出串流") && !screen.Change.IsEnabled &&
            screen.Summary.Foreground == app.FindResource("Accent"), "warn about remaining virtual area and protect paused sessions");
        Snapshot(".build/screens016", 540, 608, screen);
        screen.Close();
        screen = new DisplayWindow(new(0, 0, false), -1, null, "请先登录");
        Assert(screen.Summary.Text.Contains("未知") && !screen.Change.IsEnabled, "unverified display and engine are not reported ready");
        screen.Close();
        screen = new DisplayWindow(new(1, 0, true), 0, new(false, false, "名称冲突"), null);
        Assert(screen.Hint.Text == "名称冲突" && !screen.Change.IsEnabled, "do not offer to change a conflicting application");
        screen.Close();
        screen = new DisplayWindow(new(1, 0, true), 0, new(false, false, null), null);
        Assert(screen.Change.IsEnabled && screen.Change.Content.ToString().Contains("添加"), "offer optional desktop only with an idle host");
        screen.Close();
        screen = new DisplayWindow(new(1, 0, true), 0, new(true, false, null), null);
        Assert(screen.Change.IsEnabled && screen.Change.Content.ToString().Contains("移除"), "offer removal of idle managed desktop");
        screen.Close();
        var power = new PowerWindow();
        power.RefreshStatus();
        var recovery = power.RecoveryPanel();
        Assert(recovery.Content is ScrollViewer { Content: StackPanel, VerticalScrollBarVisibility: ScrollBarVisibility.Auto },
            "recovery settings scroll and open without writing");
        recovery.Close();
        Snapshot(".build/power014", 590, 890, power);
        Assert(power.Timers.Text != "无法读取当前计划", "power settings render read-only");
        Assert(power.LoginTray.IsChecked == WindowOptions.AtLogin, "power panel reads shared login preference");
        Assert(power.ChangeCrash.IsEnabled ? power.CrashState.Text == (HostPower.ReadCrashRestart() ? "已开启" : "已关闭")
            : power.CrashState.Text == "无法读取", "crash recovery preference renders read-only");
        void Show(ServiceStatus status) => power.ShowService(status, power.ApolloState, power.ApolloStart, power.ApolloAuto);
        Show(new(ServiceControllerStatus.Stopped, ServiceStartMode.Manual));
        Assert(power.ApolloAuto.Visibility == Visibility.Visible && power.ApolloStart.Text == "手动", "manual service can be set to automatic");
        Show(new(ServiceControllerStatus.Stopped, ServiceStartMode.Disabled));
        Assert(power.ApolloAuto.Visibility == Visibility.Visible && power.ApolloStart.Text == "已禁用", "disabled service offers explicit opt-in");
        Show(new(ServiceControllerStatus.Stopped, ServiceStartMode.Automatic));
        Assert(power.ApolloAuto.Visibility == Visibility.Collapsed && power.ApolloState.Text == "已停止", "startup and live service status are independent");
        Show(new(null, null));
        Assert(power.ApolloAuto.Visibility == Visibility.Collapsed && power.ApolloState.Text == "未安装", "no startup action for absent service");
        Show(new(null, null, "denied"));
        Assert(power.ApolloAuto.Visibility == Visibility.Collapsed && power.ApolloState.Text == "无法读取", "no startup action for inaccessible service");
        power.Close();
        Assert(NvencSettings.Fast.Scheme == "低延迟" && NvencSettings.Quality.Scheme == "画质优先" &&
            NvencSettings.Office.WithHostOptions(false, true, true).Scheme == "文字办公" &&
            new NvencSettings("4", null, "yes").Scheme == "均衡" &&
            new NvencSettings("4", NvencSettings.Full, "enabled").Scheme == "自定义",
            "NVENC names reflect the three effective encoding options only");
        var encoder = new ApolloOptions(new EncoderState(NvencSettings.Office, new NvencSettings(null, null, null), "自动"));
        Assert(encoder.Summary.Text.Contains("已保存 · 文字办公") && encoder.Selection.Text == "已保存 · 文字办公"
            && encoder.Office.Background == app.FindResource("Ink"), "saved encoder preset is highlighted");
        encoder.Balanced.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Assert(encoder.Selection.Text == "待保存 · 均衡" && encoder.Balanced.Background == app.FindResource("Ink")
            && !encoder.Selection.HasAnimatedProperties && encoder.EncoderSelection == null, "static preview does not write a preset");
        encoder.Aq.IsChecked = false;
        Assert(encoder.Selection.Text == "待保存 · 自定义", "custom AQ updates the preset preview");
        encoder.Passes.SelectedIndex = 0;
        Assert(encoder.Selection.Text == "已保存 · 文字办公", "manual changes re-match the saved preset");
        encoder.Balanced.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Snapshot(".build/encoder-compact", 360, 386, encoder, 2);
        var encoderScroll = (ScrollViewer)encoder.Content;
        encoderScroll.ScrollToBottom();
        encoderScroll.UpdateLayout();
        Assert(encoderScroll.ScrollableHeight > 0 &&
            encoder.Save.TranslatePoint(new Point(0, encoder.Save.ActualHeight), encoderScroll).Y <= encoderScroll.ActualHeight,
            "compact NVENC panel scrolls to save");
        Snapshot(".build/encoder-compact-end", 360, 386, encoder, 2);
        encoderScroll.ScrollToTop();
        encoder.HostOptions.IsExpanded = true;
        Snapshot(".build/nvenc013", 550, 880, encoder);
        Assert(encoder.Aq.IsChecked == true, "NVENC preset selection without writing");
        encoder.Close();
        var accessPanel = new ApolloOptions(new PairedDevice(Guid.NewGuid().ToString(), "Pad", true, false), new DeviceAccess(3u<<24));
        Snapshot(".build/rights013", 540, 520, accessPanel);
        accessPanel.Close();
        window.ApplyMotion(MotionMode.Economy);
        Assert(window.Drawing.FramesPerSecond == 30 && !window.Drawing.Paused, "eco frame cap");
        window.ApplyMotion(MotionMode.Smooth);
        if (args is ["--video"]) Preview.Record(tree, window.Drawing);
        window.Pause.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Assert(window.Drawing.Paused, "pause animation");
        window.Wan.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        Assert(window.NetworkHint.IsVisible || window.NetworkHint.Visibility == Visibility.Visible, "WAN panel");
        window.Lan.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
        typeof(MainWindow).GetField("status", access).SetValue(window, new ApolloStatus(ApolloState.Ready, [new(Guid.NewGuid().ToString(), "Pad", false, false)]));
        typeof(MainWindow).GetField("topology", access).SetValue(window, new DisplayTopology(1, 0, true));
        Call("Render");
        Assert(window.Devices.Children.Count == 1, "device and permissions");
        var ready = window.BuildSettings();
        Assert(ready.Encoder.IsEnabled && ready.Summary.Text.Contains("活动屏幕"), "settings reflect verified host and display");
        Snapshot(".build/settings", 496, 556, ready);
        ready.Close();
        var row = window.Devices.Children[0];
        Call("Render");
        Assert(window.Devices.Children[0] == row, "polling does not replace unchanged device controls");
        // Public screenshots must never contain the build machine's network identity.
        window.Machine.Text = "STUDIO";
        window.Ip.Text = "192.168.50.10";
        window.Adapter.Text = "Ethernet";
        window.ApplyMotion(MotionMode.Smooth);
        Snapshot("dist/Orbit-Windows", 1000, 660);
        Call("HostUnavailable", "Test");
        Assert(window.Devices.Children.Count == 0 && !window.Action.IsEnabled &&
            window.DisplaySummary.Text.Contains("未知"), "hide stale status after host verification failure");
        typeof(MainWindow).GetField("status", access).SetValue(window, new ApolloStatus(ApolloState.Ready, []));
        Call("Render");
        using (var shell = DesktopShell.Start(app, true))
        {
            Assert(shell != null && DesktopShell.Start(app, true) == null, "tray-only start and single instance");
            Assert(app.Windows.Count == 1, "no extra dashboard created on tray startup");
            if (args is ["--shell"])
            {
                shell.Open(true);
                var dashboard = (MainWindow)app.MainWindow;
                Assert(dashboard.TaskbarItemInfo.ThumbButtonInfos.Count == 3 &&
                    dashboard.NetworkHint.Visibility == Visibility.Visible, "tray opens direct, registers three taskbar actions");
                shell.Park();
                Assert(!dashboard.IsVisible && app.Windows.Count == 1, "park releases dashboard");
                shell.Open(false);
                Assert(app.MainWindow != dashboard && ((MainWindow)app.MainWindow).LanRow.Visibility == Visibility.Visible,
                    "restore opens a fresh LAN dashboard");
                shell.Park();
            }
        }
        var fixtureCode = new PairingCode("art://192.168.20.5:47989?pin=9510&passphrase=" + fixture[..32] + "&name=PC", DateTimeOffset.UtcNow.AddMinutes(3));
        Call("ShowCode", fixtureCode);
        Assert(!monitor.IsEnabled && monitor.Interval == TimeSpan.FromSeconds(1), "hidden QR panel sets a countdown rate without starting a timer");
        Assert(window.Qr.Source != null && window.Drawing.Visibility == Visibility.Collapsed, "QR replaces animation");
        Snapshot(".build/qr-ui-fixture", 846, 590);
        typeof(MainWindow).GetField("expires", access).SetValue(window, DateTimeOffset.UtcNow.AddSeconds(-1));
        Call("UpdateTime");
        Assert(window.Qr.Source == null && window.Drawing.Visibility == Visibility.Visible, "expiration clears QR");
        Assert(monitor.Interval > TimeSpan.FromSeconds(1), "return to low-rate checks after QR expiry");
        window.Close();
        Assert(!monitor.IsEnabled, "closing releases the monitoring timer");
        app.Shutdown();
    }
}

