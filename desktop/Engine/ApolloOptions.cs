using System;
using System.IO;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;

namespace Orbit.Engine;

// Apollo v0.4.6 src/crypto.h. Other grants, especially command/file rights,
// must survive editing an already-paired client.
internal readonly record struct DeviceAccess(uint Bits)
{
    const uint ViewList = 3u << 24;
    const uint Desktop = (1u << 26) | (15u << 9);
    internal const uint Gamepad = 1u << 8, PasteToHost = 1u << 16, CopyFromHost = 1u << 17;
    internal const uint Managed = Desktop | ViewList | Gamepad | PasteToHost | CopyFromHost;
    internal bool Has(uint flag) => (Bits & flag) == flag;
    internal bool? Control => Has(Desktop | ViewList) ? true : (Bits & Desktop) == 0 ? false : null;
    internal DeviceAccess With(uint flag, bool grant) => new(grant ? Bits | flag : Bits & ~flag);
    internal DeviceAccess WithControl(bool? grant) => grant switch
    {
        true => With(Desktop | ViewList, true),
        false => With(Desktop, false),
        null => this
    };
}

// Preserve absence on restore. A missing setting means the Apollo default.
internal sealed record NvencSettings(string? Preset, string? TwoPass, string? SpatialAq,
    string? RealtimeHags = null, string? DisplayPolicy = null, string? RevertOnDisconnect = null)
{
    internal const string Single = "disabled", Quarter = "quarter_res", Full = "full_res";
    internal const string OnlyTarget = "ensure_only_display";
    internal static readonly NvencSettings Fast = new("1", Single, "disabled");
    internal static readonly NvencSettings Office = new("4", Single, "disabled");
    internal static readonly NvencSettings Balanced = new("4", Quarter, "enabled");
    internal static readonly NvencSettings Quality = new("5", Full, "enabled");
    internal string QualityLevel => Preset ?? "1";
    internal string Pass => TwoPass ?? Quarter;
    static bool Enabled(string? value) => value is "1" or "true" or "enable" or "enabled" or "yes" or "on";
    static bool ValidSwitch(string? value) => Enabled(value) || value is null or "0" or "false" or "disable" or "disabled" or "no" or "off";
    static string? Toggle(string? stored, bool selected, bool defaultValue = false) =>
        selected == (stored == null ? defaultValue : Enabled(stored)) ? stored : selected ? "enabled" : "disabled";
    internal bool Aq => Enabled(SpatialAq);
    internal bool Realtime => RealtimeHags == null || Enabled(RealtimeHags);
    internal bool Exclusive => DisplayPolicy == OnlyTarget;
    internal bool Revert => Enabled(RevertOnDisconnect);
    // Preset buttons change these three effective values only. Host options and
    // the original spelling/absence of a setting are independent of the match.
    internal bool SameEncoding(NvencSettings other) =>
        QualityLevel == other.QualityLevel && Pass == other.Pass && Aq == other.Aq;
    internal string Scheme => SameEncoding(Fast) ? "低延迟" : SameEncoding(Office) ? "文字办公"
        : SameEncoding(Balanced) ? "均衡" : SameEncoding(Quality) ? "画质优先" : "自定义";
    internal string Label => $"P{QualityLevel}   ·   {(Pass == Single ? "单遍" : Pass == Quarter ? "双遍 / ¼ 分辨率" : "双遍 / 全分辨率")}   ·   空间 AQ {(Aq ? "开" : "关")}";
    internal string DisplayLabel => DisplayPolicy switch
    {
        OnlyTarget => "仅串流目标屏",
        "ensure_primary" => "目标屏设为主屏",
        "ensure_active" => "启用目标屏",
        "verify_only" => "仅检查目标屏",
        _ => "沿用系统布局"
    };
    internal string HostLabel => $"HAGS 优先级{(Realtime ? "实时" : "高")}   ·   {DisplayLabel}   ·   请求恢复{(Revert ? "开" : "关")}";

    internal NvencSettings Customize(string preset, string pass, bool aq) => this with
    {
        Preset = preset == QualityLevel ? Preset : preset,
        TwoPass = pass == Pass ? TwoPass : pass,
        SpatialAq = Toggle(SpatialAq, aq)
    };

    internal NvencSettings WithHostOptions(bool realtime, bool exclusive, bool revert) => this with
    {
        RealtimeHags = Toggle(RealtimeHags, realtime, true),
        DisplayPolicy = exclusive == Exclusive ? DisplayPolicy : exclusive ? OnlyTarget : "disabled",
        RevertOnDisconnect = Toggle(RevertOnDisconnect, revert)
    };

    internal void Validate()
    {
        if (QualityLevel.Length != 1 || QualityLevel[0] is < '1' or > '7' ||
            Pass is not (Single or Quarter or Full) ||
            !ValidSwitch(SpatialAq) || !ValidSwitch(RealtimeHags) || !ValidSwitch(RevertOnDisconnect) ||
            DisplayPolicy is not (null or "disabled" or "verify_only" or "ensure_primary" or "ensure_active" or OnlyTarget))
            throw new ApolloException("无法识别编码或显示参数，请使用 Apollo 管理页核对。");
    }

    internal static NvencSettings Read(JsonObject config)
    {
        var result = new NvencSettings((string?)config["nvenc_preset"], (string?)config["nvenc_twopass"],
            (string?)config["nvenc_spatial_aq"], (string?)config["nvenc_realtime_hags"],
            (string?)config["dd_configuration_option"], (string?)config["dd_config_revert_on_disconnect"]);
        result.Validate();
        return result;
    }

    internal void Apply(JsonObject config)
    {
        Validate();
        void Set(string key, string? value)
        {
            if (value == null) config.Remove(key);
            else config[key] = value;
        }
        Set("nvenc_preset", Preset);
        Set("nvenc_twopass", TwoPass);
        Set("nvenc_spatial_aq", SpatialAq);
        Set("nvenc_realtime_hags", RealtimeHags);
        Set("dd_configuration_option", DisplayPolicy);
        Set("dd_config_revert_on_disconnect", RevertOnDisconnect);
    }
}

internal record EncoderState(NvencSettings Current, NvencSettings? Original, string Encoder);

public sealed partial class ApolloClient
{
    private readonly string encoderBackup;
    private record EncoderBackup(string Certificate, NvencSettings Original, NvencSettings Previous, NvencSettings Applied);

    // confighttp.cpp saveConfig replaces the entire file. Discard only metadata
    // as in Apollo's config.html, preserving unknown settings and policy.
    async Task<JsonObject> ConfigAsync(CancellationToken ct)
    {
        using var response = await http.GetAsync("config", ct);
        var config = await ReadResultAsync(response, ct);
        foreach (var key in new[] { "status", "version", "platform", "vdisplayStatus" }) config.Remove(key);
        foreach (var entry in config)
            if (entry.Value is not JsonValue v || !v.TryGetValue<string>(out _))
                throw new ApolloException("无法保留原有设置，请使用 Apollo 管理页编辑。");
        return config;
    }

    EncoderState EncoderSnapshot(JsonObject config)
    {
        var current = NvencSettings.Read(config);
        var encoder = (string?)config["encoder"] ?? "自动";
        NvencSettings? original = null;
        if (File.Exists(encoderBackup))
        {
            var saved = JsonSerializer.Deserialize<EncoderBackup>(File.ReadAllBytes(encoderBackup));
            // Both sides of a pending save must remain reversible after an interrupted POST.
            if (saved != null && saved.Certificate == Certificate() && current != saved.Original &&
                (saved.Applied == current || saved.Previous == current))
            {
                original = saved.Original ?? throw new ApolloException("编码设置备份无效。");
                original.Validate();
            }
        }
        return new(current, original, encoder);
    }

    internal Task<EncoderState> ReadEncoderAsync(CancellationToken ct = default) =>
        RunAsync(async () => EncoderSnapshot(await ConfigAsync(ct)), ct);

    internal Task SaveEncoderAsync(EncoderState shown, NvencSettings desired, CancellationToken ct = default) =>
        RunAsync(async () =>
        {
            var config = await ConfigAsync(ct);
            var live = EncoderSnapshot(config);
            if (shown != live) throw new ApolloException("编码设置已更改，请重新打开后核对。");
            if (desired == shown.Current) return true;
            desired.Apply(config);
            bool restore = desired == shown.Original;
            if (!restore)
            {
                // Keep only the managed fields, bound to this Apollo instance.
                var backup = new EncoderBackup(Certificate(), live.Original ?? live.Current, live.Current, desired);
                var temporary = encoderBackup + "." + Guid.NewGuid().ToString("N");
                try
                {
                    File.WriteAllBytes(temporary, JsonSerializer.SerializeToUtf8Bytes(backup));
                    File.Move(temporary, encoderBackup, true);
                }
                finally { File.Delete(temporary); }
            }
            await PostAsync("config", config, ct);
            if (!JsonNode.DeepEquals(config, await ConfigAsync(ct)))
                throw new ApolloException("设置回读与预期不符，请在 Apollo 管理页核对后再重启。");
            if (restore) File.Delete(encoderBackup);
            return true;
        }, ct);
}
