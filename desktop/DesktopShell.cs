using Microsoft.Win32;
using System;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Threading;
using System.Windows;
using System.Windows.Shell;
using System.Windows.Media;
using Forms = System.Windows.Forms;
using Orbit.Engine;

namespace Orbit;

internal enum MotionMode { Smooth, Economy, Still }

internal sealed record WindowOptions(bool MinimizeToTray, bool CloseToTray, MotionMode Motion)
{
    const string Location = @"HKEY_CURRENT_USER\Software\Kanzei\Orbit";
    const string LoginKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    const string LoginName = "Kanzei.Orbit";
    static string LoginCommand => $"\"{Environment.ProcessPath}\" --tray";

    internal static WindowOptions Load()
    {
        bool Enabled(string name) => Registry.GetValue(Location, name, null) is 1;
        var motion = Registry.GetValue(Location, "Motion", null) is int id && Enum.IsDefined((MotionMode)id)
            ? (MotionMode)id : MotionMode.Smooth;
        return new(Enabled("MinimizeToTray"), Enabled("CloseToTray"), motion);
    }

    internal static bool AtLogin
    {
        get => string.Equals(Registry.GetValue(@"HKEY_CURRENT_USER\" + LoginKey, LoginName, null) as string,
            LoginCommand, StringComparison.OrdinalIgnoreCase);
        set
        {
            if (value == AtLogin) return;
            using var key = Registry.CurrentUser.CreateSubKey(LoginKey);
            if (value) key.SetValue(LoginName, LoginCommand);
            else key.DeleteValue(LoginName, false);
        }
    }

    internal void Save(bool atLogin)
    {
        AtLogin = atLogin;
        Registry.SetValue(Location, "MinimizeToTray", MinimizeToTray ? 1 : 0);
        Registry.SetValue(Location, "CloseToTray", CloseToTray ? 1 : 0);
        Registry.SetValue(Location, "Motion", (int)Motion);
    }
}

// Keep a single management session, but no WPF pairing window, while parked.
internal sealed class DesktopShell : IDisposable
{
    readonly App app;
    readonly EventWaitHandle activation;
    readonly RegisteredWaitHandle registration;
    readonly Forms.ContextMenuStrip menu = new();
    readonly Forms.NotifyIcon tray;
    readonly Icon icon;
    MainWindow? window;
    bool parking, quitting;
    readonly Lazy<ApolloClient> client = new();
    internal ApolloClient Client => client.Value;
    internal WindowOptions Options { get; set; } = WindowOptions.Load();

    internal static DesktopShell? Start(App app, bool background)
    {
        var applicationName = System.Reflection.Assembly.GetEntryAssembly()!.GetName().Name;
        var activation = new EventWaitHandle(false, EventResetMode.AutoReset,
            $@"Local\Kanzei.{applicationName}.UI", out bool first);
        if (!first)
        {
            if (!background) activation.Set();
            activation.Dispose();
            return null;
        }
        var shell = new DesktopShell(app, activation);
        if (!background) shell.Open();
        return shell;
    }

    DesktopShell(App app, EventWaitHandle activation)
    {
        this.app = app;
        this.activation = activation;
        registration = ThreadPool.RegisterWaitForSingleObject(activation,
            (_, _) => app.Dispatcher.BeginInvoke(() => Open()), null, Timeout.Infinite, false);
        icon = Icon.ExtractAssociatedIcon(Environment.ProcessPath!)
            ?? throw new IOException("无法加载 Orbit 托盘图标。");
        void Item(string label, Action action) =>
            menu.Items.Add(label, null, (_, _) => app.Dispatcher.BeginInvoke(action));
        Item("打开 Orbit", () => Open());
        var status = menu.Items.Add("服务状态");
        status.Enabled = false;
        var streams = new Forms.ToolStripMenuItem("查看串流");
        menu.Items.Add(streams);
        int generation = 0;
        menu.Opening += async (_, _) =>
        {
            int query = ++generation;
            var host = ServiceStatus.Read("ApolloService");
            status.Text = $"串流  {host.State}    ·    直连  {ServiceStatus.Read("OrbitDirect").State}";
            streams.DropDownItems.Clear();
            streams.Enabled = false;
            streams.Text = host.Running ? "正在检查串流…" : "串流服务不可用";
            if (!host.Running) return;
            try
            {
                var current = await Client.GetStatusAsync();
                if (quitting || query != generation) return;
                var online = current.Devices.Where(d => d.Connected).ToArray();
                streams.Text = current.State != ApolloState.Ready ? "请打开 Orbit 登录" :
                    online.Length == 0 ? "暂无串流" : $"{online.Length} 台正在串流";
                foreach (var device in online)
                    streams.DropDownItems.Add("断开  " + device.Name.Replace("&", "&&"), null,
                        (_, _) => app.Dispatcher.BeginInvoke(async () =>
                        {
                            if (window == null)
                            {
                                if (MessageBox.Show($"断开「{device.Name}」的串流并保留配对？", "Orbit", MessageBoxButton.YesNo,
                                    MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes) return;
                                try { await Client.DisconnectAsync(device.Uuid); }
                                catch (Exception ex) when (App.Recoverable(ex)) { MessageBox.Show(ex.Message, "Orbit"); }
                            }
                            else await window.EndStream(device);
                        }));
                streams.Enabled = online.Length > 0;
            }
            catch (Exception ex) when (App.Recoverable(ex))
            {
                if (!quitting && generation == query) streams.Text = "无法读取串流，请打开 Orbit";
            }
        };
        menu.Items.Add(new Forms.ToolStripSeparator());
        Item("01   局域网配对", () => Open(false));
        Item("02   异地直连", () => Open(true));
        Item("后台与电源", () => Open(power: true));
        menu.Items.Add(new Forms.ToolStripSeparator());
        Item("退出界面，保留服务", Quit);
        tray = new Forms.NotifyIcon
        {
            Icon = icon, ContextMenuStrip = menu, Text = "Orbit · 远程桌面", Visible = true
        };
        tray.MouseClick += (_, e) => { if (e.Button == Forms.MouseButtons.Left) Open(); };
    }

    internal void Open(bool? direct = null, bool power = false)
    {
        if (quitting) return;
        if (window == null)
        {
            window = new MainWindow(this);
            app.MainWindow = window;
            window.Closed += (_, _) =>
            {
                window = null;
                if (quitting || !(parking || Options.CloseToTray)) app.Shutdown();
            };
            window.StateChanged += (_, _) =>
            {
                if (window?.WindowState == WindowState.Minimized && Options.MinimizeToTray)
                    app.Dispatcher.BeginInvoke(() => { if (window?.WindowState == WindowState.Minimized) Park(); });
            };
            window.TaskbarItemInfo = Taskbar();
            window.Show();
        }
        if (window.OwnedWindows.OfType<Window>().FirstOrDefault(w => w.IsVisible) is { } dialog)
        {
            dialog.Activate();
            return;
        }
        if (window.WindowState == WindowState.Minimized) window.WindowState = WindowState.Normal;
        window.Activate();
        if (direct.HasValue) window.SelectMode(direct.Value);
        if (power) window.OpenPowerPanel();
    }

    TaskbarItemInfo Taskbar()
    {
        var info = new TaskbarItemInfo();
        void Button(string label, string path, Action action)
        {
            var image = new DrawingImage(new GeometryDrawing(System.Windows.Media.Brushes.DarkOrange,
                null, Geometry.Parse(path)));
            image.Freeze();
            var button = new ThumbButtonInfo { Description = label, ImageSource = image };
            button.Click += (_, _) => app.Dispatcher.BeginInvoke(action);
            info.ThumbButtonInfos.Add(button);
        }
        Button("局域网配对", "M0,0 H16 V11 H9 V14 H13 V16 H3 V14 H7 V11 H0 Z M2,2 H14 V9 H2 Z", () => Open(false));
        Button("异地直连", "M0,0 H6 V6 H4 V9 H12 V6 H10 V0 H16 V6 H14 V11 H9 V14 H12 V16 H4 V14 H7 V11 H2 V6 H0 Z", () => Open(true));
        Button("收起到托盘", "M7,0 H9 V8 L12,5 L14,7 L8,13 L2,7 L4,5 L7,8 Z M0,12 H2 V14 H14 V12 H16 V16 H0 Z", Park);
        return info;
    }

    internal void Park()
    {
        if (window is not { CanPark: true }) return;
        parking = true;
        try { window.Close(); }
        finally { parking = false; }
    }

    void Quit()
    {
        if (window is { CanPark: false }) { Open(); return; }
        quitting = true;
        if (window != null) window.Close();
        else app.Shutdown();
    }

    public void Dispose()
    {
        quitting = true;
        registration.Unregister(null);
        activation.Dispose();
        tray.Visible = false;
        tray.Dispose();
        menu.Dispose();
        icon.Dispose();
        if (client.IsValueCreated) client.Value.Dispose();
    }
}
