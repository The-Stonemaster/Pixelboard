using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Runtime.Serialization;
using System.Runtime.Serialization.Json;
using System.Security.Cryptography;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace Pixelboard;

/// <summary>Why GitHub does not show the releases.</summary>
public enum Refusal { NoKey, UnknownKey, WrongRepository }

public sealed class NoAccessException(Refusal refusal) : IOException($"kein Zugriff auf die Releases ({refusal})")
{
    public Refusal Refusal { get; } = refusal;
}

/// <summary>
/// Looks for new versions among the releases on GitHub, downloads them and replaces the program file.
/// While the repository is private, GitHub answers only with a <see cref="Key"/> that may read it.
/// </summary>
public sealed class Updater(string address = Updater.Latest)
{
    public const string Latest = "https://api.github.com/repos/The-Stonemaster/Pixelboard/releases/latest";
    private const string FileName = "Pixelboard.exe";
    private const string Json = "application/vnd.github+json";

    /// <summary>Empty without a key.</summary>
    public string Key { get; set; } = "";

    /// <summary>Last day of the key that the last search used, null if it worked without one.</summary>
    public DateTime? Expires { get; private set; }

    private string used = "";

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
        [DataMember(Name = "url")] public string? ApiUrl { get; set; }
        [DataMember(Name = "size")] public long Size { get; set; }
        [DataMember(Name = "digest")] public string? Digest { get; set; }
    }

    private readonly HttpClient http = CreateClient();

    private static HttpClient CreateClient()
    {
        var client = new HttpClient(new HttpClientHandler { AllowAutoRedirect = false }) { Timeout = TimeSpan.FromSeconds(30) };
        client.DefaultRequestHeaders.UserAgent.ParseAdd("Pixelboard"); // GitHub refuses requests without a name
        return client;
    }

    /// <summary>The latest release if it is newer than <paramref name="installed"/> and has a file for Windows.</summary>
    public async Task<Release?> Find(string installed)
    {
        using var response = await AskForLatest().ConfigureAwait(false);
        using var stream = await response.Content.ReadAsStreamAsync().ConfigureAwait(false);
        var data = (ReleaseData?)new DataContractJsonSerializer(typeof(ReleaseData)).ReadObject(stream);
        var file = data?.Assets?.FirstOrDefault(a => a.Name == FileName);
        // the files of a private repository are only at the address of the API
        var url = used.Length > 0 ? file?.ApiUrl : file?.Url;
        if (data?.Tag == null || file == null || url == null) return null;
        var version = data.Tag.TrimStart('v');
        if (!IsNewer(version, installed)) return null;
        const string prefix = "sha256:";
        var sum = file.Digest?.StartsWith(prefix, StringComparison.Ordinal) == true ? file.Digest.Substring(prefix.Length) : null;
        return new Release(version, (data.Body ?? "").Trim(), url, file.Size, sum);
    }

    /// <summary>Asks GitHub whether a key opens the releases. Returns its last day, if GitHub names one.</summary>
    public async Task<DateTime?> Test(string key)
    {
        if (!IsKey(key)) throw new NoAccessException(Refusal.UnknownKey);
        using var response = await Get(address, key, Json, default).ConfigureAwait(false);
        return Expiry(response);
    }

    /// <summary>An outdated key does no harm while the repository is public, so the search goes on without it.</summary>
    private async Task<HttpResponseMessage> AskForLatest()
    {
        Expires = null;
        used = "";
        NoAccessException? refused = null;
        if (IsKey(Key))
        {
            try
            {
                var response = await Get(address, Key, Json, default).ConfigureAwait(false);
                used = Key;
                Expires = Expiry(response);
                return response;
            }
            catch (NoAccessException e)
            {
                refused = e;
            }
        }
        try
        {
            return await Get(address, "", Json, default).ConfigureAwait(false);
        }
        catch (NoAccessException) when (refused != null)
        {
            throw refused;
        }
    }

    private static bool IsKey(string key) => Regex.IsMatch(key, @"\A[A-Za-z0-9_]{20,255}\z");

    /// <summary>For example "2027-12-27 02:39:00 UTC".</summary>
    private static DateTime? Expiry(HttpResponseMessage response) =>
        response.Headers.TryGetValues("GitHub-Authentication-Token-Expiration", out var values)
        && DateTime.TryParseExact(values.First().Split(' ')[0], "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var day)
            ? day : null;

    /// <summary>Follows redirects itself, because the key must not reach the server that stores the files.</summary>
    private async Task<HttpResponseMessage> Get(string url, string key, string accept, CancellationToken cancel)
    {
        var target = new Uri(url);
        var secret = key;
        for (var hop = 0; hop < 5; hop++)
        {
            using var request = new HttpRequestMessage(HttpMethod.Get, target);
            request.Headers.Accept.ParseAdd(accept);
            if (secret.Length > 0) request.Headers.Authorization = new AuthenticationHeaderValue("Bearer", secret);
            var response = await http.SendAsync(request, HttpCompletionOption.ResponseHeadersRead, cancel).ConfigureAwait(false);
            if (response.StatusCode == HttpStatusCode.OK) return response;
            using (response)
            {
                var code = (int)response.StatusCode;
                if (code is 301 or 302 or 303 or 307 or 308 && response.Headers.Location is { } location)
                {
                    var next = new Uri(target, location);
                    if (target.Scheme == Uri.UriSchemeHttps && next.Scheme != Uri.UriSchemeHttps) throw new IOException("Unsichere Weiterleitung");
                    target = next;
                    secret = "";
                    continue;
                }
                if (code == 403 && response.Headers.TryGetValues("X-RateLimit-Remaining", out var left) && left.First() == "0")
                    throw new IOException("Zu viele Anfragen an GitHub");
                if (code == 401) throw new NoAccessException(Refusal.UnknownKey);
                if (code is 403 or 404) throw new NoAccessException(key.Length == 0 ? Refusal.NoKey : Refusal.WrongRepository);
                throw new IOException($"Antwort {code}");
            }
        }
        throw new IOException("Zu viele Weiterleitungen");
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
            using var response = await Get(release.Url, used, "application/octet-stream", cancel).ConfigureAwait(false);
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
