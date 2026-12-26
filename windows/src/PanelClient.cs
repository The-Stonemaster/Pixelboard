using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Threading;

namespace Pixelboard;

/// <summary>A link to a panel. All calls block and throw an <see cref="IOException"/> if the link fails.</summary>
public interface ILink
{
    void Connect();

    /// <summary>Writes data, split into packets if needed.</summary>
    void Write(byte[] data);

    /// <summary>Next message of the panel, or null after the timeout.</summary>
    byte[]? Receive(int timeoutMs);

    void ClearReceived();

    /// <summary>Ends the connection and wakes up whoever waits for it. Works from every thread.</summary>
    void Close();
}

/// <summary>Talks to the panel over a link. Not thread safe, use it from one thread.</summary>
public sealed class PanelClient(ILink link, Action<string>? log = null, int uploadTimeoutMs = 5000, int retryDelayMs = 700)
{
    public enum SendResult { Uploaded, PixelByPixel }

    /// <summary>Unknown at first, an earlier connection may have left the panel in it.</summary>
    private bool? drawingMode;
    private bool uploadsWork = true;

    public Protocol.DeviceInfo? ReadDeviceInfo()
    {
        link.ClearReceived();
        link.Write(Protocol.SetTime(DateTime.Now));
        return Await(1500, Protocol.ParseDeviceInfo);
    }

    public void SetBrightness(int percent) => Command(Protocol.Brightness(percent));

    public void SetScreen(bool on) => Command(Protocol.Screen(on));

    /// <summary>
    /// Shows a whole picture. With <paramref name="live"/> the panel stays in the drawing mode, so that
    /// <see cref="SetPixels"/> can follow. Panels that do not take uploads get every pixel as a command instead.
    /// </summary>
    public SendResult Show(int[] pixels, bool live)
    {
        if (uploadsWork)
        {
            SetDrawingMode(live);
            var rgb = Protocol.Rgb(pixels);
            if (Upload(live ? Protocol.Drawing(rgb) : Protocol.Picture(rgb))) return SendResult.Uploaded;
            log?.Invoke("Upload nicht bestätigt, sende ab jetzt Pixel für Pixel");
            uploadsWork = false;
        }
        SetPixels(pixels.Select((color, index) => new KeyValuePair<int, int>(index, color)));
        return SendResult.PixelByPixel;
    }

    /// <summary>Plays a GIF file. The panel may need a moment after another mode, so it gets more than one try.</summary>
    public void Play(byte[] gif)
    {
        SetDrawingMode(false);
        for (var attempt = 1; attempt <= 3; attempt++)
        {
            if (attempt > 1) Thread.Sleep(retryDelayMs);
            if (Upload(Protocol.Animation(gif))) return;
            log?.Invoke($"Animation nicht angenommen, Versuch {attempt}");
        }
        throw new IOException("Animation abgelehnt");
    }

    /// <summary>Paints some pixels, index to 0xRRGGBB.</summary>
    public void SetPixels(IEnumerable<KeyValuePair<int, int>> pixels)
    {
        SetDrawingMode(true);
        foreach (var command in Protocol.SetPixels(pixels)) link.Write(command);
    }

    private void SetDrawingMode(bool on)
    {
        if (drawingMode == on) return;
        link.Write(Protocol.DrawingMode(on));
        drawingMode = on;
    }

    private bool Upload(List<byte[]> chunks)
    {
        foreach (var chunk in chunks)
        {
            link.ClearReceived();
            link.Write(chunk);
            switch (Await(uploadTimeoutMs, n => Protocol.ParseUploadStatus(chunk, n)))
            {
                case Protocol.UploadStatus.Next: continue;
                case Protocol.UploadStatus.Finished: return true;
                default: return false;
            }
        }
        return true;
    }

    /// <summary>Sends a command and waits shortly for its answer, which only matters for the log.</summary>
    private void Command(byte[] data)
    {
        link.ClearReceived();
        link.Write(data);
        var status = Await<int?>(1000, n => n.Length >= 5 && n[2] == data[2] && n[3] == data[3] ? n[4] : null);
        if (status != 1) log?.Invoke($"Befehl {Protocol.Hex(data)}: {(status == null ? "keine Antwort" : $"Status {status}")}");
    }

    private T? Await<T>(int timeoutMs, Func<byte[], T?> parse)
    {
        var clock = Stopwatch.StartNew();
        while (true)
        {
            var left = timeoutMs - (int)clock.ElapsedMilliseconds;
            if (left <= 0 || link.Receive(left) is not { } message) return default;
            if (parse(message) is { } result) return result;
        }
    }
}
