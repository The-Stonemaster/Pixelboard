using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace Pixelboard;

/// <summary>The built-in animations. The pictures hold all frames below each other.</summary>
public sealed class Animation(string title, string file, int frameMs)
{
    public static readonly (string Title, Animation[] Animations)[] Groups =
    [
        ("Regenwald",
        [
            new("Laubfrosch", "laubfrosch", 160),
            new("Wasserfall", "wasserfall", 100),
            new("Faultier", "faultier", 190),
            new("Tukan", "tukan", 170),
            new("Chamäleon", "chamaeleon", 140),
            new("Regen auf Monstera", "regen_auf_monstera", 120),
            new("Schildkröte", "schildkroete", 160),
            new("Glühwürmchen", "gluehwuermchen", 160),
            new("Keimling", "keimling", 190),
            new("Schlange", "schlange", 130),
            new("Papagei", "papagei", 150),
            new("Raupe", "raupe", 140),
            new("Seerose", "seerose", 170),
            new("Morphofalter", "blauer_morphofalter", 120),
            new("Baumhaus", "baumhaus", 160),
        ]),
        ("Gemütlich",
        [
            new("Kakao", "kakao", 140),
            new("Kaminfeuer", "kaminfeuer", 110),
            new("Schlafende Katze", "schlafende_katze", 180),
            new("Verschneite Hütte", "verschneite_huette", 170),
            new("Weihnachtsbaum", "weihnachtsbaum", 150),
            new("Regenfenster", "regenfenster", 130),
            new("Lagerfeuer", "lagerfeuer", 110),
            new("Aquarium", "aquarium", 150),
            new("Sonnenuntergang", "sonnenuntergang", 170),
            new("Plattenspieler", "plattenspieler", 130),
            new("Pilzhaus", "pilzhaus", 160),
        ]),
        ("Weltraum",
        [
            new("Rakete", "rakete", 110),
            new("Saturn", "saturn", 150),
            new("Astronaut", "astronaut", 150),
            new("UFO mit Kuh", "ufo", 140),
            new("Polarlicht", "polarlicht", 160),
            new("Erde", "erde", 170),
        ]),
        ("Meer",
        [
            new("Qualle", "qualle", 150),
            new("Wal", "wal", 150),
            new("Krake", "krake", 150),
            new("Seepferdchen", "seepferdchen", 160),
            new("Krabbe", "krabbe", 150),
            new("U-Boot", "u_boot", 140),
        ]),
        ("Leckereien",
        [
            new("Ramen", "ramen", 150),
            new("Donut", "donut", 140),
            new("Pfannkuchen", "pfannkuchen", 160),
            new("Eis", "eis", 150),
            new("Bubble Tea", "bubble_tea", 160),
            new("Toaster", "toaster", 140),
        ]),
        ("Retro",
        [
            new("Blechroboter", "blechroboter", 130),
            new("Hüpfspiel", "huepfspiel", 110),
            new("Schlangenspiel", "schlangenspiel", 130),
            new("Pixel-Tennis", "tennis", 90),
            new("Kassette", "kassette", 120),
            new("Lavalampe", "lavalampe", 160),
        ]),
        ("Magie",
        [
            new("Drache", "drache", 140),
            new("Geist", "geist", 160),
            new("Zaubertrank", "zaubertrank", 140),
            new("Kristallkugel", "kristallkugel", 150),
            new("Schatztruhe", "schatztruhe", 150),
            new("Einhorn", "einhorn", 150),
        ]),
    ];

    public string Title { get; } = title;
    public int FrameMs { get; } = frameMs;

    public List<int[]> Frames()
    {
        var uri = new Uri($"/Pixelboard;component/Animations/{file}.png", UriKind.Relative);
        using var stream = Application.GetResourceStream(uri).Stream;
        var picture = Picture.Read(stream);
        return Enumerable.Range(0, picture.Height / Protocol.Size)
            .Select(i => picture.Pixels.Skip(i * Protocol.Pixels).Take(Protocol.Pixels).Select(p => p & 0xFFFFFF).ToArray())
            .ToList();
    }
}

/// <summary>A decoded picture, pixels are ARGB.</summary>
public sealed class Picture(int[] pixels, int width, int height)
{
    private const int LongestSide = 1024;
    private const string OrientationQuery = "/app1/ifd/{ushort=274}";

    public int[] Pixels { get; } = pixels;
    public int Width { get; } = width;
    public int Height { get; } = height;

    public static Picture Load(string path)
    {
        using var stream = File.OpenRead(path);
        return Read(stream);
    }

    public static Picture Read(Stream stream)
    {
        BitmapSource source = BitmapDecoder.Create(stream, BitmapCreateOptions.None, BitmapCacheOption.OnLoad).Frames[0];
        var turn = Orientation(source);
        var longest = Math.Max(source.PixelWidth, source.PixelHeight);
        if (longest > LongestSide)
            source = new TransformedBitmap(source, new ScaleTransform((double)LongestSide / longest, (double)LongestSide / longest));
        if (turn != null) source = new TransformedBitmap(source, turn);
        source = new FormatConvertedBitmap(source, PixelFormats.Bgra32, null, 0);
        var pixels = new int[source.PixelWidth * source.PixelHeight];
        source.CopyPixels(pixels, source.PixelWidth * 4, 0);
        return new Picture(pixels, source.PixelWidth, source.PixelHeight);
    }

    /// <summary>Phones store photos sideways and note how to turn them.</summary>
    private static Transform? Orientation(BitmapSource source)
    {
        try
        {
            if (source.Metadata is not BitmapMetadata metadata || !metadata.ContainsQuery(OrientationQuery)) return null;
            return Convert.ToInt32(metadata.GetQuery(OrientationQuery)) switch
            {
                2 => new ScaleTransform(-1, 1),
                3 => new RotateTransform(180),
                4 => new ScaleTransform(1, -1),
                5 => new MatrixTransform(0, 1, 1, 0, 0, 0),
                6 => new RotateTransform(90),
                7 => new MatrixTransform(0, -1, -1, 0, 0, 0),
                8 => new RotateTransform(270),
                _ => null,
            };
        }
        catch (Exception) // formats without this kind of metadata answer with several exceptions
        {
            return null;
        }
    }
}

public static class ColorTools
{
    public static Color ToColor(this int c) => Color.FromRgb((byte)(c >> 16), (byte)(c >> 8), (byte)c);

    /// <param name="hue">0 to 360</param>
    /// <param name="saturation">0 to 1</param>
    /// <param name="value">0 to 1</param>
    public static int FromHsv(double hue, double saturation, double value)
    {
        int Channel(int n)
        {
            var k = (n + hue / 60) % 6;
            return (int)Math.Round(255 * (value - value * saturation * Math.Max(0, Math.Min(1, Math.Min(k, 4 - k)))));
        }
        return (Channel(5) << 16) | (Channel(3) << 8) | Channel(1);
    }

    public static (double Hue, double Saturation, double Value) ToHsv(int c)
    {
        double r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        var max = Math.Max(r, Math.Max(g, b));
        var range = max - Math.Min(r, Math.Min(g, b));
        var hue = range == 0 ? 0
            : max == r ? (g - b) / range
            : max == g ? (b - r) / range + 2
            : (r - g) / range + 4;
        return ((hue + 6) % 6 * 60, max == 0 ? 0 : range / max, max / 255);
    }
}
