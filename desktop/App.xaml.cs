using Orbit.Engine;
using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Net.NetworkInformation;
using System.Security.Cryptography;
using System.Threading.Tasks;
using System.Windows;

namespace Orbit;

public partial class App : Application
{
    DesktopShell? shell;

    protected override void OnExit(ExitEventArgs e)
    {
        shell?.Dispose();
        base.OnExit(e);
    }

    internal static bool Recoverable(Exception ex) => ex is ApolloException or IOException or UnauthorizedAccessException
        or InvalidOperationException or Win32Exception or CryptographicException or System.TimeoutException
        or System.ServiceProcess.TimeoutException or NetworkInformationException or InvalidDataException
        or System.Security.SecurityException;

    internal static async Task Elevated(params string[] arguments)
    {
        var exe = Environment.ProcessPath ?? throw new IOException("无法定位 Orbit。");
        var request = new ProcessStartInfo(exe) { UseShellExecute = true, Verb = "runas", WorkingDirectory = AppContext.BaseDirectory };
        foreach (string value in arguments) request.ArgumentList.Add(value);
        using var child = Process.Start(request) ?? throw new IOException("无法启动 Orbit 管理助手。");
        await child.WaitForExitAsync();
        if (child.ExitCode != 0) throw new IOException("操作未完成。请核对组件状态后刷新。");
    }

    protected override async void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        ShutdownMode = ShutdownMode.OnExplicitShutdown;
        if (e.Args is ["--recovery-host"])
        {
            using var host = new RecoveryHost();
            System.ServiceProcess.ServiceBase.Run(host);
            Shutdown();
            return;
        }
        try
        {
            switch (e.Args)
            {
                case []:
                case ["--tray"]:
                    shell = DesktopShell.Start(this, e.Args.Length != 0);
                    if (shell == null) Shutdown();
                    return;
                case ["--install-apollo"]: await ApolloSetup.InstallAsync(); break;
                case ["--allow-recovery", var value] when RecoveryPermission.Parse(value) is { } permission:
                    await RecoverySetup.Enable(permission);
                    break;
                case ["--disable-recovery"]: await RecoverySetup.Disable(); break;
                case ["--pause-recovery"]:
                    if (ServiceStatus.Read(RecoverySetup.Name).Stopped) { Shutdown(10); return; }
                    await RecoverySetup.SetRunning(false);
                    break;
                case ["--resume-recovery"]: await RecoverySetup.SetRunning(true); break;
                case ["--enable-direct"]: await DirectNetwork.ChangeAsync(true); break;
                case ["--direct-settings", var endpoint, var mtu]: await DirectNetwork.ChangeAsync(true, new(endpoint, mtu)); break;
                case ["--start-apollo"]: await StartApollo(); break;
                case ["--auto-start", var name]: await ServiceStatus.SetAutomaticAsync(name); break;
                case ["--crash-restart", "on"]: HostPower.SetCrashRestart(true); break;
                case ["--crash-restart", "off"]: HostPower.SetCrashRestart(false); break;
                case ["--disable-direct"]: await DirectNetwork.ChangeAsync(false); break;
                default: Shutdown(2); return;
            }
            Shutdown(0);
        }
        catch (Exception ex) when (Recoverable(ex))
        {
            MessageBox.Show(ex.Message, "Orbit · 操作未完成", MessageBoxButton.OK, MessageBoxImage.Error);
            Shutdown(1);
        }
    }

    static async Task StartApollo()
    {
        ServiceStatus.RequireManaged("ApolloService");
        using var service = new System.ServiceProcess.ServiceController("ApolloService");
        if (service.Status == System.ServiceProcess.ServiceControllerStatus.Stopped) service.Start();
        await Task.Run(() => service.WaitForStatus(
            System.ServiceProcess.ServiceControllerStatus.Running, TimeSpan.FromSeconds(20)));
    }
}
