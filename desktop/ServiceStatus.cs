using Microsoft.Win32;
using System;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.ServiceProcess;
using System.Threading.Tasks;

namespace Orbit;

internal sealed record ServiceStatus(ServiceControllerStatus? Status, ServiceStartMode? Start, string? Error = null)
{
    internal bool Running => Status == ServiceControllerStatus.Running;
    internal bool Stopped => Status == ServiceControllerStatus.Stopped;
    internal bool Automatic => Start == ServiceStartMode.Automatic;
    internal bool CanSetAutomatic => Start is ServiceStartMode.Manual or ServiceStartMode.Disabled;

    internal string State => Status switch
    {
        ServiceControllerStatus.Running => "运行中",
        ServiceControllerStatus.Stopped => "已停止",
        ServiceControllerStatus.Paused => "已暂停",
        null => Error == null ? "未安装" : "无法读取",
        _ => "切换中"
    };

    internal string Startup => Start switch
    {
        ServiceStartMode.Automatic => "自动",
        ServiceStartMode.Manual => "手动",
        ServiceStartMode.Disabled => "已禁用",
        null => "—",
        _ => Start.Value.ToString()
    };

    internal static ServiceStatus Read(string name)
    {
        try
        {
            using var service = new ServiceController(name);
            return new(service.Status, service.StartType);
        }
        catch (InvalidOperationException ex) when (ex.InnerException is Win32Exception { NativeErrorCode: 1060 })
        {
            return new(null, null);
        }
        catch (Exception ex) when (ex is Win32Exception or InvalidOperationException)
        {
            return new(null, null, ex.Message);
        }
    }

    // Recheck the fixed service identity in the elevated process before making a change.
    internal static void RequireManaged(string name)
    {
        switch (name)
        {
            case "ApolloService":
                string expected = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),
                    "Apollo", "tools", "sunshinesvc.exe");
                string? registered = Registry.GetValue(
                    @"HKEY_LOCAL_MACHINE\SYSTEM\CurrentControlSet\Services\ApolloService", "ImagePath", null) as string;
                if (!string.Equals(registered?.Trim().Trim('"'), expected, StringComparison.OrdinalIgnoreCase) || !File.Exists(expected))
                    throw new InvalidOperationException("Apollo 服务路径异常，请检查安装。");
                break;
            case DirectNetwork.Service:
                if (!DirectNetwork.OwnService || !DirectNetwork.Configured)
                    throw new InvalidOperationException("Orbit Direct 服务路径或配置异常，请检查安装。");
                break;
            default:
                throw new InvalidOperationException("不支持的服务。");
        }
    }

    internal static async Task SetAutomaticAsync(string name)
    {
        RequireManaged(name);
        var current = Read(name);
        if (current.Automatic) return;
        if (!current.CanSetAutomatic) throw new InvalidOperationException(current.Error ?? "无法修改此服务的启动方式。");
        var request = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "sc.exe"))
        {
            UseShellExecute = false, CreateNoWindow = true,
            ArgumentList = { "config", name, "start=", "auto" }
        };
        using var child = Process.Start(request) ?? throw new IOException("无法启动 Windows 服务管理器。");
        await child.WaitForExitAsync();
        if (child.ExitCode != 0) throw new Win32Exception(child.ExitCode);
        if (!Read(name).Automatic) throw new IOException("Windows 未应用自动启动设置。");
    }
}
