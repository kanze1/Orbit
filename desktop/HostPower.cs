using System;
using System.ComponentModel;
using System.IO;
using System.Runtime.InteropServices;
using System.Text.Json;
using Microsoft.Win32;

namespace Orbit;

internal sealed record PowerPlan(Guid Id, uint SleepSeconds, uint HibernateSeconds)
{
    internal bool Awake => SleepSeconds == 0 && HibernateSeconds == 0;
    internal PowerPlan StayAwake => new(Id, 0, 0);

    internal static string Delay(uint seconds) => seconds switch
    {
        0 => "从不",
        _ when seconds % 3600 == 0 => $"{seconds / 3600} 小时",
        _ when seconds % 60 == 0 => $"{seconds / 60} 分钟",
        _ => $"{seconds} 秒"
    };
}

internal static class HostPower
{
    const string CrashControl = @"SYSTEM\CurrentControlSet\Control\CrashControl";

    internal static bool ReadCrashRestart() => DecodeCrashRestart(
        Registry.GetValue(@"HKEY_LOCAL_MACHINE\" + CrashControl, "AutoReboot", null));

    internal static bool DecodeCrashRestart(object? value) => value switch
    {
        0 => false,
        1 => true,
        _ => throw new InvalidDataException("请在 Windows 系统属性的「启动和故障恢复」中核对自动重新启动设置。")
    };

    internal static void SetCrashRestart(bool enabled)
    {
        if (ReadCrashRestart() == enabled) return;
        using var key = Registry.LocalMachine.OpenSubKey(CrashControl, writable: true)
            ?? throw new IOException("无法打开 Windows 故障恢复设置。");
        key.SetValue("AutoReboot", enabled ? 1 : 0, RegistryValueKind.DWord);
        if (ReadCrashRestart() != enabled) throw new IOException("Windows 没有保存自动重启设置。");
    }

    // Power plan changes only affect the displayed scheme and its AC idle timers.
    // A plan-specific snapshot survives closing Orbit or restarting Windows.
    static readonly Guid SleepGroup = new("238c9fa8-0aad-41ed-83f4-97be242c8f20");
    static readonly Guid StandbyIdle = new("29f6c1db-86da-48c5-9fdb-f2b67b1f44da");
    static readonly Guid HibernateIdle = new("9d7815a6-7ee4-497e-8888-515a05f02364");

    [DllImport("powrprof.dll", ExactSpelling = true)]
    static extern int PowerGetActiveScheme(nint root, out nint scheme);
    [DllImport("kernel32.dll", ExactSpelling = true)]
    static extern nint LocalFree(nint memory);
    [DllImport("powrprof.dll", ExactSpelling = true)]
    static extern int PowerReadACValueIndex(nint root, in Guid scheme, in Guid group, in Guid setting, out uint seconds);
    [DllImport("powrprof.dll", ExactSpelling = true)]
    static extern int PowerWriteACValueIndex(nint root, in Guid scheme, in Guid group, in Guid setting, uint seconds);
    [DllImport("powrprof.dll", ExactSpelling = true)]
    static extern int PowerSetActiveScheme(nint root, in Guid scheme);

    static void Check(int code)
    {
        if (code != 0) throw new Win32Exception(code);
    }

    static Guid ActiveScheme()
    {
        Check(PowerGetActiveScheme(0, out var ptr));
        try { return Marshal.PtrToStructure<Guid>(ptr); }
        finally { LocalFree(ptr); }
    }

    internal static PowerPlan Read()
    {
        var id = ActiveScheme();
        Check(PowerReadACValueIndex(0, id, SleepGroup, StandbyIdle, out var sleep));
        Check(PowerReadACValueIndex(0, id, SleepGroup, HibernateIdle, out var hibernate));
        return new(id, sleep, hibernate);
    }

    static string Snapshot(Guid id) => Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "Orbit", $"power-{id:D}.json");

    internal static PowerPlan? Original(Guid id)
    {
        var path = Snapshot(id);
        if (!File.Exists(path)) return null;
        try
        {
            var plan = JsonSerializer.Deserialize<PowerPlan>(File.ReadAllBytes(path));
            if (plan == null || plan.Id != id || plan.Awake) throw new InvalidDataException("电源计划备份无效。");
            return plan;
        }
        catch (JsonException ex) { throw new InvalidDataException("无法读取电源计划备份。", ex); }
    }

    static void Save(PowerPlan plan)
    {
        var path = Snapshot(plan.Id);
        var folder = Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        var temp = Path.Combine(folder.FullName, Path.GetRandomFileName());
        try
        {
            File.WriteAllBytes(temp, JsonSerializer.SerializeToUtf8Bytes(plan));
            File.Move(temp, path, true);
        }
        finally { File.Delete(temp); }
    }

    static void Write(PowerPlan from, PowerPlan to)
    {
        if (from.SleepSeconds != to.SleepSeconds)
            Check(PowerWriteACValueIndex(0, to.Id, SleepGroup, StandbyIdle, to.SleepSeconds));
        if (from.HibernateSeconds != to.HibernateSeconds)
            Check(PowerWriteACValueIndex(0, to.Id, SleepGroup, HibernateIdle, to.HibernateSeconds));
        if (ActiveScheme() == to.Id) Check(PowerSetActiveScheme(0, to.Id));
    }

    internal static void Apply(PowerPlan shown, PowerPlan target)
    {
        if (Read() != shown || shown.Id != target.Id || (!target.Awake && target != Original(shown.Id)))
            throw new InvalidOperationException("电源计划已变更，请刷新后再操作。");
        if (shown == target) return;
        if (target.Awake) Save(shown);
        try
        {
            Write(shown, target);
            if (Read() != target) throw new InvalidOperationException("Windows 未应用所选计时。");
        }
        catch (Exception error) when (error is Win32Exception or InvalidOperationException)
        {
            try { Write(target, shown); }
            catch (Win32Exception rollback)
            {
                throw new IOException($"设置未完成，撤销时发生错误。请核对 Windows 电源设置。{rollback.Message}", error);
            }
            throw;
        }
        if (!target.Awake) File.Delete(Snapshot(target.Id));
    }
}
