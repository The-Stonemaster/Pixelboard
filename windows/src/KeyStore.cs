using System;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;

namespace Pixelboard;

/// <summary>Keeps the key for updates in the settings, encrypted for this Windows account.</summary>
public sealed class KeyStore(Settings settings)
{
    public string Key
    {
        get
        {
            try
            {
                var data = Convert.FromBase64String(settings["updateKey"] ?? "");
                return data.Length == 0 ? "" : Encoding.ASCII.GetString(ProtectedData.Unprotect(data, null, DataProtectionScope.CurrentUser));
            }
            catch (Exception e) when (e is FormatException or CryptographicException) // settings from another computer
            {
                return "";
            }
        }
        set
        {
            settings["updateKey"] = Convert.ToBase64String(ProtectedData.Protect(Encoding.ASCII.GetBytes(value), null, DataProtectionScope.CurrentUser));
            settings.Save();
        }
    }

    /// <summary>After "Später" the program asks again a week later.</summary>
    public void Postpone()
    {
        settings["askForKey"] = DateTime.Today.AddDays(7).ToString("yyyy-MM-dd", CultureInfo.InvariantCulture);
        settings.Save();
    }

    public bool MayAsk =>
        !DateTime.TryParseExact(settings["askForKey"], "yyyy-MM-dd", CultureInfo.InvariantCulture, DateTimeStyles.None, out var day) || DateTime.Today >= day;
}
