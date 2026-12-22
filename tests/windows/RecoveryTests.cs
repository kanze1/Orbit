using System;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using Orbit;

static class RecoveryTests
{
    static X509Certificate2 CreateIdentity(string cn)
    {
        using var key = RSA.Create(2048);
        var req = new CertificateRequest("CN=" + cn, key, HashAlgorithmName.SHA256, RSASignaturePadding.Pkcs1);
        using var temporary = req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddDays(1));
        return RecoveryHost.ForSchannel(temporary);
    }

    internal static async Task Run(Action<bool, string> assert)
    {
        bool Same(string local, string remote, int prefix) => RecoveryHost.SameSubnet(
            IPAddress.Parse(local), IPAddress.Parse(remote), prefix);
        assert(Same("192.168.2.33", "192.168.2.242", 24) &&
            !Same("192.168.2.33", "192.168.2.242", 25) &&
            !Same("192.168.2.33", "192.168.3.1", 24) &&
            !Same("198.51.100.5", "198.51.100.8", 24), "LAN requires on-link private addresses");

        using var server = CreateIdentity("Server");
        using var tablet = CreateIdentity("Tablet");
        using var other = CreateIdentity("Other");
        var id = Guid.NewGuid();
        var cert = tablet.ExportCertificatePem();
        var data = JsonSerializer.SerializeToUtf8Bytes(new { root = new { named_devices = new[] {
            new { uuid = id, name = "Tablet", cert, perm = 0x7031e00 },
            new { uuid = Guid.NewGuid(), name = "Viewer", cert, perm = 0x3000000 }
        }}});
        var match = RecoveryDevice.Parse(data).Single();
        assert(match.Id == id && match.Pin == tablet.GetCertHashString(HashAlgorithmName.SHA256),
            "persisted grant matches only full desktop control and exact certificate");
        bool invoked = false, forced = false;
        var permission = new RecoveryPermission(match.Grant, true, false);
        assert(RecoveryPermission.Parse(permission.Encoded) == permission &&
            RecoveryPermission.Parse(match.Grant + "|all|force") == null, "stored permission has explicit route and force policy");
        async Task<byte> Client(byte op, X509Certificate2 identity, bool revoke = false, bool allowForce = true)
        {
            invoked = forced = false;
            using var deadline = new CancellationTokenSource(TimeSpan.FromSeconds(10));
            var ct = deadline.Token;
            using var listener = new TcpListener(IPAddress.Loopback, 0);
            listener.Start();
            using var socket = new TcpClient();
            await socket.ConnectAsync((IPEndPoint)listener.LocalEndpoint, ct);
            using var peer = await listener.AcceptTcpClientAsync(ct);
            bool granted = true;
            var service = RecoveryHost.Exchange(peer.GetStream(), server, (p, force) =>
                Volatile.Read(ref granted) && (!force || allowForce) && p == match.Pin,
                force => { invoked = true; forced = force; return true; }, ct);
            using var tls = new SslStream(socket.GetStream(), false, (_, c, _, _) => server.Equals(c));
            try
            {
                await tls.AuthenticateAsClientAsync(new SslClientAuthenticationOptions {
                    TargetHost = "test", ClientCertificates = new X509CertificateCollection { identity },
                    LocalCertificateSelectionCallback = (_, _, _, _, _) => identity, AllowTlsResume = false
                }, ct);
                byte[] frame = new byte[5];
                await tls.ReadExactlyAsync(frame, ct);
                if (!frame.AsSpan().SequenceEqual("ORB1?"u8)) throw new Exception("wrong hello");
                if (revoke) Volatile.Write(ref granted, false);
                frame[4] = op;
                await tls.WriteAsync(frame, ct);
                await tls.ReadExactlyAsync(frame, ct);
                if (!frame.AsSpan(0, 4).SequenceEqual("ORB1"u8)) throw new Exception("wrong frame");
                return frame[4];
            }
            finally { await service; }
        }

        assert(await Client(0, tablet) == 0 && !invoked, "mutual TLS health probe never restarts");
        assert(await Client(1, tablet) == 0 && invoked && !forced, "normal restart maps to non-forced callback");
        assert(await Client(2, tablet) == 0 && invoked && forced, "forced restart maps to explicit force callback");
        assert(await Client(99, tablet) == 1 && !invoked, "unsupported request is denied");
        assert(await Client(2, tablet, allowForce: false) == 1 && !invoked, "ordinary restart grant cannot force an app to close");
        assert(await Client(2, tablet, true) == 1 && !invoked, "revocation during a connection blocks dispatch");
        try
        {
            await Client(2, other);
            throw new Exception("wrong tablet accepted");
        }
        catch (AuthenticationException) { assert(!invoked, "unpaired tablet denied by Schannel"); }
    }
}
