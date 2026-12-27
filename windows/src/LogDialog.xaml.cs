using System;
using System.Reflection;
using System.Runtime.InteropServices;
using System.Windows;

namespace Pixelboard;

public partial class LogDialog : Window
{
    public LogDialog(string log)
    {
        InitializeComponent();
        DarkTitleBar.Apply(this);
        Lines.Text = log.Length == 0 ? "Noch keine Einträge." : log;
        Lines.ScrollToEnd();
    }

    /// <summary>The user wants to enter a new key for updates.</summary>
    public bool ChangeKey { get; private set; }

    private void OnKey(object sender, RoutedEventArgs e)
    {
        ChangeKey = true;
        Close();
    }

    private void OnCopy(object sender, RoutedEventArgs e)
    {
        var version = Assembly.GetExecutingAssembly().GetName().Version.ToString(3);
        try
        {
            Clipboard.SetDataObject($"Pixelboard für Windows {version}, {Environment.OSVersion.VersionString}\r\n{Lines.Text}", true);
            CopyButton.Content = "Kopiert";
        }
        catch (ExternalException) // another program holds the clipboard
        {
            CopyButton.Content = "Noch einmal versuchen";
        }
    }
}
