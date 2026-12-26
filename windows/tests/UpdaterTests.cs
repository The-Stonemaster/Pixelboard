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
            // GitHub answers downloads with a redirect
            if (path == "/download") context.Response.Redirect(address + "/storage");
            else if (answers.TryGetValue(path, out var body)) context.Response.OutputStream.Write(body);
            else context.Response.StatusCode = 404;
            context.Response.Close();
        }
    }

    private async Task<Updater.Release?> Find(string installed, string? digest = null)
    {
        digest ??= Convert.ToHexString(SHA256.HashData(program)).ToLowerInvariant();
        answers["/storage"] = program;
        answers["/latest"] = System.Text.Encoding.UTF8.GetBytes($$"""
            {"id":1,"tag_name":"v9.10","name":"x","body":"- Größer\r\n- Schneller","assets":[
            {"name":"Pixelboard.apk","size":5,"browser_download_url":"{{address}}/apk","digest":null},
            {"name":"Pixelboard.exe","size":{{program.Length}},"browser_download_url":"{{address}}/download","digest":"sha256:{{digest}}"}]}
            """);
        return await new Updater(address + "/latest").Find(installed);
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
