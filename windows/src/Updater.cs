using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net.Http;
using System.Runtime.Serialization;
using System.Runtime.Serialization.Json;
using System.Security.Cryptography;
using System.Threading;
using System.Threading.Tasks;

namespace Pixelboard;

/// <summary>Looks for new versions among the releases on GitHub, downloads them and replaces the program file.</summary>
public sealed class Updater(string address = Updater.Latest)
{
    public const string Latest = "https://api.github.com/repos/The-Stonemaster/Pixelboard/releases/latest";
    private const string FileName = "Pixelboard.exe";

    public sealed class Release(string version, string notes, string url, long size, string? sha256)
    {
        public string Version { get; } = version;
        public string Notes { get; } = notes;
        public string Url { get; } = url;
        public long Size { get; } = size;
        public string? Sha256 { get; } = sha256;
    }

    // the fields of GitHub that matter
    [DataContract]
    private sealed class ReleaseData
    {
        [DataMember(Name = "tag_name")] public string? Tag { get; set; }
        [DataMember(Name = "body")] public string? Body { get; set; }
        [DataMember(Name = "assets")] public List<AssetData>? Assets { get; set; }
    }

    [DataContract]
    private sealed class AssetData
    {
        [DataMember(Name = "name")] public string? Name { get; set; }
        [DataMember(Name = "browser_download_url")] public string? Url { get; set; }
        [DataMember(Name = "size")] public long Size { get; set; }
        [DataMember(Name = "digest")] public string? Digest { get; set; }
    }

    private readonly HttpClient http = CreateClient();

    private static HttpClient CreateClient()
    {
        var client = new HttpClient { Timeout = TimeSpan.FromSeconds(30) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("Pixelboard"); // GitHub refuses requests without a name
        return client;
    }

    /// <summary>The latest release if it is newer than <paramref name="installed"/> and has a file for Windows.</summary>
    public async Task<Release?> Find(string installed)
    {
        using var stream = await http.GetStreamAsync(address).ConfigureAwait(false);
        var data = (ReleaseData?)new DataContractJsonSerializer(typeof(ReleaseData)).ReadObject(stream);
        var file = data?.Assets?.FirstOrDefault(a => a.Name == FileName);
        if (data?.Tag == null || file?.Url == null) return null;
        var version = data.Tag.TrimStart('v');
        if (!IsNewer(version, installed)) return null;
        const string prefix = "sha256:";
        var sum = file.Digest?.StartsWith(prefix, StringComparison.Ordinal) == true ? file.Digest.Substring(prefix.Length) : null;
        return new Release(version, (data.Body ?? "").Trim(), file.Url, file.Size, sum);
    }

    public static bool IsNewer(string version, string than)
    {
        if (Numbers(version) is not { } a || Numbers(than) is not { } b) return false;
        for (var i = 0; i < Math.Max(a.Count, b.Count); i++)
        {
            var difference = a.ElementAtOrDefault(i) - b.ElementAtOrDefault(i);
            if (difference != 0) return difference > 0;
        }
        return false;
    }

    private static List<int>? Numbers(string version)
    {
        var numbers = new List<int>();
        foreach (var part in version.Split('.'))
        {
            if (!int.TryParse(part, out var number)) return null;
            numbers.Add(number);
        }
        return numbers;
    }

    /// <summary>Writes the new program to <paramref name="target"/>. Nothing stays there if the download fails.</summary>
    public async Task Download(Release release, string target, IProgress<int> progress, CancellationToken cancel)
    {
        try
        {
            using var response = await http.GetAsync(release.Url, HttpCompletionOption.ResponseHeadersRead, cancel).ConfigureAwait(false);
            response.EnsureSuccessStatusCode();
            using var hash = SHA256.Create();
            long done = 0;
            using (var input = await response.Content.ReadAsStreamAsync().ConfigureAwait(false))
            using (var output = new FileStream(target, FileMode.Create, FileAccess.Write))
            using (cancel.Register(response.Dispose)) // a stalled connection ignores the token
            {
                var buffer = new byte[32 * 1024];
                int count;
                while ((count = await input.ReadAsync(buffer, 0, buffer.Length, cancel).ConfigureAwait(false)) > 0)
                {
                    output.Write(buffer, 0, count);
                    hash.TransformBlock(buffer, 0, count, null, 0);
                    done += count;
                    progress.Report((int)Math.Min(100, done * 100 / Math.Max(1, release.Size)));
                }
            }
            hash.TransformFinalBlock([], 0, 0);
            var sum = string.Concat(hash.Hash!.Select(b => b.ToString("x2")));
            if (done != release.Size) throw new IOException($"Download unvollständig: {done} von {release.Size} Bytes");
            if (release.Sha256 != null && release.Sha256 != sum) throw new IOException("Download beschädigt");
        }
        catch
        {
            TryDelete(target);
            throw;
        }
    }

    public static string NewFile(string program) => program + ".new";

    private static string OldFile(string program) => program + ".old";

    /// <summary>Windows does not let a running program be overwritten, but it can be renamed.</summary>
    public static void Replace(string program)
    {
        var old = OldFile(program);
        File.Delete(old);
        File.Move(program, old);
        try
        {
            File.Move(NewFile(program), program);
        }
        catch
        {
            File.Move(old, program);
            throw;
        }
    }

    /// <summary>Removes the previous program. It may still be closing, so this waits a little.</summary>
    public static async Task CleanUp(string program)
    {
        for (var attempt = 0; attempt < 20 && !TryDelete(OldFile(program)); attempt++) await Task.Delay(500).ConfigureAwait(false);
    }

    private static bool TryDelete(string file)
    {
        try
        {
            File.Delete(file);
            return true;
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return false;
        }
    }
}
