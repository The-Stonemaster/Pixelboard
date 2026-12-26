using System.Collections.Concurrent;
using Pixelboard;
using Xunit;

/// <summary>Expected bytes are written down from the published protocol descriptions, not produced by the app code.</summary>
public class ProtocolTests
{
    private static byte[] B(string hex) => hex.Split(' ').Select(h => Convert.ToByte(h, 16)).ToArray();
    private static KeyValuePair<int, int> P(int index, int color) => new(index, color);

    [Fact] public void Commands()
    {
        Assert.Equal(B("05 00 04 80 32"), Protocol.Brightness(50));
        Assert.Equal(B("05 00 04 80 05"), Protocol.Brightness(0));
        Assert.Equal(B("05 00 07 01 01"), Protocol.Screen(true));
        Assert.Equal(B("05 00 04 01 01"), Protocol.DrawingMode(true));
        // Thursday is day 4, Sunday day 7
        Assert.Equal(B("0b 00 01 80 1a 0c 18 04 15 1e 05"), Protocol.SetTime(new DateTime(2026, 12, 24, 21, 30, 5)));
        Assert.Equal(7, Protocol.SetTime(new DateTime(2026, 12, 27))[7]);
    }

    [Fact] public void PixelsAreGroupedByColor()
    {
        var commands = Protocol.SetPixels([P(1, 0xFF6A00), P(0, 0x0000FF), P(255, 0xFF6A00)]);
        Assert.Equal([B("0c 00 05 01 00 ff 6a 00 01 00 0f 0f"), B("0a 00 05 01 00 00 00 ff 00 00")], commands);
    }

    [Fact] public void ManyPixelsAreSplit() =>
        Assert.Equal([208, 208, 120], Protocol.SetPixels(Enumerable.Range(0, 256).Select(i => P(i, 0))).Select(c => c.Length));

    [Fact] public void UploadHeaders()
    {
        // 0xCBF43926 is the published CRC32 of "123456789"
        var data = "123456789"u8.ToArray();
        Assert.Equal([.. B("19 00 02 00 00 09 00 00 00 26 39 f4 cb 05 00 0d"), .. data], Protocol.Picture(data).Single());
        Assert.Equal([.. B("12 00 00 00 00 09 00 00 00"), .. data], Protocol.Drawing(data).Single());
    }

    [Fact] public void LongUploadsAreSplit()
    {
        var parts = Protocol.Picture(new byte[5000]);
        Assert.Equal([4112, 920], parts.Select(p => p.Length));
        Assert.Equal([0, 2], parts.Select(p => (int)p[4]));
    }

    [Fact] public void Answers()
    {
        var picture = Protocol.Picture(new byte[768])[0];
        var drawing = Protocol.Drawing(new byte[768])[0];
        Assert.Equal(Protocol.UploadStatus.Finished, Protocol.ParseUploadStatus(picture, B("05 00 02 00 03")));
        Assert.Equal(Protocol.UploadStatus.Rejected, Protocol.ParseUploadStatus(picture, B("05 00 02 00 00")));
        Assert.Equal(Protocol.UploadStatus.Finished, Protocol.ParseUploadStatus(drawing, B("05 00 00 00 01")));
        Assert.Null(Protocol.ParseUploadStatus(picture, B("05 00 04 80 01")));
        // the example of a 64x64 panel, and the same with the type of a 16x16
        var info = Protocol.ParseDeviceInfo(B("09 00 01 80 05 09 01 04 00"))!;
        Assert.Equal(("5.09", 4, false), (info.Firmware, info.ScreenType, info.Locked));
        Assert.True(Protocol.ParseDeviceInfo(B("09 00 01 80 05 09 01 01 00"))!.Is16x16);
    }
}

public class PanelClientTests
{
    private readonly int[] picture = Enumerable.Range(0, 256).Select(i => (i * 65_537 + 1234) & 0xFFFFFF).ToArray();

    [Fact] public void DeviceInfo() => Assert.True(new PanelClient(new FakePanel()).ReadDeviceInfo()!.Is16x16);

    [Fact] public void LiveDrawingAndBack()
    {
        var panel = new FakePanel();
        var client = new PanelClient(panel);
        Assert.Equal(PanelClient.SendResult.Uploaded, client.Show(picture, false));
        Assert.Equal(picture, panel.Screen);
        client.Show(picture, true);
        client.SetPixels([new(17, 0xFF0000), new(255, 0x00FF00)]);
        Assert.Equal([0xFF0000, picture[18], 0x00FF00], new[] { 17, 18, 255 }.Select(i => panel.Screen[i]));
        client.Show(picture, false);
        Assert.Equal(picture, panel.Screen);
    }

    [Fact] public void AnimationInSeveralParts()
    {
        var panel = new FakePanel { Rejections = 1 };
        var gif = Enumerable.Range(0, 9000).Select(i => (byte)i).ToArray();
        new PanelClient(panel, retryDelayMs: 0).Play(gif);
        Assert.Equal(gif, panel.Gif);
    }

    [Fact] public void RejectedAnimationIsAnError() => Assert.Throws<IOException>(() =>
        new PanelClient(new FakePanel { Rejections = 9 }, retryDelayMs: 0).Play(new byte[10]));

    [Fact] public void FallsBackToPixels()
    {
        var panel = new FakePanel { TakesUploads = false };
        Assert.Equal(PanelClient.SendResult.PixelByPixel, new PanelClient(panel).Show(picture, false));
        Assert.Equal(picture, panel.Screen);
    }
}

public class PanelTests
{
    /// <summary>Stands in for the user interface thread: runs posted work when the test asks for it.</summary>
    private sealed class Loop : SynchronizationContext
    {
        private readonly BlockingCollection<Action> posted = [];
        public override void Post(SendOrPostCallback d, object? state) => posted.Add(() => d(state));
        public void Until(Func<bool> done)
        {
            while (!done())
            {
                Assert.True(posted.TryTake(out var next, 5000), "nothing happened");
                next!();
            }
        }
    }

    private readonly Loop loop = new();
    private readonly Panel panel;
    private readonly List<Panel.Notice> notices = [];

    public PanelTests()
    {
        var before = SynchronizationContext.Current;
        SynchronizationContext.SetSynchronizationContext(loop);
        panel = new Panel();
        SynchronizationContext.SetSynchronizationContext(before);
        panel.Noticed += notices.Add;
    }

    [Fact] public void ConnectsAfterAFailureAndSends()
    {
        var fake = new FakePanel { FailedConnects = 1 };
        panel.Connect("IDM-TEST", _ => fake);
        Assert.Equal(Panel.Status.Connecting, panel.State);
        loop.Until(() => panel.State == Panel.Status.Connected);
        List<(IReadOnlyList<int[]> Frames, int Ms)> displayed = [];
        panel.Displayed += (frames, ms) => displayed.Add((frames, ms));
        panel.Show(Enumerable.Repeat(0x123456, 256).ToArray(), live: true, silent: true);
        for (var i = 0; i < 100; i++) panel.SetPixels([i], 0xFF0000 + i);
        panel.Play([new int[256], Enumerable.Repeat(1, 256).ToArray()], 100);
        loop.Until(() => notices.Count > 0);
        Assert.Equal([Panel.Notice.Sent], notices);
        Assert.All(displayed[0].Frames.Single(), c => Assert.Equal(0x123456, c));
        Assert.Equal((2, 100), (displayed[^1].Frames.Count, displayed[^1].Ms));
        Assert.StartsWith("GIF89a", System.Text.Encoding.ASCII.GetString(fake.Gif));
        Assert.Contains("nicht erreichbar", panel.LogText());
    }

    [Fact] public void GivesUpAfterThreeFailures()
    {
        panel.Connect("IDM-TEST", _ => new FakePanel { FailedConnects = 1 });
        loop.Until(() => notices.Count > 0);
        Assert.Equal([Panel.Notice.ConnectFailed], notices);
        Assert.Equal(Panel.Status.Disconnected, panel.State);
    }

    [Fact] public void LostConnection()
    {
        Action lost = () => { };
        var fake = new FakePanel();
        panel.Connect("IDM-TEST", onLost => { lost = onLost; return fake; });
        loop.Until(() => panel.State == Panel.Status.Connected);
        lost();
        loop.Until(() => notices.Count > 0);
        Assert.Equal([Panel.Notice.Lost], notices);
        Assert.Equal(Panel.Status.Disconnected, panel.State);
        Assert.True(fake.Closed);
    }
}

public class DrawingTests
{
    private const int Opaque = unchecked((int)0xFF000000);

    [Fact] public void PixelArtStaysExact()
    {
        var art = Enumerable.Range(0, 256).Select(i => (i * 77_777) & 0xFFFFFF).ToArray();
        Assert.Equal(art, Drawing.Scale(art.Select(c => c | Opaque).ToArray(), 16, 16, true));
        var big = Enumerable.Range(0, 48 * 48).Select(i => art[i / 48 / 3 * 16 + i % 48 / 3] | Opaque).ToArray();
        Assert.Equal(art, Drawing.Scale(big, 48, 48, true));
    }

    [Fact] public void CropAndFit()
    {
        var wide = Enumerable.Repeat(-1, 64 * 32).ToArray();
        Assert.All(Drawing.Scale(wide, 64, 32, true), c => Assert.Equal(0xFFFFFF, c));
        var fit = Drawing.Scale(wide, 64, 32, false);
        Assert.Equal(128, fit.Count(c => c == 0xFFFFFF));
        Assert.Equal(0, fit[0]);
    }

    [Fact] public void TransparentIsBlack() =>
        Assert.All(Drawing.Scale(Enumerable.Repeat(0xFFFFFF, 256).ToArray(), 16, 16, true), c => Assert.Equal(0, c));

    [Fact] public void LineHasNoGaps()
    {
        var line = Drawing.Line(0, 16 * 5 + 15);
        Assert.Equal((16, 0, 95), (line.Count, line[0], line[^1]));
    }

    [Fact] public void FillStopsAtBordersAndUndoes()
    {
        var d = new Drawing();
        for (var y = 0; y < 16; y++) d.Pixels[y * 16 + 8] = 1;
        d.Remember();
        Assert.Equal(128, d.Fill(0, 5).Count);
        Assert.Equal(0, d.Pixels[9]);
        d.Undo();
        Assert.Equal(0, d.Pixels[0]);
    }

    [Fact] public void SaveAndRestore()
    {
        var d = new Drawing();
        d.Pixels[3] = 0x00FF01;
        var copy = new Drawing();
        copy.Restore(d.Serialize());
        Assert.Equal(d.Pixels, copy.Pixels);
    }
}
