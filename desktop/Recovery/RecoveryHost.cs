using System;
using System.Buffers.Binary;
using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.ServiceProcess;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using Orbit.Engine;

namespace Orbit;

// The ACL is a single explicit grant, further restricted by Apollo's live client list.
// Re-pairing (new UUID or cert) and removing desktop control both invalidate it.
internal sealed record RecoveryDevice(string Name, Guid Id, string Pin)
{
    internal string Grant => $"{Id:D}/{Pin}";
    internal static readonly string Config = Path.Combine(Path.GetDirectoryName(ApolloSetup.Server)!, "config");
    internal static RecoveryDevice[] Read() => Parse(File.ReadAllBytes(Path.Combine(Config, "sunshine_state.json")));

    internal static RecoveryDevice[] Parse(byte[] data)
    {
        try
        {
            using var state = JsonDocument.Parse(data);
            return state.RootElement.GetProperty("root").GetProperty("named_devices").EnumerateArray()
                .Where(d => new DeviceAccess(d.GetProperty("perm").GetUInt32()).Control == true)
                .Select(d =>
                {
                    using var certificate = X509Certificate2.CreateFromPem(d.GetProperty("cert").GetString());
                    return new RecoveryDevice(d.GetProperty("name").GetString() ?? "平板",
                        d.GetProperty("uuid").GetGuid(), certificate.GetCertHashString(HashAlgorithmName.SHA256));
                }).ToArray();
        }
        catch (Exception ex) when (ex is JsonException or System.Collections.Generic.KeyNotFoundException
            or FormatException or InvalidOperationException or CryptographicException or ArgumentException)
        {
            throw new InvalidDataException("无法读取 Apollo 的配对信息。请检查配对状态。", ex);
        }
    }
}

internal sealed class RecoveryHost : ServiceBase
{
    internal const int Port = 47995;
    const int MaximumSessions = 4;
    readonly CancellationTokenSource stopping = new();
    readonly TcpListener listener = new(IPAddress.Any, Port);
    Task? serving;
    X509Certificate2? identity;

    public RecoveryHost() => ServiceName = RecoverySetup.Name;

    internal static X509Certificate2 ForSchannel(X509Certificate2 pem)
    {
        // Schannel needs a key container on Windows. The loader deletes the
        // temporary key when the certificate is disposed. Never write a PFX.
        var bundle = pem.Export(X509ContentType.Pkcs12);
        try { return X509CertificateLoader.LoadPkcs12(bundle, null); }
        finally { CryptographicOperations.ZeroMemory(bundle); }
    }

    protected override void OnStart(string[] args)
    {
        string credentials = Path.Combine(RecoveryDevice.Config, "credentials");
        using var pem = X509Certificate2.CreateFromPemFile(Path.Combine(credentials, "cacert.pem"),
            Path.Combine(credentials, "cakey.pem"));
        identity = ForSchannel(pem);
        listener.ExclusiveAddressUse = true;
        listener.Start(MaximumSessions);
        serving = Task.WhenAll(Enumerable.Range(0, MaximumSessions).Select(_ => Serve(identity, stopping.Token)));
    }

    protected override void OnStop()
    {
        stopping.Cancel();
        listener.Stop();
        serving?.GetAwaiter().GetResult();
        identity?.Dispose();
    }

    internal static bool Private(IPAddress address) => address.GetAddressBytes() is
        [192, 168, _, _] or [10, _, _, _] or [172, >= 16 and <= 31, _, _];

    internal static bool SameSubnet(IPAddress host, IPAddress peer, int prefix) =>
        Private(host) && Private(peer) && prefix is >= 8 and <= 30 &&
        ((BinaryPrimitives.ReadUInt32BigEndian(host.GetAddressBytes()) ^
          BinaryPrimitives.ReadUInt32BigEndian(peer.GetAddressBytes())) >> (32 - prefix)) == 0;

    static bool AllowedPath(IPAddress host, IPAddress peer, bool direct)
    {
        if (!Private(host) || !Private(peer) || host.Equals(peer)) return false;
        if (host.ToString() == DirectNetwork.Host)
            return direct && DirectNetwork.Online && ServiceStatus.Read(DirectNetwork.Service).Running &&
                peer.GetAddressBytes() is [10, 126, 126, >= 2 and <= 254];
        if (peer.GetAddressBytes() is [10, 126, 126, _]) return false;
        return NetworkInterface.GetAllNetworkInterfaces()
            .Where(n => n.OperationalStatus == OperationalStatus.Up &&
                n.NetworkInterfaceType is NetworkInterfaceType.Ethernet or NetworkInterfaceType.Wireless80211)
            .SelectMany(n => n.GetIPProperties().UnicastAddresses)
            .Any(a => a.Address.Equals(host) && SameSubnet(host, peer, a.PrefixLength));
    }

    static bool Granted(IPAddress host, IPAddress peer, string pin, bool force)
    {
        var permission = RecoverySetup.Permission;
        return permission != null && (!force || permission.Force) && AllowedPath(host, peer, permission.Direct) &&
            RecoveryDevice.Read().Any(device => device.Pin == pin && device.Grant == permission.Grant);
    }

    async Task Serve(X509Certificate2 server, CancellationToken stop)
    {
        while (!stop.IsCancellationRequested)
        {
            try
            {
                using var peer = await listener.AcceptTcpClientAsync(stop).ConfigureAwait(false);
                if (peer.Client.LocalEndPoint is not IPEndPoint local ||
                    peer.Client.RemoteEndPoint is not IPEndPoint remote ||
                    !AllowedPath(local.Address, remote.Address, RecoverySetup.Permission?.Direct == true)) continue;
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(stop);
                timeout.CancelAfter(TimeSpan.FromSeconds(8));
                await Exchange(peer.GetStream(), server,
                    (pin, force) => Granted(local.Address, remote.Address, pin, force),
                    Restart, timeout.Token).ConfigureAwait(false);
            }
            catch (OperationCanceledException) { /* Session deadline or service shutdown. */ }
            catch (Exception e) when (e is IOException or AuthenticationException or SocketException
                or NetworkInformationException or InvalidDataException or UnauthorizedAccessException
                or CryptographicException or ObjectDisposedException)
            {
                // A disconnected, unauthenticated or revoked peer never gets a command channel.
                Trace.TraceWarning("Orbit recovery: {0}", e.GetType().Name);
            }
        }
    }

    internal static async Task Exchange(Stream transport, X509Certificate2 server, Func<string, bool, bool> allowed,
        Func<bool, bool> restart, CancellationToken ct)
    {
        string? pin = null;
        using var tls = new SslStream(transport, false, (_, certificate, _, _) =>
        {
            if (certificate is not X509Certificate2 client || DateTime.Now < client.NotBefore || DateTime.Now > client.NotAfter) return false;
            pin = certificate.GetCertHashString(HashAlgorithmName.SHA256);
            return allowed(pin, false);
        });
        await tls.AuthenticateAsServerAsync(new SslServerAuthenticationOptions
        {
            ServerCertificate = server, ClientCertificateRequired = true, AllowTlsResume = false,
            AllowRenegotiation = false, EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13
        }, ct).ConfigureAwait(false);
        if (!tls.IsMutuallyAuthenticated || pin == null) return;
        byte[] frame = "ORB1?"u8.ToArray();
        await tls.WriteAsync(frame, ct).ConfigureAwait(false);
        await tls.ReadExactlyAsync(frame, ct).ConfigureAwait(false);
        if (!frame.AsSpan(0, 4).SequenceEqual("ORB1"u8)) return;
        ct.ThrowIfCancellationRequested();
        frame[4] = !allowed(pin, frame[4] == 2) ? (byte)1 : frame[4] switch
        {
            0 => (byte)0, // Health check has no side effects.
            1 or 2 => restart(frame[4] == 2) ? (byte)0 : (byte)2,
            _ => (byte)1
        };
        await tls.WriteAsync(frame, ct).ConfigureAwait(false);
    }

    static bool Restart(bool force)
    {
        // A nonzero /t implicitly forces all applications closed on Windows.
        var request = new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "shutdown.exe"))
        {
            UseShellExecute = false, CreateNoWindow = true,
            ArgumentList = { "/r", "/t", "0", "/d", "p:0:0", "/c", "Orbit" }
        };
        if (force) request.ArgumentList.Add("/f");
        try
        {
            using var process = Process.Start(request);
            if (process == null) return false;
            if (!process.WaitForExit(5000)) throw new IOException("Windows 重启结果未知。");
            return process.ExitCode == 0;
        }
        catch (Win32Exception) { return false; }
    }
}
