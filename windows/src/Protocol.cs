using System;
using System.Collections.Generic;
using System.Linq;

namespace Pixelboard;

/// <summary>Byte formats of the iDotMatrix panels. All numbers are little endian.</summary>
public static class Protocol
{
    public const int Size = 16;
    public const int Pixels = Size * Size;
    public const string NamePrefix = "IDM-";

    /// <summary>Biggest piece of an upload, each piece gets its own header and its own acknowledgement.</summary>
    private const int UploadChunk = 4096;

    /// <summary>Keeps a pixel command below 256 bytes.</summary>
    private const int MaxPixelsPerCommand = 100;

    private const int TypeDrawing = 0;
    private const int TypeAnimation = 1;
    private const int TypePicture = 2;
    private const int IndexShowNow = 13;
    private const int DisplaySeconds = 5;

    public enum UploadStatus { Next, Finished, Rejected }

    public sealed class DeviceInfo(string firmware, int screenType, bool locked)
    {
        public string Firmware { get; } = firmware;
        public int ScreenType { get; } = screenType;
        public bool Locked { get; } = locked;
        public bool Is16x16 => ScreenType == 1;
        public override string ToString() => $"Firmware {Firmware}, Bildschirmtyp {ScreenType}, Passwort {(Locked ? "ja" : "nein")}";
    }

    public static byte[] Brightness(int percent) => Bytes(5, 0, 4, 0x80, Math.Max(5, Math.Min(100, percent)));

    public static byte[] Screen(bool on) => Bytes(5, 0, 7, 1, on ? 1 : 0);

    /// <summary>The drawing mode is needed for single pixels. The panel shows nothing else until it is left again.</summary>
    public static byte[] DrawingMode(bool on) => Bytes(5, 0, 4, 1, on ? 1 : 0);

    /// <summary>Sets the clock of the panel, which answers with its <see cref="DeviceInfo"/>.</summary>
    public static byte[] SetTime(DateTime t) => Bytes(
        11, 0, 1, 0x80, t.Year % 100, t.Month, t.Day, t.DayOfWeek == DayOfWeek.Sunday ? 7 : (int)t.DayOfWeek,
        t.Hour, t.Minute, t.Second);

    /// <summary>Commands that paint pixels (index to 0xRRGGBB), one or more for each color.</summary>
    public static List<byte[]> SetPixels(IEnumerable<KeyValuePair<int, int>> pixels)
    {
        var commands = new List<byte[]>();
        foreach (var group in pixels.GroupBy(p => p.Value & 0xFFFFFF, p => p.Key))
        {
            var indices = group.ToList();
            for (var start = 0; start < indices.Count; start += MaxPixelsPerCommand)
            {
                var part = indices.Skip(start).Take(MaxPixelsPerCommand).ToList();
                var length = 8 + 2 * part.Count;
                var color = group.Key;
                commands.Add(Bytes(length, length >> 8, 5, 1, 0, color >> 16, color >> 8, color)
                    .Concat(part.SelectMany(i => Bytes(i % Size, i / Size))).ToArray());
            }
        }
        return commands;
    }

    /// <summary>A picture that is shown right away, needs no drawing mode.</summary>
    public static List<byte[]> Picture(byte[] data) => Shown(TypePicture, data);

    /// <summary>A GIF file that the panel repeats until something else is shown.</summary>
    public static List<byte[]> Animation(byte[] gif) => Shown(TypeAnimation, gif);

    /// <summary>A picture for the drawing mode.</summary>
    public static List<byte[]> Drawing(byte[] data) => Chunks(data, (size, marker) =>
        [.. Int16(size + 9), .. Bytes(TypeDrawing, 0, marker), .. Int32(data.Length)]);

    private static List<byte[]> Shown(int type, byte[] data)
    {
        var crc = (int)Crc32(data);
        return Chunks(data, (size, marker) =>
        [
            .. Int16(size + 16), .. Bytes(type, 0, marker), .. Int32(data.Length), .. Int32(crc),
            .. Int16(DisplaySeconds), IndexShowNow,
        ]);
    }

    public static byte[] Rgb(IReadOnlyList<int> pixels) =>
        pixels.SelectMany(p => Bytes(p >> 16, p >> 8, p)).ToArray();

    public static DeviceInfo? ParseDeviceInfo(byte[] n)
    {
        if (n.Length < 8 || n[2] != 1 || n[3] != 0x80) return null;
        return new DeviceInfo($"{n[4]}.{n[5]:00}", n[7], n.Length > 8 && n[8] == 1);
    }

    /// <summary>Reads the answer to an upload of the type that <paramref name="upload"/> has, null if it is something else.</summary>
    public static UploadStatus? ParseUploadStatus(byte[] upload, byte[] n)
    {
        if (n.Length < 5 || n[0] != 5 || n[2] != upload[2] || n[3] != 0) return null;
        if (upload[2] == TypeDrawing) return n[4] switch
        {
            2 => UploadStatus.Next,
            0 or 1 => UploadStatus.Finished,
            _ => null,
        };
        return n[4] switch
        {
            1 => UploadStatus.Next,
            3 => UploadStatus.Finished,
            0 or 2 => UploadStatus.Rejected,
            _ => null,
        };
    }

    public static uint Crc32(byte[] data)
    {
        var crc = 0xFFFFFFFFu;
        foreach (var b in data)
        {
            crc ^= b;
            for (var bit = 0; bit < 8; bit++) crc = (crc & 1) != 0 ? (crc >> 1) ^ 0xEDB88320u : crc >> 1;
        }
        return ~crc;
    }

    public static string Hex(byte[] data, int limit = 32) =>
        string.Join(" ", data.Take(limit).Select(b => b.ToString("x2"))) +
        (data.Length > limit ? $" … ({data.Length} Bytes)" : "");

    private static List<byte[]> Chunks(byte[] data, Func<int, int, byte[]> header)
    {
        var chunks = new List<byte[]>();
        for (var start = 0; start < data.Length; start += UploadChunk)
        {
            var size = Math.Min(UploadChunk, data.Length - start);
            chunks.Add([.. header(size, start == 0 ? 0 : 2), .. new ArraySegment<byte>(data, start, size)]);
        }
        return chunks;
    }

    private static byte[] Bytes(params int[] values) => Array.ConvertAll(values, v => unchecked((byte)v));
    private static byte[] Int16(int v) => Bytes(v, v >> 8);
    private static byte[] Int32(int v) => Bytes(v, v >> 8, v >> 16, v >> 24);
}
