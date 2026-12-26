using System;
using System.Collections.Generic;
using System.Globalization;
using System.Linq;

namespace Pixelboard;

/// <summary>The 16x16 picture with its undo history. Colors are 0xRRGGBB.</summary>
public sealed class Drawing
{
    private const int Size = Protocol.Size;

    public int[] Pixels { get; } = new int[Protocol.Pixels];
    private readonly List<int[]> history = [];

    public bool CanUndo => history.Count > 0;

    /// <summary>Call before a change that the user can undo as one step.</summary>
    public void Remember()
    {
        if (history.Count > 0 && history[history.Count - 1].SequenceEqual(Pixels)) return;
        history.Add((int[])Pixels.Clone());
        if (history.Count > 50) history.RemoveAt(0);
    }

    public void Undo()
    {
        while (history.Count > 0)
        {
            var previous = history[history.Count - 1];
            history.RemoveAt(history.Count - 1);
            if (previous.SequenceEqual(Pixels)) continue;
            Replace(previous);
            return;
        }
    }

    public void Replace(int[] pixels) => pixels.CopyTo(Pixels, 0);

    /// <summary>Colors the connected area of one color and returns its pixels.</summary>
    public List<int> Fill(int index, int color)
    {
        var changed = new List<int>();
        var old = Pixels[index];
        if (old == color) return changed;
        var open = new Stack<int>([index]);
        while (open.Count > 0)
        {
            var i = open.Pop();
            if (Pixels[i] != old) continue;
            Pixels[i] = color;
            changed.Add(i);
            if (i % Size > 0) open.Push(i - 1);
            if (i % Size < Size - 1) open.Push(i + 1);
            if (i >= Size) open.Push(i - Size);
            if (i < Protocol.Pixels - Size) open.Push(i + Size);
        }
        return changed;
    }

    public string Serialize() => string.Concat(Pixels.Select(p => p.ToString("x6")));

    public void Restore(string? text)
    {
        if (text?.Length != Protocol.Pixels * 6) return;
        var parsed = new int[Protocol.Pixels];
        for (var i = 0; i < parsed.Length; i++)
        {
            if (!int.TryParse(text.Substring(i * 6, 6), NumberStyles.AllowHexSpecifier, CultureInfo.InvariantCulture,
                    out parsed[i])) return;
        }
        Replace(parsed);
    }

    /// <summary>All pixels on the line between two pixels, for fast mouse movements.</summary>
    public static List<int> Line(int from, int to)
    {
        var dx = to % Size - from % Size;
        var dy = to / Size - from / Size;
        var steps = Math.Max(Math.Abs(dx), Math.Abs(dy));
        if (steps == 0) return [to];
        return Enumerable.Range(0, steps + 1)
            .Select(i => Round(from / Size + dy * i / (double)steps) * Size + Round(from % Size + dx * i / (double)steps))
            .ToList();
    }

    /// <summary>
    /// Scales an ARGB picture to 16x16 by averaging the light of the area behind each pixel, on black.
    /// With <paramref name="crop"/> the middle square fills the panel, otherwise the whole picture gets black bars.
    /// </summary>
    public static int[] Scale(int[] source, int width, int height, bool crop)
    {
        double square = crop ? Math.Min(width, height) : Math.Max(width, height);
        var left = (width - square) / 2;
        var top = (height - square) / 2;
        var step = square / Size;
        var result = new int[Protocol.Pixels];
        for (var i = 0; i < result.Length; i++)
        {
            var x0 = left + i % Size * step;
            var y0 = top + i / Size * step;
            result[i] = Average(source, width, height, x0, y0, x0 + step, y0 + step);
        }
        return result;
    }

    private static int Average(int[] source, int width, int height, double x0, double y0, double x1, double y1)
    {
        double red = 0, green = 0, blue = 0;
        for (var y = Math.Max(0, (int)y0); y <= Math.Min(height - 1, (int)y1); y++)
        {
            var h = Math.Min(y1, y + 1.0) - Math.Max(y0, y);
            if (h <= 0) continue;
            for (var x = Math.Max(0, (int)x0); x <= Math.Min(width - 1, (int)x1); x++)
            {
                var w = Math.Min(x1, x + 1.0) - Math.Max(x0, x);
                if (w <= 0) continue;
                var p = source[y * width + x];
                var weight = w * h * ((p >> 24) & 0xFF) / 255.0;
                red += weight * Linear[(p >> 16) & 0xFF];
                green += weight * Linear[(p >> 8) & 0xFF];
                blue += weight * Linear[p & 0xFF];
            }
        }
        var area = (x1 - x0) * (y1 - y0);
        int Channel(double light) => Math.Min(255, Round(255 * Math.Pow(light / area, 1 / 2.2)));
        return (Channel(red) << 16) | (Channel(green) << 8) | Channel(blue);
    }

    private static int Round(double v) => (int)Math.Floor(v + 0.5);

    private static readonly double[] Linear = Enumerable.Range(0, 256).Select(i => Math.Pow(i / 255.0, 2.2)).ToArray();
}
