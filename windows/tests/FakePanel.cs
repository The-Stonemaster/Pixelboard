using System.Collections.Concurrent;
using Pixelboard;
using Xunit;

/// <summary>A simulated 16x16 panel that behaves as the protocol descriptions say.</summary>
sealed class FakePanel : ILink
{
    public bool TakesUploads = true;
    public int Rejections;
    public int FailedConnects;
    public readonly int[] Screen = new int[256];
    public bool DrawingMode = true; // left over from an earlier connection
    public byte[] Gif = [];
    public volatile bool Closed;
    private readonly ConcurrentQueue<byte[]> answers = new();

    public void Connect()
    {
        if (FailedConnects-- > 0) throw new IOException("nicht erreichbar");
    }

    public void Close() => Closed = true;
    public byte[]? Receive(int timeoutMs) => answers.TryDequeue(out var a) ? a : null;
    public void ClearReceived() => answers.Clear();

    public void Write(byte[] data)
    {
        Assert.Equal(data.Length, BitConverter.ToUInt16(data, 0));
        switch (data[2], data[3])
        {
            case (4, 1): DrawingMode = data[4] == 1; break;
            case (5, 1):
                if (DrawingMode)
                    for (var i = 8; i < data.Length; i += 2) Screen[data[i + 1] * 16 + data[i]] = Color(data, 5);
                break;
            case (2, 0):
                Assert.Equal(Protocol.Crc32(data[16..]), BitConverter.ToUInt32(data, 9));
                Assert.Equal(13, data[15]);
                Upload(data, 16, !DrawingMode, 3);
                break;
            case (0, 0): Upload(data, 9, DrawingMode, 1); break;
            case (1, 0):
                if (Rejections-- > 0) { Answer(5, 0, 1, 0, 0); break; }
                Assert.False(DrawingMode);
                Gif = data[4] == 0 ? data[16..] : [.. Gif, .. data[16..]];
                Answer(5, 0, 1, 0, (byte)(Gif.Length == BitConverter.ToInt32(data, 5) ? 3 : 1));
                break;
            case (1, 0x80): Answer(9, 0, 1, 0x80, 5, 9, 1, 1, 0); break;
            default: Answer(5, 0, data[2], data[3], 1); break;
        }
    }

    private void Upload(byte[] data, int header, bool visible, byte finished)
    {
        if (!TakesUploads) return;
        Assert.Equal(768, data.Length - header);
        Assert.Equal(768, BitConverter.ToInt32(data, 5));
        if (visible) for (var i = 0; i < 256; i++) Screen[i] = Color(data, header + 3 * i);
        Answer(5, 0, data[2], 0, finished);
    }

    private static int Color(byte[] d, int i) => (d[i] << 16) | (d[i + 1] << 8) | d[i + 2];
    private void Answer(params byte[] a) => answers.Enqueue(a);
}
