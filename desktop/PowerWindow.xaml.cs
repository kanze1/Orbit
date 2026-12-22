using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace Orbit;

public partial class PowerWindow : Window
{
    PowerPlan? current, target;
    bool? crashRestart;

    public PowerWindow()
    {
        InitializeComponent();
        MaxHeight = SystemParameters.WorkArea.Height;
        Loaded += (_, _) => RefreshStatus();
    }

    internal void ShowService(ServiceStatus service, TextBlock state, TextBlock startup, Button enable)
    {
        state.Text = service.State;
        startup.Text = service.Startup;
        state.ToolTip = startup.ToolTip = service.Error;
        state.Foreground = (Brush)FindResource(service.Running ? "Ink" : "Accent");
        startup.Foreground = (Brush)FindResource(service.Automatic ? "Ink" : "Soft");
        enable.Visibility = service.CanSetAutomatic ? Visibility.Visible : Visibility.Collapsed;
    }

    internal void RefreshStatus()
    {
        ShowService(ServiceStatus.Read("ApolloService"), ApolloState, ApolloStart, ApolloAuto);
        ShowService(ServiceStatus.Read(DirectNetwork.Service), DirectState, DirectStart, DirectAuto);
        RefreshLogin();
        try
        {
            crashRestart = HostPower.ReadCrashRestart();
            CrashState.Text = crashRestart.Value ? "已开启" : "已关闭";
            CrashState.ToolTip = null;
            ChangeCrash.Content = crashRestart.Value ? "关闭" : "开启";
            ChangeCrash.IsEnabled = true;
        }
        catch (Exception ex) when (ex is IOException or InvalidDataException or UnauthorizedAccessException or System.Security.SecurityException)
        {
            crashRestart = null;
            CrashState.Text = "无法读取";
            CrashState.ToolTip = ex.Message;
            ChangeCrash.IsEnabled = false;
        }
        current = target = null;
        ChangePlan.IsEnabled = false;
        ChangePlan.Content = "保持唤醒";
        Timers.Text = "无法读取当前计划";
        try
        {
            current = HostPower.Read();
            Timers.Text = $"睡眠   {PowerPlan.Delay(current.SleepSeconds)}      /      休眠   {PowerPlan.Delay(current.HibernateSeconds)}";
            var original = HostPower.Original(current.Id);
            if (current.Awake)
            {
                target = original;
                ChangePlan.Content = original == null ? "已保持唤醒" : "恢复原计时";
                PlanHint.Text = "当前计划不会因空闲自动睡眠或休眠。仍可关闭屏幕、锁定电脑或手动关机。";
            }
            else
            {
                target = current.StayAwake;
                PlanHint.Text = "进入睡眠或休眠后无法直接连接。保持唤醒会增加耗电，只修改当前计划的插电计时，屏幕和电池设置保持不变。";
            }
            ChangePlan.IsEnabled = target != null;
        }
        catch (Exception ex) when (ex is Win32Exception or IOException or InvalidDataException or UnauthorizedAccessException)
        {
            PlanHint.Text = $"请在 Windows 电源设置中核对。{ex.Message}";
        }
    }

    void Refresh(object sender, RoutedEventArgs args) => RefreshStatus();

    void RefreshLogin()
    {
        try
        {
            LoginTray.IsChecked = WindowOptions.AtLogin;
            LoginTray.IsEnabled = true;
            LoginHint.Text = LoginTray.IsChecked == true
                ? "若托盘未显示，请检查 Windows「启动应用」是否允许 Orbit。"
                : "退出托盘后，正在运行的服务仍会保留。";
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or System.Security.SecurityException)
        {
            LoginTray.IsChecked = null;
            LoginTray.IsEnabled = false;
            LoginHint.Text = $"无法读取登录启动项。{ex.Message}";
        }
    }

    void ChangeLogin(object sender, RoutedEventArgs args)
    {
        try { WindowOptions.AtLogin = LoginTray.IsChecked == true; }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or System.Security.SecurityException)
        {
            MessageBox.Show(this, ex.Message, "Orbit · 未能保存登录设置", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        RefreshLogin();
    }

    async void EnableAutomatic(object sender, RoutedEventArgs args)
    {
        var (name, display, detail) = sender == ApolloAuto
            ? ("ApolloService", "Apollo", "开机后，已配对的设备可请求连接桌面。")
            : (DirectNetwork.Service, "Orbit Direct", "开机后，电脑将自动连接发现节点并加入异地直连网络。");
        await ConfirmChange($"将 {display} 设为开机自动启动？\n\n{detail}这一步只修改启动方式，不会立即启动或重启服务。",
            "--auto-start", name);
    }

    async void ToggleCrashRestart(object sender, RoutedEventArgs args)
    {
        if (crashRestart is not bool enabled) return;
        string question = enabled
            ? "关闭 Windows 蓝屏后自动重启？\n\n发生蓝屏时可能需要到电脑前手动重启。"
            : "开启 Windows 蓝屏后自动重启？\n\n蓝屏后系统会尝试自行重启，可能来不及查看错误码。此设置不会重启当前电脑，也无法处理整机卡死。";
        await ConfirmChange(question, "--crash-restart", enabled ? "off" : "on");
    }

    async Task ConfirmChange(string question, params string[] arguments)
    {
        if (MessageBox.Show(this, question, "Orbit · 后台与电源", MessageBoxButton.YesNo,
            MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes) return;
        IsEnabled = false;
        try { await App.Elevated(arguments); }
        catch (Exception ex) when (App.Recoverable(ex))
        {
            string reason = ex is Win32Exception { NativeErrorCode: 1223 } ? "已取消管理员授权。" : ex.Message;
            MessageBox.Show(this, reason, "Orbit · 操作未完成", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        finally
        {
            IsEnabled = true;
            RefreshStatus();
        }
    }

    void Change(object sender, RoutedEventArgs args)
    {
        if (current is not { } shown || target is not { } requested) return;
        var question = requested.Awake
            ? "将当前电源计划的插电睡眠和休眠计时都设为「从不」？\n\n这会增加耗电。退出 Orbit 或重启后仍生效，可在这里恢复原计时。"
            : $"恢复插电计时？\n\n睡眠   {PowerPlan.Delay(requested.SleepSeconds)}\n休眠   {PowerPlan.Delay(requested.HibernateSeconds)}";
        if (MessageBox.Show(this, question, "Orbit · 后台与电源", MessageBoxButton.YesNo,
            MessageBoxImage.Question, MessageBoxResult.No) != MessageBoxResult.Yes) return;
        try { HostPower.Apply(shown, requested); }
        catch (Exception ex) when (ex is Win32Exception or IOException or InvalidDataException or UnauthorizedAccessException or InvalidOperationException)
        {
            MessageBox.Show(this, ex.Message, "Orbit · 请核对电源设置", MessageBoxButton.OK, MessageBoxImage.Warning);
        }
        RefreshStatus();
    }

    void OpenSystemPower(object sender, RoutedEventArgs args)
    {
        try { Process.Start(new ProcessStartInfo("ms-settings:powersleep") { UseShellExecute = true })?.Dispose(); }
        catch (Win32Exception ex) { MessageBox.Show(this, ex.Message, "Orbit"); }
    }
}
