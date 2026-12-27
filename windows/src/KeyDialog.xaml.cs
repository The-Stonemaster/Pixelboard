using System;
using System.ComponentModel;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Windows;

namespace Pixelboard;

/// <summary>
/// Asks for the key for updates. A key copied on GitHub is already in the field when the user comes back.
/// The result is true once a working key is saved.
/// </summary>
public partial class KeyDialog : Window
{
    /// <summary>Name, one year and read access are filled in. The repositories have to be picked there.</summary>
    private const string Create = "https://github.com/settings/personal-access-tokens/new?name=Update-Schluessel&expires_in=366&contents=read";

    private readonly Updater updater;
    private readonly KeyStore store;
    private readonly Action<string> log;
    private string offered = "";

    public KeyDialog(string heading, Updater updater, KeyStore store, Action<string> log)
    {
        this.updater = updater;
        this.store = store;
        this.log = log;
        InitializeComponent();
        DarkTitleBar.Apply(this);
        Heading.Text = heading;
    }

    public static string Explain(Refusal refusal) => refusal switch
    {
        Refusal.NoKey => "Updates brauchen einen Schlüssel",
        Refusal.UnknownKey => "Der Update-Schlüssel ist abgelaufen oder ungültig",
        _ => "Der Update-Schlüssel darf Pixelboard nicht lesen",
    };

    protected override void OnActivated(EventArgs e)
    {
        base.OnActivated(e);
        try
        {
            var text = Clipboard.ContainsText() ? Clipboard.GetText().Trim() : "";
            if (!text.StartsWith("github_pat_", StringComparison.Ordinal) || text == offered) return;
            offered = text;
            Field.Password = text;
            Status.Text = "Kopierter Schlüssel übernommen.";
        }
        catch (ExternalException)
        {
            // another program holds the clipboard, the key can still be pasted
        }
    }

    private void OnChanged(object sender, RoutedEventArgs e)
    {
        SaveButton.IsEnabled = Field.Password.Trim().Length > 0;
        Status.Text = "";
    }

    private void OnOpen(object sender, RoutedEventArgs e)
    {
        try
        {
            Process.Start(new ProcessStartInfo(Create) { UseShellExecute = true });
        }
        catch (Win32Exception)
        {
            Status.Text = "Der Browser ließ sich nicht öffnen.";
        }
    }

    private async void OnSave(object sender, RoutedEventArgs e)
    {
        var key = Field.Password.Trim();
        SaveButton.IsEnabled = false;
        Status.Text = "Prüfe …";
        try
        {
            var expires = await updater.Test(key);
            if (!IsLoaded) return; // closed in the meantime
            store.Key = key;
            updater.Key = key;
            log($"Update-Schlüssel gespeichert, gültig bis {expires?.ToString("dd.MM.yyyy") ?? "unbekannt"}");
            DialogResult = true;
        }
        catch (Exception error) // network and encryption end in many kinds of exceptions
        {
            if (!IsLoaded) return;
            Status.Text = error is NoAccessException refused
                ? refused.Refusal == Refusal.UnknownKey
                    ? "GitHub kennt diesen Schlüssel nicht. Kopier ihn noch einmal vollständig."
                    : "Der Schlüssel darf Pixelboard nicht lesen. Wähl auf GitHub bei „Only select repositories“ auch Pixelboard aus."
                : "Das hat nicht geklappt. Prüf die Internetverbindung und versuch es noch einmal.";
            if (error is not NoAccessException) log($"Update-Schlüssel nicht gespeichert: {error.Message}");
            SaveButton.IsEnabled = true;
        }
    }
}
