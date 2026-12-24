using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Interop;
using System.Windows.Media;
using Screen = System.Windows.Forms.Screen;

namespace Orbit;

internal static class SettingsLayout
{
    // CenterOwner can put a dialog on a different monitor from the system work area.
    // Screen reports pixels. Window bounds include the title bar and use WPF units.
    internal static void Fit(Window dialog)
    {
        dialog.MaxWidth = SystemParameters.WorkArea.Width;
        dialog.MaxHeight = SystemParameters.WorkArea.Height;
        void Refresh(DpiScale dpi)
        {
            var handle = new WindowInteropHelper(dialog).Handle;
            if (handle == IntPtr.Zero) return;
            var area = Screen.FromHandle(handle).WorkingArea;
            Constrain(dialog, new Size(area.Width, area.Height), dpi);
        }
        dialog.SourceInitialized += (_, _) => Refresh(VisualTreeHelper.GetDpi(dialog));
        dialog.LocationChanged += (_, _) => Refresh(VisualTreeHelper.GetDpi(dialog));
        dialog.DpiChanged += (_, e) => Refresh(e.NewDpi);
    }

    internal static void Constrain(Window dialog, Size pixels, DpiScale dpi)
    {
        dialog.MaxWidth = Math.Floor(pixels.Width / dpi.DpiScaleX);
        dialog.MaxHeight = Math.Floor(pixels.Height / dpi.DpiScaleY);
    }

    internal static Window Create(Window owner, string title, double width, FrameworkElement content)
    {
        var dialog = new Window
        {
            Title = "Orbit  ·  " + title, Width = width, FontFamily = owner.FontFamily, FontSize = 14,
            Content = new ScrollViewer { Content = content, VerticalScrollBarVisibility = ScrollBarVisibility.Auto,
                HorizontalScrollBarVisibility = ScrollBarVisibility.Disabled },
            SizeToContent = SizeToContent.Height, ResizeMode = ResizeMode.NoResize,
            WindowStartupLocation = WindowStartupLocation.CenterOwner, ShowInTaskbar = false,
            UseLayoutRounding = true
        };
        if (owner.IsVisible) dialog.Owner = owner;
        Fit(dialog);
        return dialog;
    }
}
