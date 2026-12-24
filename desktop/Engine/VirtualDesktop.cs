using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;

namespace Orbit.Engine;

internal sealed record VirtualDesktopState(bool Enabled, bool Busy, string? Conflict);

public sealed partial class ApolloClient
{
    // Apollo advertises this UUID verbatim to Android. A public UUID is not
    // evidence that this installation created a particular app.
    internal const string VirtualDesktopUuid = "1651D83D-2F4D-4C2F-97E4-11D9FCCB756A";
    internal const string VirtualDesktopName = "Orbit Virtual Desktop";
    static readonly Guid DesktopId = Guid.Parse(VirtualDesktopUuid);
    private readonly string desktopReceipt;
    private sealed record DesktopReceipt(string Certificate, Guid Host, Guid Owner);
    private sealed record DesktopSnapshot(VirtualDesktopState State, Guid Host, JsonObject Document, JsonObject? Managed);

    private static JsonObject DesktopEntry(Guid owner) => new()
    {
        ["uuid"] = VirtualDesktopUuid,
        ["name"] = VirtualDesktopName,
        ["orbit-owner"] = owner.ToString("D"),
        ["virtual-display"] = true,
        ["terminate-on-pause"] = true,
        ["allow-client-commands"] = false,
        ["exclude-global-prep-cmd"] = true,
        ["exclude-global-state-cmd"] = true
    };

    private bool OwnsDesktop(Guid host, JsonObject app)
    {
        if (!File.Exists(desktopReceipt)) return false;
        var saved = JsonSerializer.Deserialize<DesktopReceipt>(File.ReadAllBytes(desktopReceipt));
        return saved != null && saved.Certificate == Certificate() && saved.Host == host &&
            saved.Owner != Guid.Empty && JsonNode.DeepEquals(app, DesktopEntry(saved.Owner));
    }

    private JsonObject PrepareDesktop(Guid host)
    {
        // As with initial account creation, a lost POST response must not make
        // an app already committed by Apollo impossible to identify later.
        var receipt = new DesktopReceipt(Certificate(), host, Guid.NewGuid());
        var temporary = desktopReceipt + "." + Path.GetRandomFileName();
        try
        {
            File.WriteAllBytes(temporary, JsonSerializer.SerializeToUtf8Bytes(receipt));
            File.Move(temporary, desktopReceipt, overwrite: true);
        }
        finally { File.Delete(temporary); }
        return DesktopEntry(receipt.Owner);
    }

    private async Task<DesktopSnapshot> DesktopSnapshotAsync(CancellationToken ct)
    {
        using var response = await http.GetAsync(ClientsPath, ct);
        var clients = ClientList(await ReadResultAsync(response, ct));
        bool streaming = clients.Any(client => Required<bool>(client, "connected"));

        using var appsResponse = await http.GetAsync("apps", ct);
        var document = await ReadObjectAsync(appsResponse, ct);
        if (Required<int>(document, "version") != 2 || document["apps"] is not JsonArray apps ||
            !Guid.TryParseExact(Required<string>(document, "host_uuid"), "D", out var host) || host == Guid.Empty)
            throw new ApolloException("无法核对 Apollo 应用列表版本或主机身份，已停止操作。");
        var current = Required<string>(document, "current_app");
        bool busy = streaming || current.Length != 0; // Includes a paused session with no connected clients.
        string? conflict = null;
        JsonObject? managed = null;
        var ids = new HashSet<Guid>();
        foreach (var item in apps)
        {
            // migrate_apps() generates UUIDs for legacy entries. Never trigger
            // migration, replace a user app or delete multiple matching UUIDs.
            if (item is not JsonObject app ||
                !Guid.TryParseExact(Required<string>(app, "uuid"), "D", out var id) ||
                id == Guid.Empty || !ids.Add(id))
                throw new ApolloException("Apollo 应用标识缺失或重复，请到管理页核对。");
            string name = Required<string>(app, "name").Trim();
            if (name.Contains("$(", StringComparison.Ordinal))
                throw new ApolloException("Apollo 存在动态应用名，无法确认虚拟桌面名称唯一。");
            if (id != DesktopId && !name.Equals(VirtualDesktopName, StringComparison.OrdinalIgnoreCase))
                continue;
            if (OwnsDesktop(host, app)) managed = app;
            else conflict = "虚拟桌面名称或标识已占用，或条目已被修改。请在 Apollo 管理页核对，Orbit 不会覆盖或删除它。";
        }
        return new(new(managed != null, busy, conflict), host, document, managed);
    }

    private async Task<string?> DesktopCompatibilityAsync(CancellationToken ct)
    {
        using var response = await http.GetAsync("config", ct);
        var config = await ReadResultAsync(response, ct);
        if (Required<string>(config, "platform") != "windows" || Required<string>(config, "version") != "0.4.6")
            return "仅支持 Windows Apollo 0.4.6 的虚拟桌面管理。";
        // virtual_display.h defines OK as 0. Both save and delete call
        // proc::refresh(), which tries to reinitialize a failed driver.
        return Required<int>(config, "vdisplayStatus") == 0 ? null : "Apollo 虚拟显示驱动未就绪，请先检查驱动。";
    }

    internal Task<VirtualDesktopState> GetVirtualDesktopAsync(CancellationToken ct = default) =>
        RunAsync(async () =>
        {
            var state = (await DesktopSnapshotAsync(ct)).State;
            return state with { Conflict = state.Conflict ?? await DesktopCompatibilityAsync(ct) };
        }, ct);

    internal Task SetVirtualDesktopAsync(bool enable, CancellationToken ct = default) =>
        RunAsync(async () =>
        {
            var first = await DesktopSnapshotAsync(ct);
            if (first.State.Conflict != null) throw new ApolloException(first.State.Conflict);
            if (first.State.Enabled == enable) return true;
            if (first.State.Busy) throw new ApolloException("仍有活动或暂停的串流，请结束会话后再修改。");

            if (await DesktopCompatibilityAsync(ct) is { } warning) throw new ApolloException(warning);

            // Apollo 0.4.6 refreshes (and terminates the current app) on save
            // or delete. There is no conditional POST. Only run on explicit
            // request, rechecking the client list and current app immediately
            // before mutation. Never close a session or attempt rollback.
            var live = await DesktopSnapshotAsync(ct);
            if (live.State != first.State || !JsonNode.DeepEquals(live.Document, first.Document))
                throw new ApolloException("Apollo 应用或串流状态已变更，请重新核对。");
            var expected = live.Document["apps"]!.AsArray();
            if (enable)
            {
                var entry = PrepareDesktop(live.Host);
                expected.Add(entry);
                await PostAsync("apps", entry, ct);
            }
            else
            {
                expected.Remove(live.Managed!);
                await PostAsync("apps/delete", new { uuid = VirtualDesktopUuid }, ct);
            }

            var saved = await DesktopSnapshotAsync(ct);
            if (saved.State.Enabled != enable || saved.State.Conflict != null ||
                !JsonNode.DeepEquals(live.Document, saved.Document))
                throw new ApolloException("虚拟桌面未通过回读校验，请在 Apollo 管理页核对。");
            if (!enable) File.Delete(desktopReceipt);
            if (await DesktopCompatibilityAsync(ct) is { } after)
                throw new ApolloException($"应用条目已保存并核对。{after}");
            return true;
        }, ct);
}
