using System;
using System.Diagnostics;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Orbit;

static class Preview
{
    public static void Record(FrameworkElement tree, Trajectory art)
    {
        const int width = 1500, height = 990;
        const double scale = 1.5;
        art.Opacity = 0;
        tree.UpdateLayout();
        var page = new RenderTargetBitmap(width, height, 96 * scale, 96 * scale, PixelFormats.Pbgra32);
        page.Render(tree);
        page.Freeze();
        art.Opacity = 1;
        var offset = art.TranslatePoint(new Point(), tree);
        double side = Math.Min(art.ActualWidth, art.ActualHeight);
        var placement = new MatrixTransform(side / 800, 0, 0, side / 800, offset.X + (art.ActualWidth - side) / 2, offset.Y + (art.ActualHeight - side) / 2);
        var ffmpeg = new ProcessStartInfo("ffmpeg.exe",
            "-y -loglevel error -f rawvideo -pixel_format bgra -video_size 1500x990 -framerate 30 -i - -an -c:v libx264 -pix_fmt yuv420p -crf 15 -preset veryfast -movflags +faststart dist/Orbit-Motion.mp4")
        { UseShellExecute = false, RedirectStandardInput = true, CreateNoWindow = true };
        using var process = Process.Start(ffmpeg);
        var pixels = new byte[width * height * 4];
        var frame = new RenderTargetBitmap(width, height, 96 * scale, 96 * scale, PixelFormats.Pbgra32);
        var visual = new DrawingVisual();
        using (var pipe = process.StandardInput.BaseStream)
        {
            for (int i = 0; i < 270; i++)
            {
                using (var dc = visual.RenderOpen())
                {
                    dc.DrawImage(page, new Rect(0, 0, tree.ActualWidth, tree.ActualHeight));
                    dc.PushTransform(placement);
                    art.Draw(dc, i / 30.0);
                    dc.Pop();
                }
                frame.Render(visual);
                frame.CopyPixels(pixels, width * 4, 0);
                pipe.Write(pixels);
            }
        }
        process.WaitForExit();
        if (process.ExitCode != 0) throw new InvalidOperationException("FFmpeg failed.");
    }
}
