using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Linq;
using System.Threading.Tasks;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.Advertisement;
using Windows.Devices.Radios;
using Windows.Foundation.Metadata;

namespace Pixelboard;

/// <summary>Lists panels nearby. The panel used last is picked without a click.</summary>
public partial class ScanDialog : Window
{
    private const string NothingFound =
        "Kein Panel gefunden. Ist es eingeschaltet? Das Panel lässt nur eine Verbindung zu, " +
        "also schließ die iDotMatrix-App und die Pixelboard-App auf dem Handy.";

    /// <summary>Windows 10 tells the kind of address since version 2004.</summary>
    private static readonly bool KnowsAddressType = ApiInformation.IsPropertyPresent(
        typeof(BluetoothLEAdvertisementReceivedEventArgs).FullName, "BluetoothAddressType");

    private sealed class Found(ulong address)
    {
        public ulong Address { get; } = address;
        public BluetoothAddressType? AddressType { get; set; }
        public string Name { get; set; } = "";
        public int Signal { get; set; }
        public bool IsPanel => Name.StartsWith(Protocol.NamePrefix, StringComparison.Ordinal);
    }

    private readonly string? lastAddress;
    private readonly Action<string> log;
    private readonly Dictionary<ulong, Found> found = [];
    private readonly DispatcherTimer hint = new() { Interval = TimeSpan.FromSeconds(15) };
    private BluetoothLEAdvertisementWatcher? watcher;
    private Found? picked;
    private bool closed;

    private ScanDialog(string? lastAddress, Action<string> log)
    {
        this.lastAddress = lastAddress;
        this.log = log;
        InitializeComponent();
        DarkTitleBar.Apply(this);
        hint.Tick += (_, _) =>
        {
            hint.Stop();
            if (!found.Values.Any(f => f.IsPanel)) StatusText.Text = NothingFound;
        };
        Loaded += async (_, _) => await Start();
        Closed += (_, _) => Stop();
    }

    public static PanelChoice? Pick(Window owner, string? lastAddress, Action<string> log)
    {
        var dialog = new ScanDialog(lastAddress, log) { Owner = owner };
        dialog.ShowDialog();
        if (dialog.picked is not { } panel) return null;
        return new PanelChoice(NameOf(panel), Format(panel.Address),
            onLost => new BleLink(panel.Address, panel.AddressType, log, onLost));
    }

    private async Task Start()
    {
        StatusText.Text = "Suche läuft …";
        try
        {
            var problem = await FindProblem();
            if (closed) return;
            if (problem != null)
            {
                Fail(problem);
                return;
            }
            watcher = new BluetoothLEAdvertisementWatcher { ScanningMode = BluetoothLEScanningMode.Active };
            watcher.Received += (_, e) =>
            {
                // the event object belongs to Windows, so its values are read here
                var address = e.BluetoothAddress;
                var name = e.Advertisement.LocalName;
                int signal = e.RawSignalStrengthInDBm;
                BluetoothAddressType? type = KnowsAddressType ? e.BluetoothAddressType : null;
                Dispatcher.BeginInvoke(() => OnReceived(address, type, name, signal));
            };
            watcher.Stopped += (_, e) =>
            {
                var error = e.Error;
                if (error != BluetoothError.Success) Dispatcher.BeginInvoke(() => Fail($"Die Suche wurde beendet ({error})."));
            };
            watcher.Start();
            hint.Start();
        }
        catch (Exception e) // Windows reports Bluetooth problems with many kinds of exceptions
        {
            Fail($"Die Suche konnte nicht starten: {e.Message.Trim()} (0x{e.HResult:X8})");
        }
    }

    private async Task<string?> FindProblem()
    {
        var adapter = await BluetoothAdapter.GetDefaultAsync();
        if (adapter == null)
            return "Windows findet kein Bluetooth. Der PC braucht Bluetooth LE, notfalls über einen USB-Stick ab Bluetooth 4.0.";
        log($"Bluetooth-Adapter: LE {adapter.IsLowEnergySupported}, Zentrale {adapter.IsCentralRoleSupported}");
        if (!adapter.IsLowEnergySupported || !adapter.IsCentralRoleSupported)
            return "Das Bluetooth in diesem PC kann kein Bluetooth LE. Ein USB-Stick ab Bluetooth 4.0 hilft.";
        var radio = await adapter.GetRadioAsync();
        return radio != null && radio.State != RadioState.On ? "Bluetooth ist ausgeschaltet." : null;
    }

    private void Fail(string message)
    {
        if (closed) return;
        hint.Stop();
        log(message);
        StatusText.Text = message;
        SettingsButton.Visibility = Visibility.Visible;
    }

    private void OnReceived(ulong address, BluetoothAddressType? type, string name, int signal)
    {
        if (closed) return;
        var isNew = !found.TryGetValue(address, out var device);
        if (isNew) found[address] = device = new Found(address);
        device!.Signal = signal;
        device.AddressType = type;
        var named = name.Length > 0 && name != device.Name;
        if (named)
        {
            device.Name = name;
            log($"Gefunden: {name} ({signal} dBm)");
        }
        if (!isNew && !named) return;
        if (device.IsPanel && Format(address) == lastAddress) Choose(device);
        else Refresh();
    }

    private void Refresh()
    {
        Devices.Children.Clear();
        foreach (var device in found.Values.Where(f => f.IsPanel || ShowAll.IsChecked == true)
                     .OrderByDescending(f => f.IsPanel).ThenByDescending(f => f.Name.Length > 0).ThenByDescending(f => f.Signal))
        {
            var row = new Button
            {
                Content = $"{NameOf(device)}   {Format(device.Address)}, {device.Signal} dBm", Margin = new Thickness(0, 0, 8, 8),
            };
            row.Click += (_, _) => Choose(device);
            Devices.Children.Add(row);
        }
    }

    private void Choose(Found device)
    {
        picked = device;
        Close();
    }

    private void Stop()
    {
        closed = true;
        hint.Stop();
        if (watcher?.Status == BluetoothLEAdvertisementWatcherStatus.Started) watcher.Stop();
    }

    private void OnShowAll(object sender, RoutedEventArgs e) => Refresh();

    private void OnSettings(object sender, RoutedEventArgs e)
    {
        Process.Start("ms-settings:bluetooth")?.Dispose();
        Close();
    }

    private static string NameOf(Found device) => device.Name.Length > 0 ? device.Name : "Ohne Namen";

    private static string Format(ulong address) =>
        string.Join(":", BitConverter.GetBytes(address).Take(6).Reverse().Select(b => b.ToString("X2")));
}
