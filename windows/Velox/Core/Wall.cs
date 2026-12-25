using System.Runtime.CompilerServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace Velox.Core;

/// <summary>
/// The Ghost V wallpaper (v0.2.1): drawn from vector art (GhostArt) at the window's own size and DPI, so it's sharp on
/// any screen, and stored at full strength (the brightness is set when it's shown). Made once per resize, never per
/// frame. Small blurred copies, already darkened for each kind of glass card, are what <see cref="Glass"/> shows.
/// </summary>
public static class Wall
{
    /// <summary>How bright the wallpaper is shown over pure black (user's pick: between home 34 % and chat 24 %).</summary>
    public const double Strength = 0.45;
    const int Down = 4;
    public static BitmapSource? Sharp { get; private set; }
    static readonly Dictionary<string, BitmapSource> glass = new();
    public static Size Size { get; private set; }
    public static FrameworkElement? Root { get; private set; }
    public static event Action? Changed;
    static DispatcherTimer? timer;

    /// <summary>Hooks the window: the wallpaper follows its size, 250 ms after the last resize.</summary>
    public static void Attach(FrameworkElement root, Image target)
    {
        Root = root;
        void Later()
        {
            timer ??= new DispatcherTimer { Interval = TimeSpan.FromMilliseconds(250) };
            timer.Stop();
            timer.Tick -= OnTick; timer.Tick += OnTick;
            timer.Start();
        }
        void OnTick(object? s, EventArgs e)
        {
            timer!.Stop();
            try { Render(root, target); } catch (Exception ex) { Dbg.Log("look", "wallpaper: " + ex.Message); }
        }
        root.SizeChanged += (_, _) => Later();
        if (Window.GetWindow(root) is Window w) w.DpiChanged += (_, _) => Later();
        Later();
    }

    public static BitmapSource? GlassFor(string kind) => glass.TryGetValue(kind, out var b) ? b : null;

    static void Render(FrameworkElement root, Image target)
    {
        double w = root.ActualWidth, h = root.ActualHeight;
        if (w < 10 || h < 10) return;
        var dpi = VisualTreeHelper.GetDpi(root).DpiScaleX;
        var full = new Grid { Width = w, Height = h, Background = Brushes.Black, ClipToBounds = true };
        full.Children.Add(Fire(w, h));
        var sharp = Snap(full, w, h, dpi);
        // The blurred backdrop for glass: small, soft.
        var soft = new Grid { Width = w, Height = h, Background = Brushes.Black };
        soft.Children.Add(new Image { Source = sharp, Width = w, Height = h, Stretch = Stretch.Fill, Effect = null });
        var blur = Snap(soft, w, h, 1.0 / Down);
        glass.Clear();
        // 80 % see-through: the blurred wallpaper (at the shown strength) darkened only 20 % toward black.
        glass["card"] = Tint(blur, w, h, Color.FromArgb(51, 0, 0, 0), null);
        glass["chat"] = Tint(blur, w, h, Color.FromArgb(89, 0, 0, 0), null);
        glass["dim"] = Tint(blur, w, h, Color.FromArgb(115, 0, 0, 0), null);
        glass["mine"] = Tint(blur, w, h, Color.FromArgb(89, 0, 0, 0), Color.FromArgb(140, 0x4A, 0x08, 0x06));
        Sharp = sharp; Size = new Size(w, h);
        target.Source = sharp; target.Opacity = Strength;
        Changed?.Invoke();
    }

    static BitmapSource Tint(BitmapSource blur, double w, double h, Color dark, Color? red)
    {
        var dv = new DrawingVisual();
        using (var dc = dv.RenderOpen())
        {
            var r = new Rect(0, 0, w, h);
            dc.DrawRectangle(Brushes.Black, null, r);
            dc.PushOpacity(Strength); dc.DrawImage(blur, r); dc.Pop();
            dc.DrawRectangle(new SolidColorBrush(dark), null, r);
            if (red is Color c) dc.DrawRectangle(new SolidColorBrush(c), null, r);
        }
        int pw = Math.Max(1, (int)Math.Ceiling(w / Down)), ph = Math.Max(1, (int)Math.Ceiling(h / Down));
        var rtb = new RenderTargetBitmap(pw, ph, 96.0 / Down, 96.0 / Down, PixelFormats.Pbgra32);
        rtb.Render(dv); rtb.Freeze();
        return rtb;
    }

    /// <summary>Where the V sits: to the right on a wide window (over the chat, clear of the device list).</summary>
    static UIElement Art(double w, double h)
    {
        double s, x, y;
        if (h >= w) { s = w * 1.3; x = (w - s) / 2 + w * 0.04; y = h * 0.40; }
        else { s = h * 1.15; x = w * 0.62 - s / 2; y = h * 0.02; }
        var c = new Canvas();
        var tg = new TransformGroup();
        tg.Children.Add(new ScaleTransform(s / 1000, s / 1000));
        tg.Children.Add(new TranslateTransform(x, y));
        c.RenderTransform = tg;
        foreach (var sh in GhostArt.Shapes)
        {
            var geo = Geometry.Parse((sh.EvenOdd ? "F0 " : "F1 ") + sh.D);
            c.Children.Add(new System.Windows.Shapes.Path { Data = geo, Fill = new LinearGradientBrush(C(sh.Top), C(sh.Bottom), 90) });
        }
        return c;
    }

    /// <summary>The fire: over the chat (between the device list and the speed panel), its tip just above the message bar.</summary>
    static UIElement Fire(double w, double h)
    {
        var img = new BitmapImage(new Uri("pack://application:,,,/vx_fire.jpg"));
        bool wide = w > 760;
        double left = wide ? 310 : 0, right = wide ? 250 : 0, bar = 76;
        double k = Math.Min((h - bar) * 0.74 / 561, (w - left - right) * 0.95 / 559);
        var c = new Canvas { Width = w, Height = h };
        var i = new Image { Source = img, Width = 1594 * k, Height = 1288 * k, Stretch = Stretch.Fill };
        Canvas.SetLeft(i, left + (w - left - right) / 2 - 802 * k); Canvas.SetTop(i, h - bar - 10 - 881 * k);
        c.Children.Add(i); return c;
    }

    static Color C(uint v) => Color.FromArgb((byte)(v >> 24), (byte)(v >> 16), (byte)(v >> 8), (byte)v);

    static BitmapSource Snap(FrameworkElement e, double w, double h, double scale)
    {
        e.Measure(new Size(w, h)); e.Arrange(new Rect(0, 0, w, h)); e.UpdateLayout();
        int pw = Math.Max(1, (int)Math.Ceiling(w * scale)), ph = Math.Max(1, (int)Math.Ceiling(h * scale));
        var rtb = new RenderTargetBitmap(pw, ph, 96 * scale, 96 * scale, PixelFormats.Pbgra32);
        rtb.Render(e); rtb.Freeze();
        return rtb;
    }

    static T With<T>(this T t, Action<T> a) { a(t); return t; }
}

/// <summary>
/// Black glass on any Border (v0.2.1): core:Glass.Kind="card" | "mine" | "dim". The border's background becomes the
/// blurred wallpaper behind it (lined up with its place in the window), 80 % see-through, so it looks like frosted
/// black glass. Kind empty or "none": the border's own background (from its style or triggers) is used.
/// </summary>
public static class Glass
{
    public static readonly DependencyProperty KindProperty = DependencyProperty.RegisterAttached(
        "Kind", typeof(string), typeof(Glass), new PropertyMetadata(null, OnKind));
    public static void SetKind(DependencyObject d, string? v) => d.SetValue(KindProperty, v);
    public static string? GetKind(DependencyObject d) => (string?)d.GetValue(KindProperty);

    sealed class State { public Rect Last; public BitmapSource? Src; public bool Hooked; public EventHandler? OnLayout; public Action? OnWall; }
    static readonly ConditionalWeakTable<Border, State> states = new();

    static void OnKind(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        if (d is not Border b) return;
        var st = states.GetValue(b, _ => new State());
        if (!st.Hooked)
        {
            st.Hooked = true;
            st.OnLayout = (_, _) => Update(b, st);
            st.OnWall = () => { st.Src = null; Update(b, st); };
            b.Loaded += (_, _) => { b.LayoutUpdated -= st.OnLayout; b.LayoutUpdated += st.OnLayout; Wall.Changed -= st.OnWall; Wall.Changed += st.OnWall; Update(b, st); };
            b.Unloaded += (_, _) => { b.LayoutUpdated -= st.OnLayout; Wall.Changed -= st.OnWall; };
            if (b.IsLoaded) { b.LayoutUpdated += st.OnLayout; Wall.Changed += st.OnWall; }
        }
        st.Src = null;
        Update(b, st);
    }

    static void Update(Border b, State st)
    {
        var kind = GetKind(b);
        if (string.IsNullOrEmpty(kind) || kind == "none") { if (st.Src != null || b.ReadLocalValue(Border.BackgroundProperty) is ImageBrush) b.ClearValue(Border.BackgroundProperty); st.Src = null; return; }
        var root = Wall.Root; var src = Wall.GlassFor(kind);
        if (root == null || src == null || !b.IsVisible || b.ActualWidth < 1) return;
        Rect r;
        try
        {
            if (!root.IsAncestorOf(b)) { if (st.Src == null) b.Background = new SolidColorBrush(Color.FromRgb(10, 4, 3)); return; }
            r = b.TransformToAncestor(root).TransformBounds(new Rect(0, 0, b.ActualWidth, b.ActualHeight));
        }
        catch { return; }
        if (st.Src == src && Math.Abs(r.X - st.Last.X) < 0.5 && Math.Abs(r.Y - st.Last.Y) < 0.5 && Math.Abs(r.Width - st.Last.Width) < 0.5 && Math.Abs(r.Height - st.Last.Height) < 0.5) return;
        st.Last = r; st.Src = src;
        b.Background = new ImageBrush(src) { ViewboxUnits = BrushMappingMode.Absolute, Viewbox = r, Stretch = Stretch.Fill };
    }
}
