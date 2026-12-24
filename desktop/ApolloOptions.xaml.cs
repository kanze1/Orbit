using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;
using Orbit.Engine;

namespace Orbit;

public partial class ApolloOptions : Window
{
    static readonly string[] PassNames = [NvencSettings.Single, NvencSettings.Quarter, NvencSettings.Full];
    readonly EncoderState? encoder;
    readonly DeviceAccess access;
    internal NvencSettings? EncoderSelection { get; private set; }
    internal DeviceAccess SelectedAccess => access.WithControl(Interactive.IsChecked)
        .With(DeviceAccess.Gamepad, Pad.IsChecked == true)
        .With(DeviceAccess.PasteToHost, Paste.IsChecked == true)
        .With(DeviceAccess.CopyFromHost, Copy.IsChecked == true);

    private ApolloOptions()
    {
        InitializeComponent();
        SettingsLayout.Fit(this);
    }

    internal ApolloOptions(PairedDevice device, DeviceAccess current) : this()
    {
        access = current;
        Permissions.Visibility = Visibility.Visible;
        Heading.Text = "设备权限";
        Summary.Text = device.Name;
        Interactive.IsChecked = current.Control;
        if (current.Control == null)
            InputHint.Text = "此设备只获得了部分控制权限。保留半选状态可维持原有权限。勾选后将允许启动应用、键鼠、触控和手写笔。";
        Pad.IsChecked = current.Has(DeviceAccess.Gamepad);
        Paste.IsChecked = current.Has(DeviceAccess.PasteToHost);
        Copy.IsChecked = current.Has(DeviceAccess.CopyFromHost);
        Save.Content = "保存权限";
    }

    internal ApolloOptions(EncoderState state, MotionMode motion = MotionMode.Still) : this()
    {
        encoder = state;
        Encoding.Visibility = Visibility.Visible;
        Heading.Text = "NVENC 与显示";
        Summary.Text = $"编码器   {state.Encoder}      /      已保存 · {state.Current.Scheme}\n{state.Current.Label}\n{state.Current.HostLabel}";
        for (int i = 1; i <= 7; i++) Preset.Items.Add($"P{i}");
        SelectOptions(state.Current);
        var choices = new[] { (Fast, NvencSettings.Fast), (Office, NvencSettings.Office),
                              (Balanced, NvencSettings.Balanced), (Quality, NvencSettings.Quality) };
        foreach (var (button, scheme) in choices)
        {
            button.Content = scheme.Scheme;
            button.Click += (_, _) => SelectOptions(scheme);
        }
        void Preview()
        {
            var selection = SelectedEncoding(state.Current);
            Selection.Text = (selection.SameEncoding(state.Current) ? "已保存" : "待保存") + " · " + selection.Scheme;
            foreach (var (button, scheme) in choices)
            {
                if (selection.SameEncoding(scheme))
                {
                    button.Background = (Brush)FindResource("Ink");
                    button.Foreground = Brushes.White;
                }
                else
                {
                    button.ClearValue(Control.BackgroundProperty);
                    button.ClearValue(Control.ForegroundProperty);
                }
            }
            if (!IsVisible || motion == MotionMode.Still || !SystemParameters.ClientAreaAnimation) return;
            var fade = new DoubleAnimation(.55, 1, TimeSpan.FromMilliseconds(160)) { FillBehavior = FillBehavior.Stop };
            Timeline.SetDesiredFrameRate(fade, motion == MotionMode.Economy ? 30 : 60);
            Selection.BeginAnimation(OpacityProperty, fade);
        }
        Preview();
        Preset.SelectionChanged += (_, _) => Preview();
        Passes.SelectionChanged += (_, _) => Preview();
        Aq.Checked += (_, _) => Preview();
        Aq.Unchecked += (_, _) => Preview();
        RealtimeHags.IsChecked = state.Current.Realtime;
        ExclusiveDisplay.IsChecked = state.Current.Exclusive;
        RevertDisplay.IsChecked = state.Current.Revert;
        HostOptions.Expanded += (_, _) => HostOptions.BringIntoView();
        if (state.Original is { } original)
        {
            Original.Text = $"可恢复 · {original.Scheme}   {original.Label}\n{original.HostLabel}";
            Restore.Visibility = Visibility.Visible;
        }
        else Original.Visibility = Visibility.Collapsed;
        Save.Content = "保存配置";
    }

    NvencSettings SelectedEncoding(NvencSettings current) => current.Customize(
        (Preset.SelectedIndex + 1).ToString(System.Globalization.CultureInfo.InvariantCulture),
        PassNames[Passes.SelectedIndex], Aq.IsChecked == true);

    void SelectOptions(NvencSettings settings)
    {
        Preset.SelectedIndex = settings.QualityLevel[0] - '1';
        Passes.SelectedIndex = Array.IndexOf(PassNames, settings.Pass);
        Aq.IsChecked = settings.Aq;
    }

    void Accept(object sender, RoutedEventArgs args)
    {
        if (encoder != null)
        {
            EncoderSelection = sender == Restore ? encoder.Original :
                SelectedEncoding(encoder.Current)
                    .WithHostOptions(RealtimeHags.IsChecked == true, ExclusiveDisplay.IsChecked == true, RevertDisplay.IsChecked == true);
        }
        DialogResult = true;
    }
}
