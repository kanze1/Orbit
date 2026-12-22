using System;
using System.Windows;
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
        MaxHeight = SystemParameters.WorkArea.Height;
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

    internal ApolloOptions(EncoderState state) : this()
    {
        encoder = state;
        Encoding.Visibility = Visibility.Visible;
        Heading.Text = "NVENC 与显示";
        Summary.Text = $"编码器   {state.Encoder}      /      已保存   {state.Current.Label}\n{state.Current.HostLabel}";
        for (int i = 1; i <= 7; i++) Preset.Items.Add($"P{i}");
        SelectOptions(state.Current);
        RealtimeHags.IsChecked = state.Current.Realtime;
        ExclusiveDisplay.IsChecked = state.Current.Exclusive;
        RevertDisplay.IsChecked = state.Current.Revert;
        HostOptions.Expanded += (_, _) => HostOptions.BringIntoView();
        if (state.Original is { } original)
        {
            Original.Text = $"可恢复   {original.Label}\n{original.HostLabel}";
            Restore.Visibility = Visibility.Visible;
        }
        else Original.Visibility = Visibility.Collapsed;
        Save.Content = "保存配置";
    }

    void ChoosePreset(object sender, RoutedEventArgs args) =>
        SelectOptions(sender == Fast ? NvencSettings.Fast :
                      sender == Office ? NvencSettings.Office :
                      sender == Quality ? NvencSettings.Quality : NvencSettings.Balanced);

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
            var preset = (Preset.SelectedIndex + 1).ToString(System.Globalization.CultureInfo.InvariantCulture);
            var pass = PassNames[Passes.SelectedIndex];
            EncoderSelection = sender == Restore ? encoder.Original :
                encoder.Current.Customize(preset, pass, Aq.IsChecked == true)
                    .WithHostOptions(RealtimeHags.IsChecked == true, ExclusiveDisplay.IsChecked == true, RevertDisplay.IsChecked == true);
        }
        DialogResult = true;
    }
}
