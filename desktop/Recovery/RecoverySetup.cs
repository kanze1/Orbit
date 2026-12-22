using Microsoft.Win32;
using System;
using System.ComponentModel;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.ServiceProcess;
using System.Threading.Tasks;
using Orbit.Engine;

namespace Orbit;

// The device, allowed transports and force permission change in one registry write.
internal sealed record RecoveryPermission(string Grant, bool Direct, bool Force)
{
    internal string Encoded => $"{Grant}|{(Direct ? "direct" : "lan")}|{(Force ? "force" : "normal")}";
    internal static RecoveryPermission? Parse(string? value) => value?.Split('|') switch
    {
        [var grant, var scope, var mode] when scope is "lan" or "direct" && mode is "normal" or "force" =>
            new(grant, scope == "direct", mode == "force"),
        _ => null
    };
}

internal static class RecoverySetup
{
    internal const string Name = "OrbitRecovery";
    const string RuleName = "Orbit - Recovery (paired tablet)";
    const string ServiceKey = @"SYSTEM\CurrentControlSet\Services\" + Name;
    const string Parameters = ServiceKey + @"\Parameters";
    static readonly string Exe = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Orbit", "Orbit.exe");
    static readonly string Command = $"\"{Exe}\" --recovery-host";
    static string? Registered => Registry.GetValue(@"HKEY_LOCAL_MACHINE\" + ServiceKey, "ImagePath", null) as string;
    internal static RecoveryPermission? Permission => RecoveryPermission.Parse(
        Registry.GetValue(@"HKEY_LOCAL_MACHINE\" + Parameters, "Grant", null) as string);
    static readonly TimeSpan Transition = TimeSpan.FromSeconds(20);

    [StructLayout(LayoutKind.Sequential)]
    struct ServiceProcessStatus
    {
        public uint Type, State, Accepted, Exit, ServiceExit, Checkpoint, WaitHint;
        public int Pid;
        public uint Flags;
    }

    [DllImport("advapi32.dll", SetLastError = true)]
    static extern bool QueryServiceStatusEx(SafeHandle handle, int level, out ServiceProcessStatus status,
        int size, out int required);

    static void RequireManaged()
    {
        if (!string.Equals(Environment.ProcessPath, Exe, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("请在已安装的 Orbit 中设置平板重启。");
        if (Registered is string path && !path.Equals(Command, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("OrbitRecovery 服务路径不匹配，已停止操作。");
    }

    static async Task Configure(params string[] arguments)
    {
        var command = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "sc.exe"))
        {
            UseShellExecute = false, CreateNoWindow = true
        };
        foreach (string argument in arguments) command.ArgumentList.Add(argument);
        using var child = Process.Start(command) ?? throw new IOException("无法打开 Windows 服务管理器。");
        await child.WaitForExitAsync();
        if (child.ExitCode != 0) throw new Win32Exception(child.ExitCode);
    }

    static void Firewall(bool enable)
    {
        try
        {
            dynamic policy = Activator.CreateInstance(Type.GetTypeFromProgID("HNetCfg.FwPolicy2", true)!)!;
            policy.Rules.Remove(RuleName);
            if (!enable) return;
            dynamic rule = ApolloFirewall.NewRule();
            rule.Name = RuleName;
            rule.ApplicationName = Exe;
            rule.Protocol = 6; // TCP
            rule.LocalPorts = RecoveryHost.Port.ToString(CultureInfo.InvariantCulture);
            rule.RemoteAddresses = "LocalSubnet";
            rule.Direction = 1; // Inbound
            rule.Action = 1; // Allow
            rule.EdgeTraversal = false;
            rule.Enabled = true;
            policy.Rules.Add(rule);
        }
        catch (COMException ex) { throw new IOException("无法更新平板重启防火墙规则。", ex); }
    }

    internal static async Task SetRunning(bool online)
    {
        RequireManaged();
        if (Registered == null) throw new IOException("平板重启服务未安装。");
        using var service = new ServiceController(Name);
        var desired = online ? ServiceControllerStatus.Running : ServiceControllerStatus.Stopped;
        if (service.Status == desired) return;
        if (online)
        {
            service.Start();
            await Task.Run(() => service.WaitForStatus(desired, Transition));
            return;
        }
        if (!QueryServiceStatusEx(service.ServiceHandle, 0, out var state, Marshal.SizeOf<ServiceProcessStatus>(), out _))
            throw new Win32Exception(Marshal.GetLastWin32Error());
        using var process = Process.GetProcessById(state.Pid);
        _ = process.Handle;
        service.Stop();
        await Task.Run(() => service.WaitForStatus(desired, Transition));
        await process.WaitForExitAsync().WaitAsync(Transition);
    }

    internal static async Task Enable(RecoveryPermission desired)
    {
        RequireManaged();
        ServiceStatus.RequireManaged("ApolloService");
        if (desired.Direct) ServiceStatus.RequireManaged(DirectNetwork.Service);
        if (!RecoveryDevice.Read().Any(d => d.Grant == desired.Grant))
            throw new InvalidOperationException("设备配对或控制权限已变更，请重新选择。");
        bool created = Registered == null;
        if (created)
            await Configure("create", Name, "binPath=", Command, "start=", "demand", "DisplayName=", "Orbit Recovery");
        bool committed = false;
        var old = Permission;
        try
        {
            RequireManaged();
            // Restrict the Windows service token to directory traversal and local restart.
            await Configure("privs", Name, "SeChangeNotifyPrivilege/SeShutdownPrivilege");
            await Configure("failure", Name, "reset=", "86400", "actions=", "restart/5000/restart/30000");
            Firewall(true);
            using var key = Registry.LocalMachine.CreateSubKey(Parameters);
            key.SetValue("Grant", desired.Encoded);
            await SetRunning(true);
            await Configure("config", Name, "start=", "auto");
            var current = ServiceStatus.Read(Name);
            committed = Permission == desired && current.Automatic && current.Running;
            if (!committed) throw new IOException("启动状态或授权未生效，请重新检查。");
        }
        finally
        {
            if (!committed)
            {
                if (created) await Disable();
                else
                {
                    using var key = Registry.LocalMachine.CreateSubKey(Parameters);
                    if (old == null) key.DeleteValue("Grant", false);
                    else key.SetValue("Grant", old.Encoded);
                }
            }
        }
    }

    internal static async Task Disable()
    {
        RequireManaged();
        if (Registered != null)
        {
            Registry.LocalMachine.DeleteSubKey(Parameters, false);
            await SetRunning(false);
        }
        Firewall(false);
        if (Registered != null) await Configure("delete", Name);
    }
}
