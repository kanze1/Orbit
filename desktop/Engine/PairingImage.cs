using System;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using QRCoder;

namespace Orbit.Engine;

internal static class PairingImage
{
    // Render once at the destination DPI. Stretching a pre-rendered PNG can
    // introduce alternating module widths even with nearest-neighbor sampling.
    internal static BitmapSource Render(string uri, double scale)
    {
        const int sideDip = 280;
        int pixels = checked((int)Math.Round(sideDip * scale));
        using var data = QRCodeGenerator.GenerateQrCode(uri, QRCodeGenerator.ECCLevel.M);
        var rows = data.ModuleMatrix;
        int cell = pixels / rows.Count;
        if (cell < 1) throw new ApolloException("当前屏幕无法完整显示配对码。");
        // ModuleMatrix already includes the standard four-module quiet zone.
        int inset = (pixels - rows.Count * cell) / 2;
        byte[] raster = new byte[checked(pixels * pixels)];
        Array.Fill(raster, byte.MaxValue);
        for (int y = 0; y < rows.Count; y++)
        {
            int first = (inset + y * cell) * pixels + inset;
            for (int x = 0; x < rows.Count; x++)
                if (rows[y][x]) raster.AsSpan(first + x * cell, cell).Clear();
            for (int i = 1; i < cell; i++)
                Array.Copy(raster, first, raster, first + i * pixels, rows.Count * cell);
        }
        var image = BitmapSource.Create(pixels, pixels, 96 * scale, 96 * scale, PixelFormats.Gray8, null, raster, pixels);
        image.Freeze();
        return image;
    }
}
