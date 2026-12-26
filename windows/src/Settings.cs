using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;

namespace Pixelboard;

/// <summary>Small values that survive a restart, one "key=value" for each line.</summary>
public sealed class Settings
{
    private readonly string path;
    private readonly Dictionary<string, string> values = [];

    public Settings(string path)
    {
        this.path = path;
        if (!File.Exists(path)) return;
        try
        {
            foreach (var parts in File.ReadAllLines(path).Select(l => l.Split(['='], 2)).Where(p => p.Length == 2))
                values[parts[0]] = parts[1];
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // start with the defaults
        }
    }

    public string? this[string key]
    {
        get => values.TryGetValue(key, out var value) ? value : null;
        set => values[key] = value ?? "";
    }

    public void Save()
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path)!);
            File.WriteAllLines(path, values.Select(v => $"{v.Key}={v.Value}"));
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException)
        {
            // losing the last drawing is no reason to fail
        }
    }
}
