using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Http.Json;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;

namespace Orbit.Engine;

public enum ApolloState { Offline, SetupRequired, LoginRequired, Ready }
public sealed record PairedDevice(string Uuid, string Name, bool Connected, bool CanControl);
public sealed record ApolloStatus(ApolloState State, IReadOnlyList<PairedDevice> Devices);
public sealed record PairingCode(string Uri, DateTimeOffset ExpiresAt)
{
    public override string ToString() => nameof(PairingCode);
}
public sealed class ApolloException(string message, Exception? inner = null) : Exception(message, inner);

/// <summary>Client for the local management API in Apollo v0.4.6, src/confighttp.cpp.</summary>
public sealed partial class ApolloClient : IDisposable
{
    private const string ClientsPath = "clients/list";
    private readonly HttpClient http;
    private readonly AccountStore store;
    private readonly SemaphoreSlim gate = new(1, 1);
    private bool canResume = true;
    private string? certificate;
    private bool rejectedPeer;

    public ApolloClient() : this(47990, Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        "Orbit", "apollo.dpapi"), ApolloTrust.IsApollo)
    { }

    internal ApolloClient(int port, string storePath, Func<int, bool> isInstalledService)
    {
        store = new AccountStore(storePath);
        encoderBackup = Path.ChangeExtension(storePath, ".nvenc.json");
        desktopReceipt = Path.ChangeExtension(storePath, ".virtual-desktop.json");
        var handler = new HttpClientHandler
        {
            UseProxy = false,
            AllowAutoRedirect = false,
            UseCookies = true,
            ServerCertificateCustomValidationCallback = (_, cert, _, _) =>
            {
                var fingerprint = cert?.GetCertHashString(HashAlgorithmName.SHA256);
                if (fingerprint is null || (certificate is null ? !isInstalledService(port) : certificate != fingerprint))
                {
                    rejectedPeer = true;
                    return false;
                }
                certificate = fingerprint;
                return true;
            }
        };
        http = new HttpClient(handler)
        {
            BaseAddress = new Uri($"https://127.0.0.1:{port}/api/"),
            Timeout = TimeSpan.FromSeconds(5),
            MaxResponseContentBufferSize = 1024 * 1024
        };
    }

    public (string Username, string Password)? ReadCredentials() =>
        store.Load() is { } a ? (a.Username, a.Password) : null;

    public Task<ApolloStatus> GetStatusAsync(CancellationToken ct = default) => RunAsync(async () =>
    {
        try
        {
            using var response = await http.GetAsync(ClientsPath, ct);
            if (IsNewInstall(response)) return new ApolloStatus(ApolloState.SetupRequired, []);
            if (response.StatusCode == HttpStatusCode.Unauthorized)
            {
                // Apollo holds one web session. Do not repeatedly log out an active browser.
                if (!canResume || store.Load() is not { } saved)
                    return new ApolloStatus(ApolloState.LoginRequired, []);
                canResume = false;
                if (!await AuthenticateAsync(saved.Username, saved.Password, ct))
                    return new ApolloStatus(ApolloState.LoginRequired, []);
                using var authorized = await http.GetAsync(ClientsPath, ct);
                return ParseStatus(await ReadResultAsync(authorized, ct));
            }
            return ParseStatus(await ReadResultAsync(response, ct));
        }
        catch (HttpRequestException e) when (e.InnerException is SocketException { SocketErrorCode: SocketError.ConnectionRefused })
        {
            canResume = true;
            return new ApolloStatus(ApolloState.Offline, []);
        }
    }, ct);

    public Task InitializeAsync(CancellationToken ct = default) => RunAsync(async () =>
    {
        using var probe = await http.GetAsync(ClientsPath, ct);
        if (!IsNewInstall(probe)) throw new ApolloException("Apollo 已设置账户，请使用现有账户登录。");
        const string username = "orbit";
        var password = Convert.ToHexString(RandomNumberGenerator.GetBytes(24));
        // Persist before POST so the locally generated password is recoverable even if
        // the connection drops after the host commits the change.
        store.Save(new(username, password, Certificate()));
        await PostAsync("password", new
        {
            newUsername = username,
            newPassword = password,
            confirmNewPassword = password
        }, ct);
        if (!await AuthenticateAsync(username, password, ct))
            throw new ApolloException("Apollo 已设置账户，自动登录失败。请查看本机凭据。");
        return true;
    }, ct);

    public Task LoginAsync(string username, string password, CancellationToken ct = default) => RunAsync(async () =>
    {
        if (string.IsNullOrWhiteSpace(username) || string.IsNullOrEmpty(password))
            throw new ApolloException("请填写 Apollo 管理账户和密码。");
        if (!await AuthenticateAsync(username, password, ct)) throw new ApolloException("Apollo 用户名或密码有误。");
        store.Save(new(username, password, Certificate()));
        return true;
    }, ct);

    public Task<PairingCode> CreatePairingAsync(string host, CancellationToken ct = default) => RunAsync(async () =>
    {
        if (!IPAddress.TryParse(host, out var address) || address.ToString() != host ||
            address.GetAddressBytes() is not ([10, _, _, _] or [172, >= 16 and <= 31, _, _] or [192, 168, _, _]))
            throw new ApolloException("请选择电脑的局域网或私有直连 IPv4 地址。");
        var passphrase = Convert.ToHexString(RandomNumberGenerator.GetBytes(16));
        // Apollo starts its three-minute timer when it receives POST /api/otp.
        var expiry = DateTimeOffset.UtcNow.AddMinutes(3);
        var json = await PostAsync("otp", new { passphrase }, ct);
        var pin = Required<string>(json, "otp");
        if (pin.Length != 4 || !pin.All(char.IsAsciiDigit)) throw new ApolloException("Apollo 返回的配对码格式异常。");
        var name = Uri.EscapeDataString(Required<string>(json, "name"));
        return new PairingCode($"art://{host}:47989?pin={pin}&passphrase={passphrase}&name={name}", expiry);
    }, ct);

    public Task RevokeAsync(string uuid, CancellationToken ct = default) => ClientAction("clients/unpair", uuid, ct);

    public Task DisconnectAsync(string uuid, CancellationToken ct = default) => ClientAction("clients/disconnect", uuid, ct);

    private Task ClientAction(string endpoint, string uuid, CancellationToken ct) => RunAsync(async () =>
    {
        if (!Guid.TryParseExact(uuid, "D", out _)) throw new ApolloException("设备标识无效。");
        return await PostAsync(endpoint, new { uuid }, ct);
    }, ct);

    private async Task<JsonObject> FindClient(string uuid, CancellationToken ct)
    {
        using var response = await http.GetAsync(ClientsPath, ct);
        var clients = ClientList(await ReadResultAsync(response, ct));
        return clients.FirstOrDefault(x => Required<string>(x, "uuid") == uuid)
            ?? throw new ApolloException("找不到该设备，请刷新列表。");
    }

    internal Task<DeviceAccess> GetAccessAsync(string uuid, CancellationToken ct = default) =>
        RunAsync(async () => new DeviceAccess(Required<uint>(await FindClient(uuid, ct), "perm")), ct);

    internal Task SetAccessAsync(string uuid, DeviceAccess expected, DeviceAccess selected, CancellationToken ct = default) =>
        RunAsync(async () =>
        {
            // update replaces the profile. Merge only exposed bits into the latest full entry.
            var profile = await FindClient(uuid, ct);
            var live = new DeviceAccess(Required<uint>(profile, "perm"));
            if (live != expected) throw new ApolloException("设备权限已变更，请重新打开权限设置。");
            if (live == selected) return true;
            profile["perm"] = (live.Bits & ~DeviceAccess.Managed) | (selected.Bits & DeviceAccess.Managed);
            await PostAsync("clients/update", profile, ct);
            if (Required<uint>(await FindClient(uuid, ct), "perm") != Required<uint>(profile, "perm"))
                throw new ApolloException("设备权限未通过回读校验，请刷新列表。");
            return true;
        }, ct);

    public async Task GrantControlAsync(string uuid, CancellationToken ct = default)
    {
        var current = await GetAccessAsync(uuid, ct);
        await SetAccessAsync(uuid, current, current.WithControl(true), ct);
    }

    private static ApolloStatus ParseStatus(JsonObject json)
    {
        var devices = ClientList(json).Select(item => new PairedDevice(
            Required<string>(item, "uuid"), Required<string>(item, "name"), Required<bool>(item, "connected"),
            new DeviceAccess(Required<uint>(item, "perm")).Control == true)).ToArray();
        return new(ApolloState.Ready, devices);
    }

    private static IEnumerable<JsonObject> ClientList(JsonObject json) =>
        json["named_certs"] is JsonArray clients
            ? clients.Select(n => n as JsonObject ?? throw new JsonException())
            : throw new JsonException();

    private static T Required<T>(JsonObject item, string key) =>
        item[key] is JsonValue field && field.TryGetValue<T>(out var value) ? value : throw new JsonException();

    private static bool IsNewInstall(HttpResponseMessage response) =>
        response.StatusCode == HttpStatusCode.TemporaryRedirect && response.Headers.Location?.OriginalString == "/welcome";

    private string Certificate() => certificate ?? throw new ApolloException("无法确认本机 Apollo 的证书。");

    private async Task<bool> AuthenticateAsync(string username, string password, CancellationToken ct)
    {
        canResume = false;
        using var response = await SendJsonAsync("login", new { username, password }, ct);
        if (response.StatusCode == HttpStatusCode.Unauthorized) return false;
        if (!response.IsSuccessStatusCode || !response.Headers.TryGetValues("Set-Cookie", out var cookies)
            || !cookies.Any(s => s.StartsWith("auth=", StringComparison.Ordinal)))
            throw new ApolloException("Apollo 登录失败，请检查管理服务版本。");
        return true;
    }

    private async Task<JsonObject> PostAsync(string endpoint, object body, CancellationToken ct)
    {
        using var response = await SendJsonAsync(endpoint, body, ct);
        return await ReadResultAsync(response, ct);
    }

    private async Task<HttpResponseMessage> SendJsonAsync(string endpoint, object body, CancellationToken ct)
    {
        // Use a known Content-Length for Apollo's embedded HTTP/1.1 server.
        using var content = new ByteArrayContent(JsonSerializer.SerializeToUtf8Bytes(body));
        content.Headers.ContentType = new("application/json");
        return await http.PostAsync(endpoint, content, ct);
    }

    // GET /apps returns the application document directly, without the status
    // envelope used by the other Apollo endpoints.
    private static async Task<JsonObject> ReadObjectAsync(HttpResponseMessage response, CancellationToken ct)
    {
        if (response.StatusCode == HttpStatusCode.Unauthorized) throw new ApolloException("管理会话已失效，请重新登录。");
        if (!response.IsSuccessStatusCode) throw new ApolloException($"Apollo 拒绝了请求（HTTP {(int)response.StatusCode}）。");
        return await response.Content.ReadFromJsonAsync<JsonObject>(ct) ?? throw new JsonException();
    }

    private static async Task<JsonObject> ReadResultAsync(HttpResponseMessage response, CancellationToken ct)
    {
        var result = await ReadObjectAsync(response, ct);
        if (!Required<bool>(result, "status")) throw new ApolloException("Apollo 未能完成操作，请刷新设备列表。");
        return result;
    }

    private async Task<T> RunAsync<T>(Func<Task<T>> operation, CancellationToken ct)
    {
        await gate.WaitAsync(ct);
        try
        {
            certificate ??= store.Load()?.Certificate;
            rejectedPeer = false;
            return await operation();
        }
        catch (HttpRequestException e) when (rejectedPeer)
        {
            throw new ApolloException("Apollo 服务身份或证书不符，请核对本机安装。", e);
        }
        catch (HttpRequestException e) { throw new ApolloException("无法连接本机 Apollo 管理服务。", e); }
        catch (OperationCanceledException e) when (!ct.IsCancellationRequested)
        {
            throw new ApolloException("本机 Apollo 管理服务响应超时。", e);
        }
        catch (JsonException e) { throw new ApolloException("Apollo 返回格式与 v0.4.6 不兼容。", e); }
        finally { gate.Release(); }
    }

    public void Dispose() => http.Dispose();
}
