using System;
using System.Runtime.InteropServices;

namespace Orbit;

/// <summary>Read-only snapshot of the current interactive desktop, independent of client polling.</summary>
internal sealed record DisplayTopology(int Screens, int VirtualScreens, bool Verified)
{
    const uint AttachedToDesktop = 0x1, MirroringDriver = 0x8, MonitorActive = 0x1;
    const int MonitorCount = 80; // SM_CMONITORS counts visible desktop outputs.

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    struct DisplayDevice
    {
        public uint Size;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 32)] public string? Name;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string? Description;
        public uint Flags;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string? DeviceId;
        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)] public string? DeviceKey;
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
    static extern bool EnumDisplayDevicesW(string? adapter, uint index, ref DisplayDevice device, uint flags);

    [DllImport("user32.dll", ExactSpelling = true)]
    static extern int GetSystemMetrics(int index);

    static bool ReadDevice(string? adapter, uint index, out DisplayDevice device)
    {
        device = new DisplayDevice { Size = (uint)Marshal.SizeOf<DisplayDevice>() };
        return EnumDisplayDevicesW(adapter, index, ref device, 0);
    }

    // Classify only the hardware model component, never the display number or friendly name.
    internal static bool? IsSudoVda(string? deviceId)
    {
        const string prefix = @"MONITOR\";
        if (deviceId == null || !deviceId.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)) return null;
        var model = deviceId.AsSpan(prefix.Length);
        int end = model.IndexOf('\\');
        if (end >= 0) model = model[..end];
        return model.IsEmpty ? null : model.Equals("SMKD1CE", StringComparison.OrdinalIgnoreCase);
    }

    internal static DisplayTopology Read()
    {
        int expected = GetSystemMetrics(MonitorCount);
        int screens = 0, virtualScreens = 0;
        bool verified = expected > 0;
        for (uint i = 0; ReadDevice(null, i, out var adapter); i++)
        {
            if ((adapter.Flags & (AttachedToDesktop | MirroringDriver)) != AttachedToDesktop) continue;
            screens++;
            if (string.IsNullOrEmpty(adapter.Name)) { verified = false; continue; }
            bool active = false, hasVirtual = false;
            for (uint j = 0; ReadDevice(adapter.Name, j, out var monitor); j++)
            {
                if ((monitor.Flags & MonitorActive) == 0) continue;
                active = true;
                bool? match = IsSudoVda(monitor.DeviceId);
                if (match == null) verified = false;
                if (match == true) hasVirtual = true;
            }
            if (!active) verified = false;
            if (hasVirtual) virtualScreens++;
        }
        // Enumeration can race a hotplug or fail partway through the adapter list.
        return new(screens, virtualScreens, verified && screens == expected && GetSystemMetrics(MonitorCount) == expected);
    }

    internal string Describe(int connected)
    {
        if (!Verified || Screens <= 0) return "显示状态未知，请在 Windows 显示设置中核对。";
        string count = $"活动屏幕 {Screens} 块";
        if (VirtualScreens == 0) return $"{count} · 未检测到 SudoVDA 虚拟屏";
        string summary = $"{count} · 虚拟屏 {VirtualScreens} 块";
        if (connected < 0) return $"{summary} · 连接状态未知";
        if (connected == 0) return $"{summary} · 已无客户端连接，虚拟屏仍在。请在平板长按电脑，选择「退出串流」。";
        return summary;
    }
}
