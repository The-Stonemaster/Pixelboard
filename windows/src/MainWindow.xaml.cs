using System;
using System.Collections.Generic;
using System.ComponentModel;
using System.Diagnostics;
using System.Globalization;
using System.Linq;
using System.Reflection;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Threading;
using Microsoft.Win32;

namespace Pixelboard;

/// <summary>What the user picked in the search: a name, an address to recognize it and a way to connect.</summary>
public sealed class PanelChoice(string name, string address, Func<Action, ILink> createLink)
{
    public string Name { get; } = name;
    public string Address { get; } = address;
    public Func<Action, ILink> CreateLink { get; } = createLink;
}

/// <summary>Lets the user pick a panel. Gets the owner window, the address used last and the log.</summary>
public delegate PanelChoice? PanelPicker(Window owner, string? lastAddress, Action<string> log);

public partial class MainWindow : Window
{
    private static readonly int[] PaletteColors =
    [
        0xFF0000, 0xFF6A00, 0xFFD000, 0x7CFF00, 0x00C832, 0x00E5C8, 0x00A2FF, 0x0032FF,
        0x7A00FF, 0xFF00D4, 0xFF7AA8, 0x8A4B1F, 0xFFD9B0, 0xFFFFFF, 0x808080,
    ];

    private readonly Panel panel;
    private readonly Settings settings;
    private readonly PanelPicker pickPanel;
    private readonly Drawing drawing = new();
    private readonly List<Button> swatches = [];
    private readonly Button customSwatch;
    private readonly DispatcherTimer toastTimer = new() { Interval = TimeSpan.FromSeconds(3) };
    private readonly DispatcherTimer brightnessTimer = new() { Interval = TimeSpan.FromMilliseconds(200) };
    private int color = PaletteColors[0];
    private int customColor = 0x7FD1FF;
    private bool screenOn = true;

    public MainWindow(Panel panel, Settings settings, PanelPicker pickPanel)
    {
        this.panel = panel;
        this.settings = settings;
        this.pickPanel = pickPanel;
        InitializeComponent();
        DarkTitleBar.Apply(this);

        drawing.Restore(settings["drawing"]);
        if (int.TryParse(settings["custom"], NumberStyles.HexNumber, CultureInfo.InvariantCulture, out var saved)) customColor = saved & 0xFFFFFF;
        Canvas.Pixels = drawing.Pixels;
        Canvas.StrokeStarted += StartStroke;
        Canvas.StrokeMoved += (from, to) => { if (Fill.IsChecked != true) Paint(Drawing.Line(from, to)); };

        foreach (var c in PaletteColors) swatches.Add(AddSwatch($"Farbe #{c:X6}", () => PickColor(c)));
        customSwatch = AddSwatch("Eigene Farbe", EditCustomColor);
        customSwatch.Content = "+";
        ShowColors();
        foreach (var animation in Animation.All) AddAnimation(animation);

        toastTimer.Tick += (_, _) => { toastTimer.Stop(); Toast.Visibility = Visibility.Collapsed; };
        brightnessTimer.Tick += (_, _) => { brightnessTimer.Stop(); panel.SetBrightness((int)Brightness.Value); };
        panel.StateChanged += ShowState;
        panel.Noticed += ShowNotice;
        ShowState();
    }

    protected override void OnClosing(CancelEventArgs e)
    {
        base.OnClosing(e);
        SaveSettings();
        panel.Disconnect();
    }

    private void SaveSettings()
    {
        settings["drawing"] = drawing.Serialize();
        settings["custom"] = customColor.ToString("x6");
        settings.Save();
    }

    // Drawing

    private bool IsLive => Live.IsChecked == true;

    private void StartStroke(int index)
    {
        drawing.Remember();
        if (Fill.IsChecked == true) PixelsChanged(drawing.Fill(index, color), color);
        else Paint([index]);
    }

    private void Paint(List<int> indices)
    {
        var c = Eraser.IsChecked == true ? 0 : color;
        var changed = indices.Where(i => drawing.Pixels[i] != c).ToList();
        foreach (var i in changed) drawing.Pixels[i] = c;
        PixelsChanged(changed, c);
    }

    private void PixelsChanged(List<int> changed, int c)
    {
        if (changed.Count == 0) return;
        if (IsLive) panel.SetPixels(changed, c);
        DrawingChanged();
    }

    private void DrawingReplaced()
    {
        if (IsLive) panel.Show(drawing.Pixels, live: true, silent: true);
        DrawingChanged();
    }

    private void DrawingChanged()
    {
        Canvas.InvalidateVisual();
        CommandManager.InvalidateRequerySuggested();
    }

    private void OnCanUndo(object sender, CanExecuteRoutedEventArgs e) => e.CanExecute = drawing.CanUndo;

    private void OnUndo(object sender, ExecutedRoutedEventArgs e)
    {
        drawing.Undo();
        DrawingReplaced();
    }

    private void OnClear(object sender, RoutedEventArgs e)
    {
        drawing.Remember();
        drawing.Replace(new int[Protocol.Pixels]);
        DrawingReplaced();
    }

    // Colors

    private Button AddSwatch(string name, Action action)
    {
        var swatch = new Button { Style = (Style)FindResource("Swatch"), ToolTip = name };
        AutomationProperties.SetName(swatch, name);
        swatch.Click += (_, _) => action();
        Palette.Children.Add(swatch);
        return swatch;
    }

    private void PickColor(int c)
    {
        color = c;
        if (Eraser.IsChecked == true) Pen.IsChecked = true;
        ShowColors();
    }

    private void ShowColors()
    {
        for (var i = 0; i < swatches.Count; i++) ShowSwatch(swatches[i], PaletteColors[i], color == PaletteColors[i]);
        ShowSwatch(customSwatch, customColor, !PaletteColors.Contains(color));
        var c = customColor.ToColor();
        customSwatch.Foreground = 0.299 * c.R + 0.587 * c.G + 0.114 * c.B > 140 ? Brushes.Black : Brushes.White;
    }

    private static void ShowSwatch(Button swatch, int c, bool selected)
    {
        swatch.Background = new SolidColorBrush(c.ToColor());
        swatch.BorderThickness = new Thickness(selected ? 3 : 0);
    }

    private void EditCustomColor()
    {
        var dialog = new ColorDialog(customColor) { Owner = this };
        if (dialog.ShowDialog() != true) return;
        customColor = dialog.Color;
        PickColor(customColor);
    }

    // Pictures

    private async void OnLoad(object sender, RoutedEventArgs e)
    {
        var dialog = new OpenFileDialog
        {
            Title = "Bild laden",
            Filter = "Bilder|*.png;*.jpg;*.jpeg;*.gif;*.bmp;*.webp;*.heic;*.tif;*.tiff;*.ico|Alle Dateien|*.*",
        };
        if (dialog.ShowDialog(this) == true) await LoadPicture(dialog.FileName);
    }

    internal async Task LoadPicture(string path)
    {
        Picture picture;
        try
        {
            picture = await Task.Run(() => Picture.Load(path));
        }
        catch (Exception e) // broken files end in several kinds of exceptions
        {
            panel.Log($"Bild nicht lesbar: {e.Message}");
            ShowToast("Das Bild konnte nicht geöffnet werden.");
            return;
        }
        var crop = true;
        if (picture.Width != picture.Height)
        {
            var dialog = new CropDialog { Owner = this };
            if (dialog.ShowDialog() != true) return;
            crop = dialog.Crop;
        }
        drawing.Remember();
        drawing.Replace(Drawing.Scale(picture.Pixels, picture.Width, picture.Height, crop));
        DrawingReplaced();
    }

    // Panel

    private void OnConnect(object sender, RoutedEventArgs e)
    {
        if (panel.State != Panel.Status.Disconnected)
        {
            panel.Disconnect();
            return;
        }
        if (pickPanel(this, settings["panel"], panel.Log) is not { } choice) return;
        settings["panel"] = choice.Address;
        SaveSettings();
        panel.Connect(choice.Name, choice.CreateLink);
    }

    private void OnSend(object sender, RoutedEventArgs e) => panel.Show(drawing.Pixels, IsLive);

    // without live the panel leaves its drawing mode, sending the picture again keeps it visible
    private void OnLive(object sender, RoutedEventArgs e) => panel.Show(drawing.Pixels, IsLive, silent: true);

    private void OnScreen(object sender, RoutedEventArgs e)
    {
        screenOn = !screenOn;
        ShowScreen();
        panel.SetScreen(screenOn);
    }

    private void ShowScreen() => ScreenButton.Content = screenOn ? "Panel aus" : "Panel an";

    /// <summary>Waits until the slider rests, the panel does not need every step.</summary>
    private void OnBrightness(object sender, RoutedPropertyChangedEventArgs<double> e)
    {
        brightnessTimer.Stop();
        if (panel?.State == Panel.Status.Connected) brightnessTimer.Start();
    }

    private void AddAnimation(Animation animation)
    {
        var frames = animation.Frames();
        var preview = new PixelGrid { Width = 84, Height = 84 };
        preview.Play(frames, animation.FrameMs);
        var content = new StackPanel { Margin = new Thickness(0, 7, 0, 6) };
        content.Children.Add(preview);
        content.Children.Add(new TextBlock
        {
            Text = animation.Title, FontSize = 11, Margin = new Thickness(0, 5, 0, 0), TextAlignment = TextAlignment.Center,
        });
        var tile = new Button
        {
            Content = content, Height = double.NaN, Padding = new Thickness(0), Margin = new Thickness(4),
            ToolTip = $"{animation.Title} abspielen",
        };
        AutomationProperties.SetName(tile, animation.Title);
        tile.Click += (_, _) =>
        {
            if (panel.State != Panel.Status.Connected)
            {
                ShowToast("Verbinde zuerst das Panel.");
                return;
            }
            Live.IsChecked = false; // strokes would end the animation
            panel.Play(frames, animation.FrameMs);
        };
        Animations.Children.Add(tile);
    }

    private void ShowState()
    {
        var connected = panel.State == Panel.Status.Connected;
        (StatusText.Text, ConnectButton.Content) = panel.State switch
        {
            Panel.Status.Disconnected => ("Nicht verbunden", "Verbinden"),
            Panel.Status.Connecting => ("Verbinde …", "Abbrechen"),
            _ => (panel.Info switch
            {
                { Locked: true } => "Verbunden, aber das Panel ist mit einem Passwort geschützt",
                { Is16x16: false } => "Verbunden, aber das Panel meldet eine andere Größe als 16x16",
                _ => $"Verbunden mit {panel.Name}",
            }, "Trennen"),
        };
        ConnectButton.Tag = panel.State == Panel.Status.Disconnected ? "primary" : null;
        SendButton.Tag = connected ? "primary" : null;
        foreach (var control in new Control[] { SendButton, Live, ScreenButton, Brightness }) control.IsEnabled = connected;
        if (!connected)
        {
            Live.IsChecked = false;
            screenOn = true;
        }
        ShowScreen();
    }

    private void ShowNotice(Panel.Notice notice) => ShowToast(notice switch
    {
        Panel.Notice.Sent => "Gesendet",
        Panel.Notice.SentPixels => "Pixel für Pixel gesendet",
        Panel.Notice.ConnectFailed => "Verbindung fehlgeschlagen. Schließ die iDotMatrix-App und die Pixelboard-App auf dem Handy und versuch es noch einmal.",
        Panel.Notice.Lost => "Verbindung verloren",
        _ => "Senden fehlgeschlagen. Details stehen im Protokoll.",
    });

    private void ShowToast(string text)
    {
        ToastText.Text = text;
        Toast.Visibility = Visibility.Visible;
        toastTimer.Stop();
        toastTimer.Interval = TimeSpan.FromSeconds(text.Length > 40 ? 7 : 3);
        toastTimer.Start();
    }

    public void ShowError(Exception e)
    {
        panel.Log($"Unerwarteter Fehler: {e}");
        ShowToast("Da ging etwas schief. Details stehen im Protokoll.");
    }

    // Updates

    public async Task OfferUpdate(Updater updater, string program)
    {
        _ = Updater.CleanUp(program);
        Updater.Release? release;
        var installed = Assembly.GetExecutingAssembly().GetName().Version.ToString(3);
        try
        {
            release = await updater.Find(installed);
        }
        catch (Exception e) // no connection is common and no reason to bother anyone
        {
            panel.Log($"Suche nach Updates: {e.Message}");
            return;
        }
        if (release == null || !IsLoaded) return;
        panel.Log($"Version {release.Version} gefunden, installiert ist {installed}");
        if (new UpdateDialog(updater, release, program, panel.Log) { Owner = this }.ShowDialog() != true) return;
        Close(); // saves the drawing and frees the panel before the new version starts
        try
        {
            Process.Start(new ProcessStartInfo(program) { UseShellExecute = false });
        }
        catch (Win32Exception)
        {
            MessageBox.Show("Das Update ist installiert. Starte Pixelboard jetzt noch einmal.", "Pixelboard");
        }
    }

    private void OnLog(object sender, RoutedEventArgs e) => new LogDialog(panel.LogText()) { Owner = this }.ShowDialog();
}
