using System;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Runtime.Serialization.Json;
using System.Text;
using System.Threading.Tasks;
using System.Xml;
using System.Xml.Linq;

namespace Pixelboard;

/// <summary>
/// The plan limits as Claude Code reports them for "/usage". Claude Code signs in and asks the server itself, this
/// program never sees the login. The command does not call a model, so it does not count against the limits.
/// Format: https://code.claude.com/docs/en/agent-sdk/typescript (SDKUsageReport)
/// </summary>
public sealed class UsageReport
{
    public sealed class Limit(double percent, long reset)
    {
        public double Percent { get; } = percent;
        /// <summary>Unix time in seconds, 0 if the window has not started.</summary>
        public long Reset { get; } = reset;
    }

    private const string Arguments =
        "-p /usage --output-format stream-json --verbose --safe-mode --strict-mcp-config --no-session-persistence --tools \"\"";
    private const int TimeoutMs = 60_000;

    public Limit? Session { get; private set; }
    public Limit? Week { get; private set; }

    /// <summary>Runs Claude Code in the background. Throws an <see cref="IOException"/> with a reason if there are no values.</summary>
    public static UsageReport Fetch()
    {
        var program = Find() ?? throw new IOException("Claude Code ist nicht installiert");
        using var process = new Process
        {
            StartInfo = new ProcessStartInfo(program, Arguments)
            {
                UseShellExecute = false, CreateNoWindow = true,
                RedirectStandardInput = true, RedirectStandardOutput = true, RedirectStandardError = true,
                StandardOutputEncoding = Encoding.UTF8, StandardErrorEncoding = Encoding.UTF8,
                WorkingDirectory = Path.GetTempPath(),
            },
        };
        process.Start();
        process.StandardInput.Close();
        // both streams at once, a full one would block the program
        var output = process.StandardOutput.ReadToEndAsync();
        var errors = process.StandardError.ReadToEndAsync();
        if (!process.WaitForExit(TimeoutMs))
        {
            process.Kill();
            throw new IOException("Claude Code antwortet nicht");
        }
        Task.WaitAll([output, errors], 5000);
        return Parse(output.Result) ?? throw new IOException("Claude Code meldet keine Limits: " + Reason(output.Result, errors.Result));
    }

    private static string? Find()
    {
        var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);
        return new[] { Path.Combine(home, ".local", "bin") }
            .Concat((Environment.GetEnvironmentVariable("PATH") ?? "").Split(Path.PathSeparator))
            .Where(folder => folder.Trim().Length > 0 && folder.IndexOfAny(Path.GetInvalidPathChars()) < 0)
            .Select(folder => Path.Combine(folder.Trim(), "claude.exe"))
            .FirstOrDefault(File.Exists);
    }

    /// <summary>Null if the output of Claude Code holds no limits.</summary>
    public static UsageReport? Parse(string output)
    {
        foreach (var line in output.Split('\n').Where(l => l.Contains("\"usage_report\"")))
        {
            if (Json(line)?.Descendants("limits").FirstOrDefault() is not { } limits) continue;
            var report = new UsageReport { Session = Row(limits, "session"), Week = Row(limits, "weekly_all") };
            if (report.Session != null || report.Week != null) return report;
        }
        return null;
    }

    private static Limit? Row(XElement limits, string kind)
    {
        var row = limits.Elements().FirstOrDefault(e => (string?)e.Element("kind") == kind);
        if (!double.TryParse((string?)row?.Element("percent"), NumberStyles.Float, CultureInfo.InvariantCulture, out var percent)) return null;
        var known = DateTimeOffset.TryParse((string?)row!.Element("resets_at"), CultureInfo.InvariantCulture,
            DateTimeStyles.AssumeUniversal, out var reset);
        return new Limit(percent, known ? (long)Math.Round(reset.ToUnixTimeMilliseconds() / 1000.0) : 0);
    }

    private static string Reason(string output, string errors)
    {
        var text = output.Split('\n').Select(Json).Select(m => (string?)m?.Element("result")).LastOrDefault(r => r != null) ?? errors;
        text = text.Replace("\r", "").Replace('\n', ' ').Trim();
        return text.Length > 300 ? text.Substring(0, 300) : text;
    }

    private static XElement? Json(string line)
    {
        if (!line.StartsWith("{")) return null;
        try
        {
            using var reader = JsonReaderWriterFactory.CreateJsonReader(Encoding.UTF8.GetBytes(line), XmlDictionaryReaderQuotas.Max);
            return XElement.Load(reader);
        }
        catch (XmlException)
        {
            return null;
        }
    }
}
