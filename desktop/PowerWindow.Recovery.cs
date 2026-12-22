using System;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;

namespace Orbit;

public partial class PowerWindow
{
    void OpenRecovery(object sender, RoutedEventArgs args)
    {
        try { RecoveryPanel().ShowDialog(); }
        catch (Exception e) when (App.Recoverable(e))
        {
            MessageBox.Show(this, e.Message, "Orbit · 无法打开重启设置");
        }
    }

    internal Window RecoveryPanel()
    {
        var content = new StackPanel { Margin = new Thickness(28, 24, 28, 26) };
        var panel = new Window
        {
            Title = "Orbit  ·  平板重启电脑", Width = 510, FontFamily = FontFamily, FontSize = 14,
            Content = content, SizeToContent = SizeToContent.Height, ResizeMode = ResizeMode.NoResize,
            WindowStartupLocation = WindowStartupLocation.CenterOwner, ShowInTaskbar = false
        };
        if (IsVisible) panel.Owner = this;
        void Note(string text, bool header = false) => content.Children.Add(new TextBlock
        {
            Text = text, TextWrapping = TextWrapping.Wrap, FontSize = header ? 21 : 14,
            Foreground = (Brush)FindResource(header ? "Ink" : "Soft"),
            Margin = new Thickness(0, 0, 0, 14), LineHeight = header ? 30 : 22
        });
        var current = ServiceStatus.Read(RecoverySetup.Name);
        Note($"平板重启电脑    ·    {current.State}", true);
        Note("即使串流画面打不开，指定平板也能请求重启。Windows 完全无响应时需使用独立的硬件复位设备。");
        RecoveryDevice[] devices;
        try { devices = RecoveryDevice.Read(); }
        catch (Exception e) when (e is IOException or InvalidDataException or UnauthorizedAccessException)
        {
            devices = [];
            Note(e.Message);
        }
        var permission = RecoverySetup.Permission;
        string? grant = permission?.Grant;
        int selected = Array.FindIndex(devices, d => d.Grant == grant);
        if (grant != null && selected < 0) Note("此前授权的设备已失效。请重新选择设备或关闭服务。");
        if (devices.Length == 0) Note("请先通过 Apollo 配对平板并授予桌面控制权限。");
        var picker = new ComboBox
        {
            ItemsSource = devices.Select(d => $"{d.Name}   ·   {d.Pin[..10]}").ToArray(),
            SelectedIndex = selected < 0 && devices.Length == 1 ? 0 : selected,
            Padding = new Thickness(8), Margin = new Thickness(0, 0, 0, 12)
        };
        content.Children.Add(picker);
        var direct = new CheckBox
        {
            Content = "除家庭局域网外，允许通过 Orbit 异地直连",
            IsChecked = permission?.Direct == true, IsEnabled = DirectNetwork.OwnService || permission?.Direct == true,
            Margin = new Thickness(0, 4, 0, 16)
        };
        content.Children.Add(direct);
        var force = new CheckBox
        {
            Content = "允许强制重启（会丢失未保存的内容）",
            IsChecked = permission?.Force == true, Margin = new Thickness(0, 0, 0, 16)
        };
        content.Children.Add(force);
        Note("只允许一台平板。开启后，Orbit Recovery 随系统启动，通过 TCP 47995 验证配对证书。移除配对或撤销桌面控制权限会阻止请求。");
        Note("平板长按电脑 → 电源与恢复。先检查连接，再选择重启。强制重启会丢失未保存的内容。");
        var actions = new StackPanel { Orientation = Orientation.Horizontal, HorizontalAlignment = HorizontalAlignment.Right };
        content.Children.Add(actions);
        var disable = new Button { Content = "关闭并撤销", IsEnabled = current.Status != null };
        var cancel = new Button { Content = "取消", IsCancel = true, Margin = new Thickness(8, 0, 8, 0) };
        var save = new Button { Content = "授权并启用", Style = (Style)FindResource("primary"), IsEnabled = picker.SelectedIndex >= 0 };
        actions.Children.Add(disable);
        actions.Children.Add(cancel);
        actions.Children.Add(save);
        picker.SelectionChanged += (_, _) =>
        {
            save.IsEnabled = picker.SelectedIndex >= 0;
            force.IsChecked = picker.SelectedIndex == selected && permission?.Force == true;
            direct.IsChecked = picker.SelectedIndex == selected && permission?.Direct == true;
        };
        async void Apply(object sender, RoutedEventArgs args)
        {
            bool enable = sender == save;
            bool remote = direct.IsChecked == true;
            bool forced = force.IsChecked == true;
            var device = enable ? devices[picker.SelectedIndex] : null;
            var prompt = device == null ? "停止并移除重启服务，撤销平板重启权限？" :
                $"允许「{device.Name}」通过{(remote ? "局域网和 Orbit 异地直连" : "家庭局域网")}重启这台电脑？\n\n{(forced ? "该平板可以强制关闭应用。" : "只允许普通重启。")}已有重启授权将被替换。";
            if (MessageBox.Show(panel, prompt, "Orbit", MessageBoxButton.YesNo, MessageBoxImage.Warning,
                MessageBoxResult.No) != MessageBoxResult.Yes) return;
            content.IsEnabled = false;
            try
            {
                if (device == null) await App.Elevated("--disable-recovery");
                else await App.Elevated("--allow-recovery", new RecoveryPermission(device.Grant, remote, forced).Encoded);
                if (panel.IsVisible)
                {
                    MessageBox.Show(panel, enable ? "已授权，平板可检查恢复连接。" : "已关闭并撤销重启权限。", "Orbit");
                    panel.Close();
                }
            }
            catch (Exception e) when (App.Recoverable(e))
            {
                if (panel.IsVisible) MessageBox.Show(panel, e.Message, "Orbit");
            }
            finally { content.IsEnabled = true; }
        }
        disable.Click += Apply;
        save.Click += Apply;
        return panel;
    }
}
