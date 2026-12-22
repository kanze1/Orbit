using System;
using System.IO;
using System.Net.Http;
using System.Security.Cryptography;
using System.Threading.Tasks;

namespace Orbit.Engine;

/// <summary>Fetch unmodified optional components only after the install prompt.</summary>
internal sealed record UpstreamPackage(string Url, int Bytes, string Digest)
{
    internal static readonly UpstreamPackage Apollo = new(
        "https://github.com/ClassicOldSong/Apollo/releases/download/v0.4.6/Apollo-0.4.6.exe",
        17529901, ApolloSetup.Digest);
    internal static readonly UpstreamPackage EasyTier = new(
        "https://github.com/EasyTier/EasyTier/releases/download/v2.6.4/easytier-windows-x86_64-v2.6.4.zip",
        32657720, "27AF91E270E554709B048BD32327FEFD2DFCE5062AE1E8701AF7550C6F525F84");

    internal void Verify(ReadOnlySpan<byte> image)
    {
        if (image.Length != Bytes || Convert.ToHexString(SHA256.HashData(image)) != Digest)
            throw new InvalidDataException("上游组件大小或 SHA-256 不匹配，已停止安装。");
    }

    internal async Task<byte[]> Download()
    {
        using var client = new HttpClient(new HttpClientHandler { UseCookies = false })
        {
            Timeout = TimeSpan.FromMinutes(5),
            MaxResponseContentBufferSize = Bytes
        };
        try
        {
            byte[] image = await client.GetByteArrayAsync(Url);
            Verify(image);
            return image;
        }
        catch (Exception error) when (error is HttpRequestException or TaskCanceledException)
        {
            throw new IOException($"无法从 GitHub 下载组件，请检查网络。下载地址为 {Url}", error);
        }
    }

    // Stage within the administrator-owned directory, keeping incomplete files
    // out of the paths later used by the elevated component installers.
    internal static void CreateFile(string path, ReadOnlySpan<byte> bytes)
    {
        var staging = path + "." + Guid.NewGuid().ToString("N");
        var destination = new FileStream(staging, FileMode.CreateNew, FileAccess.Write, FileShare.None);
        try
        {
            using (destination) destination.Write(bytes);
            File.Move(staging, path);
        }
        finally { File.Delete(staging); }
    }
}
