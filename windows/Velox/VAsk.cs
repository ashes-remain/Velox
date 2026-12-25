using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;

namespace Velox;

/// <summary>A question in black glass with an ember edge (v0.2.4), like on the phone. The yellow button is the kind one.</summary>
public static class VAsk
{
    /// <summary>true: the yellow button, false: the other one, null: closed (Esc, or a click beside it): nothing changes.</summary>
    public static bool? Show(Window? owner, string title, string text, string yes, string no, string? extra = null)
    {
        var res = Application.Current.Resources; bool? answer = null;
        var w = new Window
        {
            Title = title, Owner = owner is { IsVisible: true } ? owner : null, ShowInTaskbar = false, WindowStyle = WindowStyle.None, AllowsTransparency = true, Background = Brushes.Transparent,
            SizeToContent = SizeToContent.WidthAndHeight, ResizeMode = ResizeMode.NoResize, WindowStartupLocation = owner is { IsVisible: true } ? WindowStartupLocation.CenterOwner : WindowStartupLocation.CenterScreen, FontFamily = new FontFamily("Segoe UI"),
        };
        var sp = new StackPanel { Width = 380 };
        sp.Children.Add(new TextBlock { Text = title, FontSize = 19, FontWeight = FontWeights.Bold, Foreground = (Brush)res["TextHi"], TextWrapping = TextWrapping.Wrap });
        sp.Children.Add(new TextBlock { Text = text, FontSize = 13.5, Foreground = (Brush)res["TextHi"], TextWrapping = TextWrapping.Wrap, Margin = new Thickness(0, 10, 0, 0) });
        if (extra != null) sp.Children.Add(new TextBlock { Text = extra, FontSize = 26, FontWeight = FontWeights.Bold, Foreground = (Brush)res["Yellow"], HorizontalAlignment = HorizontalAlignment.Center, Margin = new Thickness(0, 14, 0, 0) });
        var a = new Button { Content = yes, Style = (Style)res["YellowBtn"], Margin = new Thickness(0, 18, 0, 0), HorizontalAlignment = HorizontalAlignment.Stretch, IsDefault = true, Padding = new Thickness(12, 10, 12, 10) };
        var b = new Button { Content = no, Style = (Style)res["Btn"], Margin = new Thickness(0, 8, 0, 0), HorizontalAlignment = HorizontalAlignment.Stretch, Padding = new Thickness(12, 10, 12, 10) };
        a.Click += (_, _) => { answer = true; w.Close(); }; b.Click += (_, _) => { answer = false; w.Close(); };
        sp.Children.Add(a); sp.Children.Add(b);
        w.Content = new Border { Child = sp, Padding = new Thickness(24), CornerRadius = new CornerRadius(20), Background = new SolidColorBrush(Color.FromRgb(5, 1, 1)), BorderBrush = new SolidColorBrush(Color.FromArgb(0xB4, 0xFF, 0x8A, 0x5C)), BorderThickness = new Thickness(1) };
        w.PreviewKeyDown += (_, k) => { if (k.Key == Key.Escape) w.Close(); };
        w.ShowDialog();
        return answer;
    }
}
