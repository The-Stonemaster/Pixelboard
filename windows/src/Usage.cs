using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;

namespace Pixelboard;

/// <summary>
/// Claude usage limits and their course over the week. The file is written by this program and, while Claude Code runs
/// in a terminal, by its status line (claude-nutzung.ps1).
/// </summary>
public sealed class Usage
{
    public static readonly string DefaultPath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Pixelboard", "nutzung.txt");

    private const int Size = 16;
    /// <summary>Two rows for too much, twelve for the reserve, which is the interesting part.</summary>
    private const int ZeroRow = 2;
    private const int BarRow = 15;
    private const double HourSeconds = 3600;
    private const double WeekSeconds = 7 * 24 * HourSeconds;
    /// <summary>Percentage points per pixel, so the graph shows a reserve of up to 36 points.</summary>
    private const double PointsPerPixel = 3;

    private const int Zero = 0x404040;
    private const int Over = 0x8C1010, OverTip = 0xFF3030;
    private const int Under = 0x0A6E28, UnderTip = 0x32FF64;
    private const int Bar = 0xD97757;

    private double session, sessionReset, weekReset;
    private readonly List<(double Time, double Percent)> week = [];

    /// <summary>Null if the file is missing or cannot be read right now.</summary>
    public static Usage? Read(string path)
    {
        string[] lines;
        try
        {
            lines = File.ReadAllLines(path);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            return null;
        }
        var usage = new Usage();
        foreach (var line in lines)
        {
            var parts = line.Split('=');
            if (parts.Length != 2) continue;
            var numbers = parts[1].Split(' ').Select(Number).ToArray();
            switch (parts[0])
            {
                case "five_hour_pct": usage.session = numbers[0]; break;
                case "five_hour_reset": usage.sessionReset = numbers[0]; break;
                case "seven_day_reset": usage.weekReset = numbers[0]; break;
                case "week" when numbers.Length == 2: usage.week.Add((numbers[0], numbers[1])); break;
            }
        }
        return usage;
    }

    private static double Number(string s) =>
        double.TryParse(s, NumberStyles.Float, CultureInfo.InvariantCulture, out var n) ? n : 0;

    /// <summary>Percent used, 0 after a limit has reset.</summary>
    public double Session(DateTimeOffset at) => at.ToUnixTimeSeconds() < sessionReset ? session : 0;
    public double Week(DateTimeOffset at) => at.ToUnixTimeSeconds() < weekReset && week.Count > 0 ? week[week.Count - 1].Percent : 0;

    /// <summary>Adds fresh values to the file.</summary>
    public static void Store(string path, UsageReport report, DateTimeOffset at)
    {
        // starting over because the file is locked for a moment would lose the course of the week
        var usage = !File.Exists(path) ? new Usage() : Read(path) ?? throw new IOException("Der gespeicherte Verlauf ist gerade nicht lesbar");
        if (report.Session is { } s) (usage.session, usage.sessionReset) = (s.Percent, s.Reset);
        if (report.Week is { Reset: > 0 } w)
        {
            // the reset time varies by a second between reports
            if (w.Reset > usage.weekReset + 60)
            {
                // if the week before is known, this one was at zero when it began
                var seen = usage.week.Count > 0;
                usage.week.Clear();
                if (seen) usage.week.Add((w.Reset - WeekSeconds, 0));
                usage.weekReset = w.Reset;
            }
            if (usage.week.Count == 0 || usage.week[usage.week.Count - 1].Percent != w.Percent)
                usage.week.Add((at.ToUnixTimeSeconds(), w.Percent));
        }
        List<string> lines =
        [
            Line("five_hour_pct", usage.session), Line("five_hour_reset", usage.sessionReset),
        ];
        if (usage.week.Count > 0)
        {
            lines.Add(Line("seven_day_pct", usage.week[usage.week.Count - 1].Percent));
            lines.Add(Line("seven_day_reset", usage.weekReset));
            lines.AddRange(usage.week.Select(p => FormattableString.Invariant($"week={p.Time} {p.Percent}")));
        }
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        var temporary = path + ".neu";
        File.WriteAllLines(temporary, lines);
        if (File.Exists(path)) File.Replace(temporary, path, null);
        else File.Move(temporary, path);
    }

    private static string Line(string name, double value) => FormattableString.Invariant($"{name}={value}");

    /// <summary>
    /// The last 16 hours as 256 pixels, the current one on the right. A column shows how far the weekly usage was from an
    /// even spread at the end of that hour: red upwards for too much, green downwards for too little. The bottom row is the
    /// 5-hour limit.
    /// </summary>
    public int[] Draw(DateTimeOffset at)
    {
        var pixels = new int[Size * Size];
        for (var x = 0; x < Size; x++) pixels[ZeroRow * Size + x] = Zero;
        double now = at.ToUnixTimeSeconds();
        for (var x = 0; x < Size; x++)
        {
            if (Deviation(x, now) is not { } deviation) continue;
            var height = (int)Math.Round(Math.Abs(deviation) / PointsPerPixel, MidpointRounding.AwayFromZero);
            height = Math.Min(height, deviation > 0 ? ZeroRow : BarRow - 1 - ZeroRow);
            for (var i = 1; i <= height; i++)
            {
                var row = deviation > 0 ? ZeroRow - i : ZeroRow + i;
                pixels[row * Size + x] = deviation > 0 ? (i == height ? OverTip : Over) : (i == height ? UnderTip : Under);
            }
        }
        // a limit that has reset since the last report starts again at zero
        var used = Session(at);
        // rounded, but the last pixel means that the limit is reached
        var lit = used <= 0 ? 0 : used >= 100 ? Size
            : Math.Min(Size - 1, Math.Max(1, (int)Math.Round(used * Size / 100, MidpointRounding.AwayFromZero)));
        for (var x = 0; x < lit; x++) pixels[BarRow * Size + x] = Bar;
        return pixels;
    }

    /// <summary>Usage minus elapsed time in percentage points at the end of an hour, or null for unknown times and an earlier week.</summary>
    private double? Deviation(int column, double now)
    {
        var start = weekReset - WeekSeconds;
        // full hours, so that the graph moves once an hour and not with every report
        var end = (Math.Floor(now / HourSeconds) - (Size - 1 - column) + 1) * HourSeconds;
        var time = Math.Min(now, end);
        if (now >= weekReset || time <= start) return null;
        var known = week.Where(w => w.Time <= time).ToList();
        if (known.Count == 0) return null;
        return known[known.Count - 1].Percent - (time - start) / WeekSeconds * 100;
    }
}
