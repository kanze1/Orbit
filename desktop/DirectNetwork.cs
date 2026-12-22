using System;
using System.Diagnostics;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Reflection;
using System.Security.AccessControl;
using System.Security.Cryptography;
using System.Security.Principal;
using System.ServiceProcess;
using System.Text.RegularExpressions;
using System.Threading.Tasks;
using Microsoft.Win32;
using Orbit.Engine;

namespace Orbit;

internal sealed record DirectOptions(string Endpoint = "", string Mtu = "1380")
{
    internal static readonly string[] Sizes = ["1380", "1360", "1320"];
}

internal static class DirectNetwork
{
    public const string Host = "10.126.126.1";
    const string OldDiscovery = "tcp://public.easytier.top:11010";
    const string Discovery = "tcp://dreamlife.indevs.in:11010";
    internal const string Service = "OrbitDirect";
    static readonly string Root = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Orbit");
    static readonly string Tools = Path.Combine(Root, "Components");
    static readonly string Config = Path.Combine(Root, "direct.toml");
    static readonly string Core = Path.Combine(Tools, "easytier-core.exe");
    static readonly string Cli = Path.Combine(Tools, "easytier-cli.exe");
    static readonly string[] ServiceArguments =
        ["--config-file", Config, "--rpc-portal", "127.0.0.1:0", "--rpc-portal-whitelist", "::1/128"];

    static string? Registered => Registry.GetValue(@"HKEY_LOCAL_MACHINE\SYSTEM\CurrentControlSet\Services\" + Service, "ImagePath", null) as string;
    public static bool Installed => Registered != null;
    public static bool Configured => File.Exists(Config);
    public static bool OwnService => MatchesServiceCommand(Registered);
    internal static bool MatchesServiceCommand(string? command)
    {
        // EasyTier canonicalizes the executable with a Windows extended path prefix.
        static string Quote(string arg) => arg.Contains(' ') ? $"\"{arg}\"" : arg;
        static string Command(string core) => string.Join(" ", ServiceArguments.Prepend(core).Select(Quote));
        return string.Equals(command, Command(@"\\?\" + Core), StringComparison.OrdinalIgnoreCase)
            || string.Equals(command, Command(Core), StringComparison.OrdinalIgnoreCase);
    }
    public static bool Online => OwnService && Addresses().Any(x => x.ip == Host);
    public static (string label, string ip, bool physical)[] Addresses() => NetworkInterface.GetAllNetworkInterfaces()
        .Where(n => n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback)
        .SelectMany(n => n.GetIPProperties().UnicastAddresses.Where(x => x.Address.AddressFamily == AddressFamily.InterNetwork &&
            x.Address.GetAddressBytes() is [10, _, _, _] or [192, 168, _, _] or [172, >= 16 and <= 31, _, _])
            .Select(x => (n.Name, x.Address.ToString(), n.GetIPProperties().GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork))))
        .OrderByDescending(x => x.Item3).ToArray();

    const string Secondary = "tcp://us01.225284.xyz:11010";
    static string Entry(string endpoint) => $"[[peer]]\nuri = \"{endpoint}\"\n\n";
    internal static string Endpoint(string raw)
    {
        if (raw.Length == 0) return "";
        string value = raw.ToLowerInvariant();
        var match = Regex.Match(value, @"\A(tcp|udp)://([a-z0-9.-]{1,253}):([1-9][0-9]{0,4})\z");
        const string error = "请使用 tcp://主机:端口 或 udp://主机:端口，留空可清除备用节点。";
        if (!match.Success || !ushort.TryParse(match.Groups[3].Value, out _)) throw new InvalidDataException(error);
        string host = match.Groups[2].Value;
        var parts = host.Split('.');
        if (parts.Length < 2 || parts[^1] == "localhost" ||
            parts.Any(p => !Regex.IsMatch(p, @"\A[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\z")))
            throw new InvalidDataException(error);
        if (System.Net.IPAddress.TryParse(host, out var ip))
        {
            var octets = ip.GetAddressBytes();
            if (ip.ToString() != host || octets[0] is 0 or 127 or >= 224 || octets is [169,254,_,_])
                throw new InvalidDataException(error);
        }
        else if (!parts[^1].Any(char.IsAsciiLetter)) throw new InvalidDataException(error);
        if (value is Discovery or Secondary) throw new InvalidDataException("已内置该节点。");
        return value;
    }

    internal static string Render(string secret, DirectOptions? options = null)
    {
        if (!Regex.IsMatch(secret, @"\A[A-F0-9]{64}\z")) throw new InvalidDataException("无效的直连密钥。");
        using var file = new StreamReader(typeof(DirectNetwork).Assembly.GetManifestResourceStream("Orbit.peer.toml")!);
        var template = file.ReadToEnd().ReplaceLineEndings("\n");
        if (options != null)
        {
            if (!DirectOptions.Sizes.Contains(options.Mtu)) throw new InvalidDataException("不支持此隧道 MTU。");
            template = template.Replace("mtu = 1380", "mtu = " + options.Mtu);
            if (options.Endpoint != "") template = template.Replace("[flags]", Entry(Endpoint(options.Endpoint)) + "[flags]");
        }
        return template.Replace("{side}", "PC").Replace("{suffix}", "1")
            .Replace("{network}", secret[..16]).Replace("{key}", secret[16..]);
    }

    static DirectOptions Settings(string text)
    {
        var peers = Regex.Matches(text, @"(?m)^uri = ""([^""\r\n]+)""\r?$");
        var mtu = Regex.Match(text, @"(?m)^mtu = (\d+)\r?$").Groups[1].Value;
        return new(peers.Count == 3 ? Endpoint(peers[2].Groups[1].Value) : "", mtu);
    }
    internal static DirectOptions CurrentOptions => Configured ? Settings(UpgradeProfile(File.ReadAllText(Config))) : new();

    internal static string ReadSecret(string text)
    {
        string prefix = Regex.Match(text, "network_name\\s*=\\s*\"orbit-([0-9A-F]{16})\"").Groups[1].Value;
        string key = Regex.Match(text, "network_secret\\s*=\\s*\"([0-9A-F]{48})\"").Groups[1].Value;
        string secret = prefix + key;
        if (Render(secret, Settings(text)) != text.ReplaceLineEndings("\n"))
            throw new InvalidDataException("直连配置与 Orbit 模板不符，原配置已保留。");
        return secret;
    }

    // Validate all other fields, including the no-relay policy, before writing.
    internal static string UpgradeProfile(string text)
    {
        var updated = text.ReplaceLineEndings("\n").Replace(Entry(OldDiscovery), Entry(Discovery), StringComparison.Ordinal);
        updated = updated.Replace(Entry(Discovery) + "[flags]", Entry(Discovery) + Entry(Secondary) + "[flags]");
        // EasyTier creates an optional IPv6 listener for the IPv4 wildcard.
        // An explicit [::] listener would make IPv6 mandatory at startup.
        updated = updated.Replace("\nenable_ipv6 = false\n", "\nenable_ipv6 = true\n", StringComparison.Ordinal);
        ReadSecret(updated);
        return updated;
    }

    static void UpdateProfile(DirectOptions? options)
    {
        var original = File.ReadAllText(Config);
        var updated = UpgradeProfile(original);
        if (options != null) updated = Render(ReadSecret(updated), options);
        if (updated == original.ReplaceLineEndings("\n")) return;

        var file = new FileInfo(Config);
        var temporary = new FileInfo(Path.Combine(Root, Path.GetRandomFileName()));
        try
        {
            using (var fs = temporary.Create(FileMode.CreateNew, FileSystemRights.FullControl,
                FileShare.None, 4096, FileOptions.None, file.GetAccessControl()))
            using (var writer = new StreamWriter(fs))
                writer.Write(updated);
            File.Replace(temporary.FullName, Config, null);
        }
        finally { File.Delete(temporary.FullName); }
        if (!OwnService) return;
        using var service = new ServiceController(Service);
        if (service.Status != ServiceControllerStatus.Stopped)
        {
            service.Stop();
            service.WaitForStatus(ServiceControllerStatus.Stopped, TimeSpan.FromSeconds(20));
        }
    }

    public static string AddNetwork(string uri)
    {
        if (!Online || !uri.StartsWith($"art://{Host}:47989?", StringComparison.Ordinal))
            throw new InvalidOperationException("直连服务尚未就绪，无法生成邀请。");
        return uri + "&direct=" + ReadSecret(File.ReadAllText(Config));
    }

    static readonly (string Name, string Digest)[] Packages =
    [
        ("easytier-core.exe", "DA7EB2D24B5416F3D3407636949E964A0750E3F9DC53A828CB6799A57EAD445D"),
        ("easytier-cli.exe", "D8783E851E944B44A9B71B39FD02F227EC0A2A82B3165C55EAD5DD32DCDE53A1"),
        ("wintun.dll", "E5DA8447DC2C320EDC0FC52FA01885C103DE8C118481F683643CACC3220DAFCE")
    ];

    internal static void ExtractComponents(byte[] package, string directory)
    {
        UpstreamPackage.EasyTier.Verify(package);
        using var archive = new ZipArchive(new MemoryStream(package, false), ZipArchiveMode.Read);
        Directory.CreateDirectory(directory);
        foreach (var (name, digest) in Packages)
        {
            string path = Path.Combine(directory, name);
            if (File.Exists(path)) continue;
            var entry = archive.GetEntry("easytier-windows-x86_64/" + name)
                ?? throw new InvalidDataException($"上游组件中缺少 {name}。");
            using var input = entry.Open();
            var image = new byte[checked((int)entry.Length)];
            input.ReadExactly(image);
            if (Convert.ToHexString(SHA256.HashData(image)) != digest)
                throw new InvalidDataException($"{name} 的 SHA-256 校验失败。");
            UpstreamPackage.CreateFile(path, image);
        }
    }

    static void VerifyComponents()
    {
        foreach (var (name, digest) in Packages)
        {
            using var file = File.OpenRead(Path.Combine(Tools, name));
            if (Convert.ToHexString(SHA256.HashData(file)) != digest)
                throw new InvalidDataException($"{name} 组件校验失败，请核对安装目录。");
        }
    }

    static async Task Execute(params string[] args)
    {
        var info = new ProcessStartInfo(Cli) { WorkingDirectory = Tools, UseShellExecute = false, CreateNoWindow = true };
        foreach (var arg in new[] { "service", "--name", Service }.Concat(args)) info.ArgumentList.Add(arg);
        using var proc = Process.Start(info) ?? throw new IOException("无法启动 EasyTier 服务管理器。");
        await proc.WaitForExitAsync();
        if (proc.ExitCode != 0) throw new IOException($"EasyTier 服务操作 {args[0]} 失败，错误码 {proc.ExitCode}。");
    }

    internal static async Task<bool> WaitForAddressAsync()
    {
        var ready = new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
        void Changed(object? sender, EventArgs args) => ready.TrySetResult();
        using var timeout = new System.Threading.CancellationTokenSource(TimeSpan.FromSeconds(10));
        NetworkChange.NetworkAddressChanged += Changed;
        try
        {
            while (!Online)
            {
                await ready.Task.WaitAsync(timeout.Token);
                ready = new(TaskCreationOptions.RunContinuationsAsynchronously);
            }
            return true;
        }
        catch (OperationCanceledException) when (timeout.IsCancellationRequested) { return Online; }
        finally { NetworkChange.NetworkAddressChanged -= Changed; }
    }

    public static async Task ChangeAsync(bool enable, DirectOptions? options = null)
    {
        if (!Path.TrimEndingDirectorySeparator(AppContext.BaseDirectory).Equals(Root, StringComparison.OrdinalIgnoreCase))
            throw new InvalidOperationException("请先安装标准 Windows 版 Orbit，再管理异地直连。");
        if (Installed && !OwnService) throw new InvalidOperationException("服务名 OrbitDirect 已被其他程序占用。");
        if (options != null && (!OwnService || !Configured)) throw new InvalidOperationException("请先启用异地直连。");
        if (enable && !Installed && Packages.Any(p => !File.Exists(Path.Combine(Tools, p.Name))))
            ExtractComponents(await UpstreamPackage.EasyTier.Download(), Tools);
        if (enable || OwnService) VerifyComponents();
        if (!enable)
        {
            if (OwnService) await Execute("uninstall");
            if (Configured) File.Delete(Config);
            return;
        }
        if (!Installed && Addresses().Any(x => x.ip.StartsWith("10.126.126.", StringComparison.Ordinal)))
            throw new InvalidOperationException("10.126.126.0/24 已由其他网络占用。");
        if (!Configured)
        {
            // System service reads a file, never a key in process arguments or a user-writable config.
            var acl = new FileSecurity();
            acl.SetAccessRuleProtection(true, false);
            foreach (var sid in new[] { WellKnownSidType.LocalSystemSid, WellKnownSidType.BuiltinAdministratorsSid })
                acl.AddAccessRule(new FileSystemAccessRule(new SecurityIdentifier(sid, null), FileSystemRights.FullControl, AccessControlType.Allow));
            acl.AddAccessRule(new FileSystemAccessRule(WindowsIdentity.GetCurrent().User!, FileSystemRights.Read, AccessControlType.Allow));
            using var fs = new FileInfo(Config).Create(FileMode.CreateNew, FileSystemRights.FullControl, FileShare.None, 4096, FileOptions.None, acl);
            using var writer = new StreamWriter(fs);
            writer.Write(Render(Convert.ToHexString(RandomNumberGenerator.GetBytes(32))));
        }
        else UpdateProfile(options);
        // The RPC listener is IPv4 loopback only. No IPv4 client is whitelisted.
        if (!Installed)
            await Execute(["install", "--display-name", "Orbit Direct", "--core-path", Core, "--", .. ServiceArguments]);
        if (!OwnService) throw new InvalidOperationException("未找到新建的 Orbit 服务。");
        using var service = new ServiceController(Service);
        if (service.Status == ServiceControllerStatus.Stopped) await Execute("start");
        service.WaitForStatus(ServiceControllerStatus.Running, TimeSpan.FromSeconds(20));
    }
}
