using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text;

namespace Pixelboard;

/// <summary>
/// Writes 16x16 animations the way the panel likes them: one color table for all frames, full frames, no extras.
/// The panel repeats every animation, so there is no loop block.
/// </summary>
public static class GifEncoder
{
    public static byte[] Encode(IReadOnlyList<int[]> frames, int frameMs)
    {
        var (table, indexed) = Index(frames);
        var bits = 2;
        while (1 << bits < table.Count) bits++;
        var stream = new MemoryStream();
        var o = new BinaryWriter(stream);
        o.Write(Encoding.ASCII.GetBytes("GIF89a"));
        o.Write((ushort)Protocol.Size);
        o.Write((ushort)Protocol.Size);
        o.Write((byte)(0xF0 | (bits - 1))); // global table with 2^bits colors
        o.Write((byte)0);
        o.Write((byte)0);
        o.Write(Protocol.Rgb(table.Concat(Enumerable.Repeat(0, (1 << bits) - table.Count)).ToList()));
        foreach (var frame in indexed)
        {
            o.Write([0x21, 0xF9, 4, 4]); // keep the frame until the next one
            o.Write((ushort)(frameMs / 10));
            o.Write((ushort)0);
            o.Write((byte)0x2C);
            o.Write((ushort)0);
            o.Write((ushort)0);
            o.Write((ushort)Protocol.Size);
            o.Write((ushort)Protocol.Size);
            o.Write((byte)0);
            o.Write((byte)bits);
            var data = Compress(frame, bits);
            for (var start = 0; start < data.Length; start += 255)
            {
                var size = Math.Min(255, data.Length - start);
                o.Write((byte)size);
                o.Write(data, start, size);
            }
            o.Write((byte)0);
        }
        o.Write((byte)0x3B);
        return stream.ToArray();
    }

    /// <summary>Replaces colors by their place in a common table. Drops the lowest color bits if there are more than 256.</summary>
    private static (List<int> Table, List<int[]> Frames) Index(IReadOnlyList<int[]> frames)
    {
        for (var mask = 0xFFFFFF; ; mask &= (mask << 1) & 0xFEFEFE)
        {
            var table = frames.SelectMany(f => f.Select(c => c & mask)).Distinct().ToList();
            if (table.Count > 256) continue;
            var places = table.Select((color, place) => (color, place)).ToDictionary(e => e.color, e => e.place);
            return (table, frames.Select(f => Array.ConvertAll(f, c => places[c & mask])).ToList());
        }
    }

    /// <summary>The LZW variant of GIF.</summary>
    private static byte[] Compress(int[] pixels, int bits)
    {
        var data = new List<byte>();
        var buffer = 0;
        var filled = 0;
        void Emit(int code, int size)
        {
            buffer |= code << filled;
            for (filled += size; filled >= 8; filled -= 8)
            {
                data.Add((byte)buffer);
                buffer >>= 8;
            }
        }

        // 256 pixels never fill the table of 4096 codes, so it needs no reset
        var clear = 1 << bits;
        var codes = new Dictionary<int, int>();
        var next = clear + 2;
        var width = bits + 1;
        Emit(clear, width);
        var prefix = pixels[0];
        foreach (var pixel in pixels.Skip(1))
        {
            var key = (prefix << 8) | pixel;
            if (codes.TryGetValue(key, out var known))
            {
                prefix = known;
                continue;
            }
            Emit(prefix, width);
            codes[key] = next;
            if (next == 1 << width) width++;
            next++;
            prefix = pixel;
        }
        Emit(prefix, width);
        // the reader adds one more entry before it reads the end code
        if (next == 1 << width) width++;
        Emit(clear + 1, width);
        if (filled > 0) data.Add((byte)buffer);
        return data.ToArray();
    }
}
