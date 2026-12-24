using System.Windows;
using Orbit.Engine;

namespace Orbit;

public partial class ManagementWindow : Window
{
    internal ManagementWindow(WindowOptions options, ApolloState state, DisplayTopology topology, int connected)
    {
        InitializeComponent();
        SettingsLayout.Fit(this);
        Host.Text = state switch
        {
            ApolloState.Ready => "主机已就绪",
            ApolloState.LoginRequired => "等待登录",
            ApolloState.SetupRequired => "等待初始化",
            _ => "等待串流服务"
        };
        DisplayWindow.ShowSummary(Summary, topology, connected);
        Encoder.IsEnabled = state == ApolloState.Ready;
        Web.IsEnabled = ApolloSetup.Installed;
        Minimize.IsChecked = options.MinimizeToTray;
        KeepTray.IsChecked = options.CloseToTray;
        Login.IsChecked = WindowOptions.AtLogin;
        Motion.SelectedIndex = (int)options.Motion;
        Closed += (_, _) => Conceal();
    }

    internal WindowOptions SelectedOptions => new(Minimize.IsChecked == true, KeepTray.IsChecked == true,
        (MotionMode)Motion.SelectedIndex);

    internal void Conceal()
    {
        Credentials.Clear();
        Credentials.Visibility = Visibility.Collapsed;
        Reveal.Content = "显示本机保存的凭据";
    }
}
