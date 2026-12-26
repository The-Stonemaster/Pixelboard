using System;
using System.Collections.Generic;
using System.Windows;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;

namespace Pixelboard;

/// <summary>Shows a picture like the LEDs of the panel and reports the pixels under the mouse.</summary>
public sealed class PixelGrid : FrameworkElement
{
    private const double Border = 0.015;
    private const int Dark = 0x1D2027;
    private static readonly Dictionary<int, Brush> Brushes = [];

    public int[] Pixels { get; set; } = new int[Protocol.Pixels];

    /// <summary>A mouse button went down on a pixel.</summary>
    public event Action<int>? StrokeStarted;

    /// <summary>The mouse moved from one pixel to another with the button down.</summary>
    public event Action<int, int>? StrokeMoved;

    private int last;
    private DispatcherTimer? timer;

    public PixelGrid()
    {
        RenderOptions.SetBitmapScalingMode(this, BitmapScalingMode.NearestNeighbor);
        IsVisibleChanged += (_, _) => { if (timer != null) timer.IsEnabled = IsVisible; };
    }

    /// <summary>Repeats the frames as long as the element is visible. Replaces what was shown before.</summary>
    public void Play(IReadOnlyList<int[]> frames, int frameMs)
    {
        timer?.Stop();
        timer = null;
        var next = 0;
        Pixels = frames[0];
        InvalidateVisual();
        if (frames.Count == 1) return;
        timer = new DispatcherTimer(DispatcherPriority.Render) { Interval = TimeSpan.FromMilliseconds(frameMs) };
        timer.Tick += (_, _) =>
        {
            next = (next + 1) % frames.Count;
            Pixels = frames[next];
            InvalidateVisual();
        };
        timer.IsEnabled = IsVisible;
    }

    protected override Size MeasureOverride(Size available)
    {
        var side = Math.Min(available.Width, available.Height);
        return double.IsInfinity(side) ? new Size(160, 160) : new Size(side, side);
    }

    protected override Size ArrangeOverride(Size final)
    {
        var side = Math.Min(final.Width, final.Height);
        return new Size(side, side);
    }

    protected override void OnRender(DrawingContext dc)
    {
        var width = ActualWidth;
        dc.DrawRoundedRectangle(System.Windows.Media.Brushes.Black, null, new Rect(0, 0, width, width), width * 0.02, width * 0.02);
        if (StrokeStarted == null)
        {
            RenderSmall(dc);
            return;
        }
        var cell = Cell;
        var gap = cell * 0.07;
        for (var i = 0; i < Pixels.Length; i++)
        {
            var spot = new Rect(Border * width + i % Protocol.Size * cell + gap, Border * width + i / Protocol.Size * cell + gap,
                cell - 2 * gap, cell - 2 * gap);
            // dark LEDs stay visible as a faint grid
            dc.DrawRoundedRectangle(BrushFor(Pixels[i] == 0 ? Dark : Pixels[i]), null, spot, gap * 2, gap * 2);
        }
    }

    /// <summary>One image instead of 256 shapes, so that many animations can run at the same time.</summary>
    private void RenderSmall(DrawingContext dc)
    {
        var colors = Array.ConvertAll(Pixels, c => c == 0 ? Dark : c);
        var image = BitmapSource.Create(Protocol.Size, Protocol.Size, 96, 96, PixelFormats.Bgr32, null, colors, Protocol.Size * 4);
        var start = Border * ActualWidth;
        var side = Cell * Protocol.Size;
        dc.DrawImage(image, new Rect(start, start, side, side));
        var line = Cell * 0.14;
        for (var i = 1; i < Protocol.Size; i++)
        {
            var place = start + i * Cell - line / 2;
            dc.DrawRectangle(System.Windows.Media.Brushes.Black, null, new Rect(place, start, line, side));
            dc.DrawRectangle(System.Windows.Media.Brushes.Black, null, new Rect(start, place, side, line));
        }
    }

    protected override void OnMouseLeftButtonDown(MouseButtonEventArgs e)
    {
        if (StrokeStarted == null || !CaptureMouse()) return;
        last = IndexAt(e.GetPosition(this));
        StrokeStarted(last);
        e.Handled = true;
    }

    protected override void OnMouseMove(MouseEventArgs e)
    {
        if (!IsMouseCaptured) return;
        var index = IndexAt(e.GetPosition(this));
        if (index == last) return;
        StrokeMoved?.Invoke(last, index);
        last = index;
    }

    protected override void OnMouseLeftButtonUp(MouseButtonEventArgs e) => ReleaseMouseCapture();

    private double Cell => ActualWidth * (1 - 2 * Border) / Protocol.Size;

    private int IndexAt(Point p)
    {
        int Position(double v) => Math.Max(0, Math.Min(Protocol.Size - 1, (int)((v - Border * ActualWidth) / Cell)));
        return Position(p.Y) * Protocol.Size + Position(p.X);
    }

    private static Brush BrushFor(int color)
    {
        if (Brushes.TryGetValue(color, out var brush)) return brush;
        // photos bring many colors, the few in use come back quickly
        if (Brushes.Count > 2000) Brushes.Clear();
        brush = new SolidColorBrush(color.ToColor());
        brush.Freeze();
        return Brushes[color] = brush;
    }
}
