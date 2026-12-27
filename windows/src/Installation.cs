using System;
using System.IO;
using System.Security;
using Microsoft.Win32;

namespace Pixelboard;

/// <summary>The entry that the installer (installer.nsi) leaves in the list of installed apps.</summary>
public static class Installation
{
    private const string Key = @"Software\Microsoft\Windows\CurrentVersion\Uninstall\Pixelboard";

    /// <summary>After an update Windows would go on showing the version of the installer. A copy elsewhere changes nothing.</summary>
    public static void ShowVersion(string program, string version)
    {
        try
        {
            using var entry = Registry.CurrentUser.OpenSubKey(Key, writable: true);
            if (entry?.GetValue("InstallLocation") is not string folder) return;
            if (!string.Equals(Path.Combine(folder, Path.GetFileName(program)), program, StringComparison.OrdinalIgnoreCase)) return;
            if (entry.GetValue("DisplayVersion") as string != version) entry.SetValue("DisplayVersion", version);
        }
        catch (Exception e) when (e is IOException or UnauthorizedAccessException or SecurityException or ArgumentException)
        {
            // only the displayed number stays behind
        }
    }
}
