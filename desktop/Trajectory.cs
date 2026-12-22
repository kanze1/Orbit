using System;
using System.Diagnostics;
using System.Runtime.CompilerServices;
using System.Runtime.InteropServices;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using static System.Math;

namespace Orbit;

// Kanzei's first-contact figure, in the same 800-unit coordinate space as OrbitArt.java.
// Rasterise the fine filaments together instead of allocating thousands of WPF visuals.
public sealed class Trajectory : FrameworkElement
{
    const int Side = 800, Threads = 112, Steps = 180, Particles = 8000;
    const uint Ink = 0xff111114, Indigo = 0xff142a8f;
    static readonly Point Centre = new(388, 366), Pivot = new(.692 * Side, .644 * Side);
    static readonly double Ct = Cos(.4), St = Sin(.4), Cr = Cos(-.61), Sr = Sin(-.61);
    static readonly Pen Signal = Stroke(255, 244, 90, 18, 2), Guide = Stroke(255, 244, 90, 18, 1.15);
    static readonly Pen Ticks = Stroke(82, 17, 17, 20, .8), Rim = Stroke(46, 17, 17, 20, .8);
    static readonly Geometry Dial = BuildDial();
    static readonly Seed[] Dust = MakeSeeds();
    internal int FramesPerSecond { get; set; } = 60;
    readonly Frame frame = new();
    readonly WriteableBitmap image = new(Side, Side, 96, 96, PixelFormats.Pbgra32, null);
    readonly DrawingGroup signalLayer = new();
    readonly Stopwatch elapsed = new();
    Task? pending;
    Point cursor;
    double influence, previous, nextFrame;
    bool paused, initialized;

    internal bool Paused { get => paused; set { paused = value; Animate(); } }

    public Trajectory()
    {
        RenderOptions.SetBitmapScalingMode(this, BitmapScalingMode.Linear);
        IsVisibleChanged += (_, _) => Animate();
        Loaded += (_, _) => Animate();
        Unloaded += (_, _) => Stop();
    }

    internal void Animate()
    {
        if (!IsVisible || !IsLoaded || Paused || !SystemParameters.ClientAreaAnimation ||
            Window.GetWindow(this) is not { WindowState: not WindowState.Minimized, IsActive: true })
        {
            Stop();
            return;
        }
        if (elapsed.IsRunning) return;
        elapsed.Start();
        nextFrame = elapsed.Elapsed.TotalSeconds;
        CompositionTarget.Rendering += Tick;
    }

    void Stop()
    {
        if (!elapsed.IsRunning) return;
        elapsed.Stop();
        CompositionTarget.Rendering -= Tick;
    }

    // One reusable frame and one producer. Never queue work behind a slow frame or
    // block input waiting for either the rasterizer or the compositor.
    void Tick(object? sender, EventArgs args)
    {
        double now = elapsed.Elapsed.TotalSeconds;
        if (!initialized || now < nextFrame || pending is { IsCompleted: false }) return;
        AdvanceFrame(now);
    }

    void AdvanceFrame(double now)
    {
        if (pending != null)
        {
            pending.GetAwaiter().GetResult();
            if (!image.TryLock(new Duration(TimeSpan.Zero))) return;
            Upload();
            pending = null;
        }

        double size = Min(ActualWidth, ActualHeight);
        if (size <= 0) return;
        if (IsMouseOver)
        {
            var mouse = Mouse.GetPosition(this);
            cursor = new Point((mouse.X - (ActualWidth - size) * .5) * Side / size,
                (mouse.Y - (ActualHeight - size) * .5) * Side / size);
        }
        influence += ((IsMouseOver ? 1 : 0) - influence) * (1 - Exp(-9 * (now - previous)));
        previous = now;
        nextFrame = Max(nextFrame + 1.0 / FramesPerSecond, now);
        // Copy input values before dispatching work. Only the UI thread touches WPF objects.
        var pointer = cursor;
        var pull = influence;
        pending = Task.Run(() => frame.Rasterize(now, pointer, pull));
    }

    static Pen Stroke(byte a, byte r, byte g, byte b, double weight)
    {
        var pen = new Pen(new SolidColorBrush(Color.FromArgb(a, r, g, b)), weight);
        pen.Freeze();
        return pen;
    }

    static StreamGeometry BuildDial()
    {
        var geometry = new StreamGeometry();
        using (var path = geometry.Open())
            for (int i = 0; i < 240; ++i)
            {
                var (sin, cos) = SinCos(Tau * i / 240);
                var direction = new Vector(cos, sin);
                path.BeginFigure(Centre + direction * 325, false, false);
                path.LineTo(Centre + direction * (i % 20 == 0 ? 341 : i % 5 == 0 ? 333 : 328), true, false);
            }
        geometry.Freeze();
        return geometry;
    }

    readonly record struct Seed(double Offset, double U, double V, double Width, double Speed, double Size);

    static Seed[] MakeSeeds()
    {
        // Match the fixed distribution used by the homepage, including its stage-stop sample.
        uint state = 597;
        double Next() => (state = unchecked(state * 1664525u + 1013904223u)) / 4294967296d;
        var seeds = new Seed[Particles];
        for (int i = 0; i < seeds.Length; ++i)
        {
            double offset = Tau * Next();
            var (sin, cos) = SinCos(Tau * Next());
            double width = 1 + (Next() - .5) * (i % 5 == 0 ? 2.2 : .36);
            seeds[i] = new(offset, width * cos, width * sin, width, .12 + Next() * .15, .45 + Pow(Next(), 3) * 2.7);
            Next();
        }
        return seeds;
    }

    // A deformed, tapered elliptical cross section shared by every strand of a frame.
    readonly struct Section
    {
        readonly double envelope, radial, depth, a, b, c, d, longitudeSin, longitudeCos;

        public Section(double angle, double twist)
        {
            (longitudeSin, longitudeCos) = SinCos(angle + 1.36);
            envelope = Sqrt(Max(0, Sin(angle * .5)));
            var (wave, curve) = SinCos(2 * angle + twist);
            var (sin, cos) = SinCos(1.15 * angle + .13 * wave + .6);
            double radius = envelope * (128 + 7 * Cos(angle - twist));
            double flatten = .34 + .16 * curve;
            radial = 226 + 10 * envelope * wave;
            depth = 14 * envelope * Cos(2 * angle - twist);
            a = radius * cos;
            c = radius * sin;
            b = -c * flatten;
            d = a * flatten;
        }

        [MethodImpl(MethodImplOptions.AggressiveInlining)]
        public Point Project(double u, double v, Point cursor, double influence)
        {
            double r = radial + a * u + b * v;
            double z = depth + c * u + d * v;
            double x = r * longitudeCos, y = r * longitudeSin * Ct - z * St;
            double perspective = 1400 / (1400 - r * longitudeSin * St - z * Ct);
            var point = Centre + new Vector(x * Cr - y * Sr, y * Cr + x * Sr) * perspective;
            if (influence <= .001) return point;
            var delta = cursor - point;
            double weight = Max(0, 1 - delta.LengthSquared / 40000);
            double pull = .72 * influence * envelope * weight * weight * perspective;
            return point + new Vector(delta.X - .45 * delta.Y, delta.Y + .45 * delta.X) * pull;
        }
    }

    sealed class Frame
    {
        readonly Section[] rings = new Section[Steps + 1];
        public readonly int[] Pixels = new int[Side * Side];
        public readonly Point[] SignalPath = new Point[Steps];
        public Point Tracer;

        // Source-over on paired channels. Pixel storage is premultiplied BGRA, input colours opaque.
        [MethodImpl(MethodImplOptions.AggressiveInlining)]
        void Blend(int x, int y, uint colour, double opacity)
        {
            if ((uint)x >= Side || (uint)y >= Side) return;
            const uint mask = 0x00ff00ff;
            uint a = (uint)Min(256, opacity * 256), b = 256 - a;
            ref int address = ref Pixels[y * Side + x];
            uint pixel = (uint)address;
            uint rb = ((colour & mask) * a + (pixel & mask) * b) >> 8;
            uint ga = ((colour >> 8) & mask) * a + ((pixel >> 8) & mask) * b;
            address = (int)((rb & mask) | (ga & ~mask));
        }

        // Traverse each pixel column once along the major axis, splitting coverage
        // across its two closest pixels. This bounds the work even for steep arcs.
        [MethodImpl(MethodImplOptions.AggressiveOptimization)]
        void Segment(Point start, Point end, uint colour, double opacity)
        {
            bool steep = Abs(end.Y - start.Y) > Abs(end.X - start.X);
            if (steep) { start = new(start.Y, start.X); end = new(end.Y, end.X); }
            if (start.X > end.X) (start, end) = (end, start);
            int first = (int)Ceiling(start.X);
            if (first >= end.X) return;
            double slope = (end.Y - start.Y) / (end.X - start.X);
            double ordinate = start.Y + (first - start.X) * slope;
            opacity *= Sqrt(1 + slope * slope);
            for (int x = first; x < end.X; ++x, ordinate += slope)
            {
                int y = (int)Floor(ordinate);
                double low = opacity * (ordinate - y);
                if (steep)
                {
                    Blend(y, x, colour, opacity - low);
                    Blend(y + 1, x, colour, low);
                }
                else
                {
                    Blend(x, y, colour, opacity - low);
                    Blend(x, y + 1, colour, low);
                }
            }
        }

        void Speck(Point p, double size)
        {
            double left = p.X - size * .5, top = p.Y - size * .5;
            for (int y = (int)Floor(top); y < top + size; y++)
                for (int x = (int)Floor(left); x < left + size; x++)
                {
                    double w = Min(left + size, x + 1) - Max(left, x);
                    double h = Min(top + size, y + 1) - Max(top, y);
                    Blend(x, y, Ink, .77 * w * h);
                }
        }

        [MethodImpl(MethodImplOptions.AggressiveOptimization)]
        public void Rasterize(double seconds, Point cursor, double influence)
        {
            Array.Clear(Pixels);
            double twist = .21 * seconds;
            for (int j = 0; j <= Steps; j++) rings[j] = new Section(Tau * j / Steps, twist);
            for (int i = 0; i < Threads; i++)
            {
                double angle = Tau * i / Threads;
                double spread = 1 + .35 * (Dust[i].Width - 1);
                var (sin, cos) = SinCos(angle + twist);
                double opacity = (.66 + .25 * Cos(angle)) * (i % 7 == 0 ? 1.5 : .85);
                var previousPoint = Pivot;
                for (int j = 1; j <= Steps; j++)
                {
                    var point = rings[j].Project(cos * spread, sin * spread, cursor, influence);
                    Segment(previousPoint, point, i % 3 == 0 ? Ink : Indigo, opacity);
                    previousPoint = point;
                }
            }
            var (st, ct) = SinCos(twist);
            foreach (var d in Dust)
            {
                double sample = (d.Offset + d.Speed * seconds) % Tau * Steps / Tau;
                int j = (int)sample;
                double x = d.U * ct - d.V * st;
                double y = d.V * ct + d.U * st;
                Point a = rings[j].Project(x, y, cursor, influence);
                Point b = rings[j + 1].Project(x, y, cursor, influence);
                Speck(a + (b - a) * (sample - j), d.Size);
            }

            var (v, u) = SinCos(.5 + twist);
            for (int j = 1; j <= Steps; ++j)
                SignalPath[j - 1] = rings[j].Project(.85 * u, .85 * v, cursor, influence);
            Tracer = new Section((seconds * .48 + 4.5) % Tau, twist).Project(.85 * u, .85 * v, cursor, influence);
        }
    }

    // Called with the bitmap locked. The retained dial and guide only need
    // recording when first shown or resized.
    void Upload()
    {
        try
        {
            Marshal.Copy(frame.Pixels, 0, image.BackBuffer, frame.Pixels.Length);
            image.AddDirtyRect(new Int32Rect(0, 0, Side, Side));
        }
        finally { image.Unlock(); }

        var line = new StreamGeometry();
        using (var path = line.Open())
        {
            path.BeginFigure(Pivot, false, false);
            path.PolyLineTo(frame.SignalPath, true, true);
        }
        line.Freeze();
        using var foreground = signalLayer.Open();
        foreground.DrawGeometry(null, Signal, line);
        foreground.DrawEllipse(Signal.Brush, null, frame.Tracer, 5.8, 5.8);
        initialized = true;
    }

    void Paint(DrawingContext context)
    {
        context.DrawEllipse(null, Rim, Centre, 319, 319);
        context.DrawGeometry(null, Ticks, Dial);
        context.DrawImage(image, new Rect(0, 0, Side, Side));
        context.DrawDrawing(signalLayer);
        context.DrawLine(Guide, Pivot, new Point(Pivot.X, .86 * Side));
        context.DrawEllipse(Signal.Brush, null, Pivot, 7, 7);
    }

    // Synchronous first still and offline preview capture.
    internal void Draw(DrawingContext context, double seconds)
    {
        frame.Rasterize(seconds, cursor, influence);
        image.Lock();
        Upload();
        Paint(context);
    }

    protected override void OnRender(DrawingContext context)
    {
        double scale = Min(ActualWidth, ActualHeight) / Side;
        if (scale <= 0) return;
        double dx = (ActualWidth - Side * scale) * .5, dy = (ActualHeight - Side * scale) * .5;
        context.PushTransform(new MatrixTransform(scale, 0, 0, scale, dx, dy));
        if (initialized) Paint(context);
        else Draw(context, 0);
        context.Pop();
    }
}
