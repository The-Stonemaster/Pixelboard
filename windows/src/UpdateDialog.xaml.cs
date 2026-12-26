using System;
using System.ComponentModel;
using System.Threading;
using System.Windows;

namespace Pixelboard;

/// <summary>Offers a new version. The result is true once the program file is replaced and only a restart is missing.</summary>
public partial class UpdateDialog : Window
{
    private readonly Updater updater;
    private readonly Updater.Release release;
    private readonly string program;
    private readonly Action<string> log;
    private readonly CancellationTokenSource cancel = new();

    public UpdateDialog(Updater updater, Updater.Release release, string program, Action<string> log)
    {
        this.updater = updater;
        this.release = release;
        this.program = program;
        this.log = log;
        InitializeComponent();
        DarkTitleBar.Apply(this);
        Heading.Text = $"Version {release.Version} ist da";
        Notes.Text = release.Notes;
    }

    protected override void OnClosing(CancelEventArgs e)
    {
        base.OnClosing(e);
        cancel.Cancel();
    }

    private async void OnUpdate(object sender, RoutedEventArgs e)
    {
        UpdateButton.IsEnabled = false;
        LaterButton.Content = "Abbrechen";
        Show("Lade Update …");
        try
        {
            var progress = new Progress<int>(percent => { if (!UpdateButton.IsEnabled) Show($"Lade Update … {percent} %"); });
            await updater.Download(release, Updater.NewFile(program), progress, cancel.Token);
            if (cancel.IsCancellationRequested) return;
            Updater.Replace(program);
            DialogResult = true;
        }
        catch (Exception error) // network, disk and virus scanners end in many kinds of exceptions
        {
            if (cancel.IsCancellationRequested) return;
            log($"Update fehlgeschlagen: {error.Message}");
            Show(error is UnauthorizedAccessException
                ? "Pixelboard darf in seinem Ordner nichts ändern. Verschieb die Datei zum Beispiel auf den Desktop und versuch es noch einmal."
                : "Das Update hat nicht geklappt. Details stehen im Protokoll.");
            UpdateButton.IsEnabled = true;
            UpdateButton.Content = "Noch einmal";
            LaterButton.Content = "Schließen";
        }
    }

    private void Show(string text)
    {
        Status.Text = text;
        Status.Visibility = Visibility.Visible;
    }
}
