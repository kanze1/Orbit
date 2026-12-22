using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Security.Principal;
using System.Threading.Tasks;
using Microsoft.Win32;

namespace Orbit.Engine;

/// <summary>Provision only a new installation. Never repair or take over an existing host.</summary>
public static class ApolloSetup
{
    internal const string Installer = "Apollo-0.4.6.exe";
    internal const string Digest = "42B2AEFAACB3474511517A56B96EE9F0517F30AC38B5DD2FDA9FD5B478F5021A";
    internal const string Config = """
        origin_web_ui_allowed = pc
        lan_encryption_mode = 2
        wan_encryption_mode = 2
        upnp = disabled
        address_family = ipv4

        """;
    private const string Services = @"SYSTEM\CurrentControlSet\Services\";
    private const string DisplayDevices = @"SYSTEM\CurrentControlSet\Enum\ROOT\DISPLAY";
    private static readonly string Programs = Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles);
    private static readonly string Folder = Path.Combine(Programs, "Apollo");
    internal static readonly string Server = Path.Combine(Folder, "sunshine.exe");

    private static bool HasService(string name)
    {
        using var key = Registry.LocalMachine.OpenSubKey(Services + name);
        return key != null;
    }

    public static bool Installed => HasService("ApolloService");

    private static bool HasDisplayDriver()
    {
        using var devices = Registry.LocalMachine.OpenSubKey(DisplayDevices);
        if (devices == null) return false;
        foreach (var id in devices.GetSubKeyNames())
        {
            using var node = devices.OpenSubKey(id);
            if (node?.GetValue("HardwareID") is string[] ids &&
                ids.Contains(@"Root\SudoMaker\SudoVDA", StringComparer.OrdinalIgnoreCase)) return true;
        }
        return false;
    }

    private static bool HasUninstaller()
    {
        foreach (var view in new[] { RegistryView.Registry32, RegistryView.Registry64 })
        {
            using var machine = RegistryKey.OpenBaseKey(RegistryHive.LocalMachine, view);
            using var entries = machine.OpenSubKey(@"SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall");
            if (entries == null) continue;
            foreach (var key in entries.GetSubKeyNames())
            {
                using var entry = entries.OpenSubKey(key);
                string name = (entry?.GetValue("DisplayName") as string ?? key).Split(' ')[0];
                if (name.Equals("Apollo", StringComparison.OrdinalIgnoreCase)
                    || name.Equals("Sunshine", StringComparison.OrdinalIgnoreCase)) return true;
            }
        }
        return false;
    }

    internal static void CheckForConflicts()
    {
        if (Installed || Directory.Exists(Folder) || HasService("SunshineSvc") || HasService("SunshineService") ||
            File.Exists(Path.Combine(Programs, "Sunshine", "sunshine.exe")) ||
            Process.GetProcessesByName("sunshine").Length != 0 || HasUninstaller())
            throw new ApolloException("检测到 Apollo、Sunshine 或旧安装目录。为保留原配置，已停止安装。");
        if (HasDisplayDriver())
            throw new ApolloException("检测到已有 SudoVDA 虚拟显示器。已停止安装，避免替换驱动。");
    }

    internal static void VerifyInstaller(Stream stream)
    {
        if (Convert.ToHexString(SHA256.HashData(stream)) != Digest)
            throw new ApolloException("Apollo 安装包 SHA-256 校验失败，请重新提取原版组件。");
    }

    public static Task InstallAsync() => Task.Run(Install);

    private static async Task Install()
    {
        using var identity = WindowsIdentity.GetCurrent();
        if (!Environment.Is64BitProcess || !new WindowsPrincipal(identity).IsInRole(WindowsBuiltInRole.Administrator))
            throw new ApolloException("安装 Apollo 需要 64 位 Windows 管理员权限。");
        try
        {
            CheckForConflicts();
            var firewall = new ApolloFirewall();
            firewall.CheckPolicy();
            var source = Path.Combine(Programs, "Orbit", "Components", Installer);
            // Execute only the verified copy in an administrator-owned directory.
            var setup = Path.Combine(Programs, $"Orbit-Apollo-{Guid.NewGuid():N}.exe");
            if (File.Exists(source)) File.Copy(source, setup);
            else UpstreamPackage.CreateFile(setup, await UpstreamPackage.Apollo.Download());
            try
            {
                using var locked = File.OpenRead(setup);
                VerifyInstaller(locked);
                string config = Path.Combine(Folder, "config", "sunshine.conf");
                Directory.CreateDirectory(Path.GetDirectoryName(config)!);
                using (var file = new FileStream(config, FileMode.CreateNew, FileAccess.Write))
                using (var writer = new StreamWriter(file))
                    writer.Write(Config);

                // NSIS adds two broad app rules before starting the service. Deny inbound until
                // their effective scope has been checked. Preserve the guard on partial failures.
                firewall.BlockDuringInstall();
                using var installer = Process.Start(new ProcessStartInfo
                {
                    FileName = setup,
                    WorkingDirectory = Programs,
                    Arguments = $"/S /D={Folder}", // NSIS requires /D last and unquoted.
                    UseShellExecute = false,
                    CreateNoWindow = true
                }) ?? throw new ApolloException("无法启动 Apollo 安装程序。");
                installer.WaitForExit();
                if (installer.ExitCode != 0)
                    throw new ApolloException($"Apollo 安装程序退出码 {installer.ExitCode}，仍阻止入站连接。");
                if (!File.Exists(Server) || File.ReadAllText(config) != Config)
                    throw new ApolloException("Apollo 文件或安全配置校验失败，仍阻止入站连接。");
                firewall.RestrictAndUnblock();
                using var service = Registry.LocalMachine.OpenSubKey(Services + "ApolloService");
                if (service?.GetValue("Start") is not 2 || Process.GetProcessesByName("sunshinesvc").Length == 0)
                    throw new ApolloException("Apollo 已写入磁盘，系统服务未正常启动或未设为自动。请查看 Windows 服务。");
                if (!HasDisplayDriver() || !File.Exists(Path.Combine(Environment.SystemDirectory, "drivers", "UMDF", "SudoVDA.dll")))
                    throw new ApolloException("Apollo 已安装，未检测到完整的 SudoVDA 虚拟显示驱动。请查看设备管理器。");
            }
            finally { File.Delete(setup); }
        }
        catch (Exception e) when (e is Win32Exception or COMException or IOException or UnauthorizedAccessException
            or System.Security.SecurityException or CryptographicException)
        {
            throw new ApolloException($"Apollo 安装未完成，请检查系统服务与防火墙。{e.Message}", e);
        }
    }
}

/// <summary>Windows Defender Firewall API. Scope by program, inbound protocol, port and RFC1918 source.</summary>
internal sealed class ApolloFirewall
{
    private const string Guard = "Orbit - Apollo installation inbound block";
    private const string Lan = "10.0.0.0/255.0.0.0,172.16.0.0/255.240.0.0,192.168.0.0/255.255.0.0";
    private const int Inbound = 1, Block = 0, Allow = 1, Tcp = 6, Udp = 17;
    private readonly dynamic policy = Create("HNetCfg.FwPolicy2");
    private static object Create(string id) => Activator.CreateInstance(Type.GetTypeFromProgID(id, throwOnError: true)!)!;

    private IEnumerable<dynamic> Rules()
    {
        foreach (dynamic rule in policy.Rules)
        {
            if (rule.Direction == Inbound &&
                string.Equals((string?)rule.ApplicationName, ApolloSetup.Server, StringComparison.OrdinalIgnoreCase))
                yield return rule;
        }
    }

    public void CheckPolicy()
    {
        // A local allow rule cannot enforce scope if another profile allows inbound by default.
        foreach (int profile in new[] { 1, 2, 4 }) // Domain, Private, Public
            if (policy.LocalPolicyModifyState != 0 || !policy.FirewallEnabled[profile] ||
                policy.DefaultInboundAction[profile] != Block || policy.BlockAllInboundTraffic[profile])
                throw new ApolloException("Windows 防火墙策略无法保证仅私网接入，已停止安装。");
        if (Rules().Any()) throw new ApolloException("检测到已有 Apollo 防火墙规则，已停止安装。");
    }

    internal static dynamic NewRule() => Create("HNetCfg.FwRule");

    public void BlockDuringInstall()
    {
        dynamic guard = NewRule();
        guard.Name = Guard;
        guard.ApplicationName = ApolloSetup.Server;
        guard.Direction = Inbound;
        guard.Action = Block;
        guard.Enabled = true;
        policy.Rules.Add(guard);
        if (!Rules().Any(r => r.Name == Guard && r.Action == Block && r.Enabled))
            throw new ApolloException("无法确认安装期间的防火墙保护，已停止安装。");
    }

    private static string Ports(int protocol) => protocol switch
    {
        Tcp => "47984,47989,48010",
        Udp => "47998-48000",
        _ => throw new ApolloException("检测到意外的 Apollo 协议，仍阻止入站连接。")
    };

    internal static void Restrict(dynamic rule)
    {
        rule.LocalPorts = Ports((int)rule.Protocol);
        rule.RemoteAddresses = Lan;
        rule.EdgeTraversal = false;
    }

    internal static bool IsRestricted(dynamic rule) =>
        rule.Enabled && rule.Action == Allow && !rule.EdgeTraversal &&
        SameItems((string)rule.RemoteAddresses, Lan) && SameItems((string)rule.LocalPorts, Ports((int)rule.Protocol));

    private static bool SameItems(string actual, string expected) =>
        actual.Split(',').ToHashSet(StringComparer.Ordinal).SetEquals(expected.Split(','));

    public void RestrictAndUnblock()
    {
        var stock = Rules().Where(r => r.Name == "Apollo" && r.Action == Allow).ToList();
        foreach (var rule in stock) Restrict(rule);
        var inbound = Rules().Where(r => r.Name != Guard).ToList();
        if (inbound.Count != 2 || !inbound.All(r => r.Name == "Apollo" && IsRestricted(r)) ||
            !inbound.Select(r => (int)r.Protocol).ToHashSet().SetEquals([Tcp, Udp]))
            throw new ApolloException("Apollo 的私网端口规则未通过校验，仍阻止入站连接。");
        policy.Rules.Remove(Guard);
        if (Rules().Any(r => r.Name == Guard))
            throw new ApolloException("安装保护规则未解除，仍阻止入站连接。");
    }
}
