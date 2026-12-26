using System;
using System.IO;
using System.Reflection;
using System.Windows;

namespace Pixelboard;

public partial class App : Application
{
    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);
        var folder = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "Pixelboard");
        var window = new MainWindow(new Panel(), new Settings(Path.Combine(folder, "settings.txt")), ScanDialog.Pick);
        DispatcherUnhandledException += (_, args) =>
        {
            window.ShowError(args.Exception);
            args.Handled = true;
        };
        window.Show();
        _ = window.OfferUpdate(new Updater(), Assembly.GetExecutingAssembly().Location);
    }
}
