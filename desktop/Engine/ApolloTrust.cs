using System;
using System.IO;
using System.Net;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.Win32;
using Microsoft.Win32.SafeHandles;

namespace Orbit.Engine;

/// <summary>Trust only the installed local Apollo service when bootstrapping its self-signed TLS certificate.</summary>
internal static class ApolloTrust
{
    private const int AfInet = 2;
    private const int TcpTableOwnerPidAll = 5;
    private const int TcpEstablished = 5;
    private const int InsufficientBuffer = 122;
    private const int QueryLimitedInformation = 0x1000;

    [StructLayout(LayoutKind.Sequential)]
    private struct TcpRow
    {
        public uint State, LocalAddress, LocalPort, RemoteAddress, RemotePort, Pid;
    }

    [DllImport("iphlpapi.dll")]
    private static extern int GetExtendedTcpTable([Out] byte[]? table, ref int size,
        bool sort, int family, int tableClass, int reserved);

    [DllImport("kernel32.dll")]
    private static extern SafeProcessHandle OpenProcess(int access, bool inherit, uint pid);

    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    private static extern bool QueryFullProcessImageName(SafeProcessHandle process, int flags,
        StringBuilder path, ref int length);

    // The service protects config\credentials from normal users. Check who owns the
    // responding socket before trusting or sending a password to the loopback port.
    public static bool IsApollo(int port)
    {
        const string serviceKey = @"HKEY_LOCAL_MACHINE\SYSTEM\CurrentControlSet\Services\ApolloService";
        if (Registry.GetValue(serviceKey, "ImagePath", null) is not string image) return false;
        var service = image.Trim().Trim('"');
        if (!Path.IsPathFullyQualified(service) ||
            !service.EndsWith(@"\tools\sunshinesvc.exe", StringComparison.OrdinalIgnoreCase)) return false;
        string host = Path.Combine(Path.GetDirectoryName(Path.GetDirectoryName(service))!, "sunshine.exe");
        return OwnsConnection(port, host);
    }

    internal static bool OwnsConnection(int port, string host)
    {
        int size = 0;
        if (GetExtendedTcpTable(null, ref size, false, AfInet, TcpTableOwnerPidAll, 0) != InsufficientBuffer)
            return false;
        var table = new byte[size];
        if (GetExtendedTcpTable(table, ref size, false, AfInet, TcpTableOwnerPidAll, 0) != 0) return false;
        uint loopback = BitConverter.ToUInt32(IPAddress.Loopback.GetAddressBytes());
        int count = BitConverter.ToInt32(table, 0);
        var rows = MemoryMarshal.Cast<byte, TcpRow>(table.AsSpan(sizeof(int)))[..count];
        bool found = false;
        foreach (var row in rows)
        {
            if (row.State != TcpEstablished || row.LocalAddress != loopback || row.RemoteAddress != loopback ||
                (ushort)IPAddress.NetworkToHostOrder((short)row.LocalPort) != port) continue;
            using var process = OpenProcess(QueryLimitedInformation, false, row.Pid);
            var path = new StringBuilder(32768);
            int length = path.Capacity;
            if (process.IsInvalid || !QueryFullProcessImageName(process, 0, path, ref length) ||
                !host.Equals(path.ToString(), StringComparison.OrdinalIgnoreCase)) return false;
            found = true;
        }
        return found;
    }
}

internal sealed class AccountStore(string path)
{
    internal sealed record Account(string Username, string Password, string Certificate)
    {
        public override string ToString() => nameof(Account);
    }

    public Account? Load()
    {
        if (!File.Exists(path)) return null;
        try
        {
            var clear = ProtectedData.Unprotect(File.ReadAllBytes(path), null, DataProtectionScope.CurrentUser);
            try
            {
                var saved = JsonSerializer.Deserialize<Account>(clear);
                if (saved?.Certificate?.Length != 64 || string.IsNullOrEmpty(saved.Password) ||
                    string.IsNullOrEmpty(saved.Username)) throw new JsonException();
                return saved;
            }
            finally { CryptographicOperations.ZeroMemory(clear); }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or CryptographicException or JsonException)
        {
            throw new ApolloException("当前 Windows 用户无法读取本机保存的 Apollo 凭据。", e);
        }
    }

    public void Save(Account account)
    {
        var temporary = path + "." + Path.GetRandomFileName();
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            var clear = JsonSerializer.SerializeToUtf8Bytes(account);
            try
            {
                File.WriteAllBytes(temporary, ProtectedData.Protect(clear, null, DataProtectionScope.CurrentUser));
                File.Move(temporary, path, overwrite: true);
            }
            finally { CryptographicOperations.ZeroMemory(clear); }
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or CryptographicException)
        {
            throw new ApolloException("无法为当前 Windows 用户加密保存 Apollo 凭据。", e);
        }
    }
}
