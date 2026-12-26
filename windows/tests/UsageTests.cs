using Pixelboard;
using Xunit;

public class UsageTests : IDisposable
{
    private const long Start = 1_800_000_000 / 3600 * 3600, Week = 7 * 24 * 3600;
    private readonly string path = Path.GetTempFileName();
    public void Dispose() => File.Delete(path);

    private int[] Draw(double elapsed, params string[] lines)
    {
        File.WriteAllLines(path, [$"seven_day_reset={Start + Week}", .. lines]);
        return Usage.Read(path)!.Draw(DateTimeOffset.FromUnixTimeSeconds(Start + (long)(elapsed * Week)));
    }

    private static string At(double elapsed, double percent) =>
        FormattableString.Invariant($"week={Start + (long)(elapsed * Week)} {percent}");

    /// <summary>+ above, - below, . only the zero line.</summary>
    private static string Shape(int[] p) => string.Concat(Enumerable.Range(0, 16).Select(x =>
        p[1 * 16 + x] != 0 ? '+' : p[3 * 16 + x] != 0 ? '-' : '.'));

    private static int Height(int[] p, int x) => Enumerable.Range(0, 15).Count(y => y != 2 && p[y * 16 + x] != 0);

    [Fact] public void MissingFile() => Assert.Null(Usage.Read(path + "x"));

    private const double Hour = 1.0 / (7 * 24);

    [Fact] public void EvenUsageIsTheZeroLine()
    {
        var p = Draw(0.5, At(0, 50));
        Assert.All(p[32..48], c => Assert.Equal(0x404040, c));
        Assert.Equal(0, Height(p, 15));
    }

    [Fact] public void TooMuchIsRedAbove()
    {
        var p = Draw(0.25, At(0, 0), At(0.25 - 2.5 * Hour, 28.1));
        Assert.Equal("------------++++", Shape(p));
        Assert.Equal(1, Height(p, 15)); // 28.1 - 25 = 3.1 points
        Assert.Equal(0xFF3030, p[1 * 16 + 15]);
    }

    [Fact] public void TooLittleIsGreenBelow()
    {
        var p = Draw(0.5, At(0, 0), At(0.4, 25));
        Assert.Equal("----------------", Shape(p));
        Assert.Equal(8, Height(p, 15)); // 25 - 50 = -25 points
        Assert.Equal(0x32FF64, p[10 * 16 + 15]);
        Assert.Equal(6, Height(p, 0)); // 14 hours earlier: 25 - 41.7 = -16.7 points
    }

    [Fact] public void MovesOncePerFullHour()
    {
        string[] lines = [At(0, 0), At(0.5 - 2 * Hour, 60)];
        Assert.Equal(Shape(Draw(0.5 + 0.1 * Hour, lines)), Shape(Draw(0.5 + 0.9 * Hour, lines)));
        Assert.Equal(Shape(Draw(0.5 + 0.1 * Hour, lines))[1..], Shape(Draw(0.5 + 1.1 * Hour, lines))[..15]);
    }

    [Fact] public void ClippedWithoutTouchingTheBar()
    {
        Assert.Equal(2, Height(Draw(0.1, At(0, 100)), 15));
        var p = Draw(0.99, At(0, 0));
        Assert.Equal(12, Height(p, 15));
        Assert.All(p[240..], c => Assert.Equal(0, c));
    }

    [Fact] public void UnknownPastStaysEmpty() =>
        Assert.Equal("............----", Shape(Draw(0.5, At(0.5 - 2.5 * Hour, 1))));

    [Fact] public void HoursBeforeTheWeekStayEmpty() =>
        Assert.Equal("...........+++++", Shape(Draw(4.5 * Hour, At(0, 20))));

    [Fact] public void NothingAfterTheWeekReset() => Assert.Equal(new string('.', 16), Shape(Draw(1.01, At(0, 0))));

    [Theory, InlineData(0, 0), InlineData(0.4, 1), InlineData(50, 8), InlineData(99, 15), InlineData(100, 16)]
    public void SessionBar(double percent, int lit)
    {
        string[] lines = [FormattableString.Invariant($"five_hour_pct={percent}"), $"five_hour_reset={Start + 100}"];
        Assert.Equal(lit, Draw(0, lines)[240..].Count(c => c != 0));
        Assert.Equal(0, Draw(0.1, lines)[240..].Count(c => c != 0)); // has reset
    }

    private static string Output(double session, double week, string reset) =>
        "{\"type\":\"system\",\"subtype\":\"init\"}\n{\"type\":\"assistant\",\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"ä\"}]}," +
        "\"usage_report\":{\"session\":{\"total_cost_usd\":0,\"model_usage\":{}},\"rate_limits\":{\"limits\":[" +
        FormattableString.Invariant($"{{\"kind\":\"session\",\"group\":\"session\",\"percent\":{session},\"resets_at\":\"2026-12-25T22:00:00.4+00:00\",\"is_active\":true}},") +
        "{\"kind\":\"weekly_scoped\",\"percent\":99,\"resets_at\":null,\"scope\":{\"model\":{\"display_name\":\"X\"}}}," +
        FormattableString.Invariant($"{{\"kind\":\"weekly_all\",\"percent\":{week},\"resets_at\":\"{reset}\"}}]}}}}}}\n") +
        "{\"type\":\"result\",\"result\":\"x\"}\n";

    [Fact] public void ReadsTheReport()
    {
        var report = UsageReport.Parse(Output(35, 38, "2026-12-28T17:00:00Z"))!;
        Assert.Equal((35, 38), (report.Session!.Percent, report.Week!.Percent));
        Assert.Equal(new DateTimeOffset(2026, 12, 25, 22, 0, 0, TimeSpan.Zero).ToUnixTimeSeconds(), report.Session.Reset);
        Assert.Null(UsageReport.Parse("{\"type\":\"assistant\",\"usage_report\":{\"rate_limits\":null}}\n{\"usage_report\" kaputt"));
        Assert.Null(UsageReport.Parse(""));
    }

    [Fact] public void StoresTheCourseOfTheWeek()
    {
        File.Delete(path);
        var now = new DateTimeOffset(2026, 12, 25, 19, 36, 0, TimeSpan.Zero);
        Usage.Store(path, UsageReport.Parse(Output(16, 35, "2026-12-28T17:00:00Z"))!, now);
        Assert.Equal(3, Usage.Read(path)!.Draw(now)[240..].Count(c => c != 0)); // 16 % are 2.6 pixels
        Usage.Store(path, UsageReport.Parse(Output(35, 38, "2026-12-28T17:00:01Z"))!, now.AddMinutes(5));
        Usage.Store(path, UsageReport.Parse(Output(35, 38, "2026-12-28T17:00:00Z"))!, now.AddMinutes(10));
        Assert.Equal(2, File.ReadAllLines(path).Count(l => l.StartsWith("week=")));
        var usage = Usage.Read(path)!;
        Assert.Equal((35, 38), (usage.Session(now), usage.Week(now)));
        Assert.Equal(6, usage.Draw(now)[240..].Count(c => c != 0));
        Assert.Equal(0, usage.Session(now.AddHours(3)));
        // the next week begins at zero
        Usage.Store(path, UsageReport.Parse(Output(1, 2, "2027-01-04T17:00:00Z"))!, now.AddDays(4));
        Assert.EndsWith(" 0", File.ReadAllLines(path).First(l => l.StartsWith("week=")));
        Assert.Equal(2, Usage.Read(path)!.Week(now.AddDays(4)));
    }

    [Fact] public void BrokenFile() => Assert.Equal(new string('.', 16), Shape(Draw(0.5, "week=x", "hallo", "week=a b c", "=")));
}
