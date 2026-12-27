using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using Pixelboard;
using Xunit;

public sealed class UpdaterTests : IDisposable
{
    private readonly byte[] program = Enumerable.Range(0, 200_000).Select(i => (byte)(i * 31)).ToArray();
    private readonly HttpListener server = new();
    private readonly Dictionary<string, byte[]> answers = [];
    private readonly string address;
    private readonly string folder = Directory.CreateTempSubdirectory().FullName;
    private readonly string good = "github_pat_" + new string('a', 82);
    private readonly string old = "github_pat_" + new string('b', 82);
    private readonly string other = "github_pat_" + new string('c', 82);
    private readonly List<string> storageKeys = [];
    private bool closed;
    private string Exe => Path.Combine(folder, "Pixelboard.exe");

    public UpdaterTests()
    {
        var probe = new TcpListener(IPAddress.Loopback, 0);
        probe.Start();
        address = $"http://127.0.0.1:{((IPEndPoint)probe.LocalEndpoint).Port}";
        probe.Stop();
        server.Prefixes.Add(address + "/");
        server.Start();
        _ = Serve();
    }

    public void Dispose()
    {
        server.Close();
        Directory.Delete(folder, true);
    }

    private async Task Serve()
    {
        while (true)
        {
            HttpListenerContext context;
            try { context = await server.GetContextAsync(); }
            catch (Exception) { return; } // the test is over
            var path = context.Request.Url!.AbsolutePath;
            var key = context.Request.Headers["Authorization"]?.Replace("Bearer ", "");
            if (path == "/storage" && key != null) storageKeys.Add(key);
            if (key == good) context.Response.AddHeader("GitHub-Authentication-Token-Expiration", "2099-01-31 12:00:00 UTC");
            // GitHub refuses unknown keys even for public repositories and hides private ones
            if (path != "/storage" && key == old) context.Response.StatusCode = 401;
            else if (path != "/storage" && closed && key != good) context.Response.StatusCode = 404;
            // it answers downloads with a redirect
            else if (path is "/download" or "/api") context.Response.Redirect(address + "/storage");
            else if (answers.TryGetValue(path, out var body)) context.Response.OutputStream.Write(body);
            else context.Response.StatusCode = 404;
            context.Response.Close();
        }
    }

    private async Task<Updater.Release?> Find(string installed, string? digest = null, Updater? updater = null)
    {
        digest ??= Convert.ToHexString(SHA256.HashData(program)).ToLowerInvariant();
        answers["/storage"] = program;
        answers["/latest"] = System.Text.Encoding.UTF8.GetBytes($$"""
            {"id":1,"tag_name":"v9.10","name":"x","body":"- Größer\r\n- Schneller","assets":[
            {"name":"Pixelboard.apk","size":5,"browser_download_url":"{{address}}/apk","digest":null},
            {"name":"Pixelboard.exe","url":"{{address}}/api","size":{{program.Length}},"browser_download_url":"{{address}}/download","digest":"sha256:{{digest}}"}]}
            """);
        return await (updater ?? new Updater(address + "/latest")).Find(installed);
    }

    private Updater With(string key) => new(address + "/latest") { Key = key };

    [Fact] public async Task PrivateReleasesNeedAKey()
    {
        closed = true;
        foreach (var (key, refusal) in new[]
        {
            ("", Refusal.NoKey), ("x\r\nX: y", Refusal.NoKey), (old, Refusal.UnknownKey), (other, Refusal.WrongRepository),
        })
            Assert.Equal(refusal, (await Assert.ThrowsAsync<NoAccessException>(() => Find("0.7.0", null, With(key)))).Refusal);
        var updater = With(good);
        var release = await Find("0.7.0", null, updater);
        Assert.Equal(address + "/api", release!.Url);
        Assert.Equal(new DateTime(2099, 1, 31), updater.Expires);
        await updater.Download(release, Updater.NewFile(Exe), new Progress<int>(), default);
        Assert.Equal(program, File.ReadAllBytes(Updater.NewFile(Exe)));
        Assert.Empty(storageKeys);
        Assert.Equal(new DateTime(2099, 1, 31), await With("").Test(good));
        await Assert.ThrowsAsync<NoAccessException>(() => With("").Test(other));
    }

    [Fact] public async Task OutdatedKeyDoesNoHarmWhilePublic()
    {
        var updater = With(old);
        Assert.Equal(address + "/download", (await Find("0.7.0", null, updater))!.Url);
        Assert.Null(updater.Expires);
    }

    private Task Download(Updater.Release release) =>
        new Updater(address).Download(release, Updater.NewFile(Exe), new Progress<int>(), default);

    [Fact] public void VersionsAreComparedAsNumbers()
    {
        foreach (var (a, b) in new[] { ("0.10", "0.9.0"), ("1.0", "0.99"), ("0.7.1", "0.7"), ("2", "1.9") })
        {
            Assert.True(Updater.IsNewer(a, b));
            Assert.False(Updater.IsNewer(b, a));
        }
        Assert.False(Updater.IsNewer("0.7", "0.7.0"));
        Assert.False(Updater.IsNewer("beta", "0.7.0"));
        Assert.False(Updater.IsNewer("", "0.7.0"));
    }

    [Fact] public async Task FindsOnlyNewReleasesWithAFile()
    {
        await Assert.ThrowsAnyAsync<Exception>(() => new Updater(address + "/latest").Find("0.7.0")); // no release yet
        var release = await Find("0.7.0");
        Assert.Equal(("9.10", "- Größer\r\n- Schneller"), (release!.Version, release.Notes));
        Assert.Null(await Find("9.10.0"));
        answers["/empty"] = """{"tag_name":"v9","body":null,"assets":[]}"""u8.ToArray();
        Assert.Null(await new Updater(address + "/empty").Find("0.7.0"));
    }

    [Fact] public async Task DownloadsAndReplacesTheProgram()
    {
        File.WriteAllText(Exe, "0.7");
        File.WriteAllText(Exe + ".old", "0.6");
        await Download((await Find("0.7.0"))!);
        Assert.Equal("0.7", File.ReadAllText(Exe));
        Updater.Replace(Exe);
        Assert.Equal(program, File.ReadAllBytes(Exe));
        Assert.Equal("0.7", File.ReadAllText(Exe + ".old"));
        await Updater.CleanUp(Exe);
        Assert.Equal([Exe], Directory.GetFiles(folder));
    }

    [Fact] public async Task IncompleteOrChangedDownloadsAreRefused()
    {
        File.WriteAllText(Exe, "0.7");
        await Assert.ThrowsAsync<IOException>(async () => await Download((await Find("0.7.0", "00"))!));
        await Assert.ThrowsAsync<IOException>(() =>
            Download(new Updater.Release("9", "", address + "/storage", program.Length + 1, null)));
        await Assert.ThrowsAnyAsync<Exception>(() => Download(new Updater.Release("9", "", address + "/gone", 1, null)));
        Assert.Equal([Exe], Directory.GetFiles(folder));
        Assert.ThrowsAny<IOException>(() => Updater.Replace(Exe)); // no new file, so the old program stays
        Assert.Equal("0.7", File.ReadAllText(Exe));
    }
}
