using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices.WindowsRuntime;
using System.Threading;
using System.Threading.Tasks;
using Windows.Devices.Bluetooth;
using Windows.Devices.Bluetooth.GenericAttributeProfile;
using Windows.Foundation;

namespace Pixelboard;

/// <summary>One Bluetooth LE connection through Windows. Everything but <see cref="Close"/> belongs on a background thread.</summary>
public sealed class BleLink(ulong address, BluetoothAddressType? addressType, Action<string> log, Action onLost) : ILink
{
    private const int MaxPacket = 509;
    private static readonly Guid CommandId = new("0000fa02-0000-1000-8000-00805f9b34fb");
    private static readonly Guid MessageId = new("0000fa03-0000-1000-8000-00805f9b34fb");

    private readonly object gate = new();
    private readonly CancellationTokenSource closing = new();
    private readonly BlockingCollection<byte[]> received = [];

    /// <summary>Windows only disconnects once all of these are disposed.</summary>
    private readonly List<IDisposable> resources = [];
    private BluetoothLEDevice? device;
    private GattSession? session;
    private GattCharacteristic? command;
    private GattCharacteristic? messages;
    private bool ready;

    public void Connect()
    {
        device = Keep(Wait(addressType is { } type
                ? BluetoothLEDevice.FromBluetoothAddressAsync(address, type)
                : BluetoothLEDevice.FromBluetoothAddressAsync(address), "Gerät öffnen", 10_000)
            ?? throw new IOException("Windows findet das Gerät nicht mehr"));
        device.ConnectionStatusChanged += OnConnectionStatusChanged;
        session = Keep(Wait(GattSession.FromDeviceIdAsync(device.BluetoothDeviceId), "Sitzung öffnen", 10_000));
        if (session.CanMaintainConnection) session.MaintainConnection = true;

        // reading the services is what makes Windows connect
        var result = Wait(device.GetGattServicesAsync(BluetoothCacheMode.Uncached), "Dienste lesen", 25_000);
        Check(result.Status, result.ProtocolError, "Dienste lesen");
        foreach (var service in result.Services) Keep(service);
        foreach (var service in result.Services)
        {
            // Windows keeps some services for itself, they are not needed here
            var found = Wait(service.GetCharacteristicsAsync(BluetoothCacheMode.Uncached), "Merkmale lesen", 15_000);
            if (found.Status != GattCommunicationStatus.Success) continue;
            command ??= found.Characteristics.FirstOrDefault(c => c.Uuid == CommandId);
            messages ??= found.Characteristics.FirstOrDefault(c => c.Uuid == MessageId);
            if (command != null && messages != null) break;
        }
        if (command == null)
            throw new IOException($"kein iDotMatrix-Panel, Dienste: {string.Join(", ", result.Services.Select(s => s.Uuid))}");
        if (messages != null) Subscribe(messages);
        else log("Kein Rückkanal vorhanden");
        log($"Bereit, MTU {session.MaxPduSize}, Schreiben: {command.CharacteristicProperties}");
        lock (gate)
        {
            if (closing.IsCancellationRequested) throw new IOException("getrennt");
            ready = true;
        }
    }

    private void Subscribe(GattCharacteristic c)
    {
        c.ValueChanged += OnMessage;
        var how = c.CharacteristicProperties.HasFlag(GattCharacteristicProperties.Notify)
            ? GattClientCharacteristicConfigurationDescriptorValue.Notify
            : GattClientCharacteristicConfigurationDescriptorValue.Indicate;
        var result = Wait(c.WriteClientCharacteristicConfigurationDescriptorWithResultAsync(how), "Rückkanal", 10_000);
        Check(result.Status, result.ProtocolError, "Rückkanal");
    }

    public void Write(byte[] data)
    {
        log($"> {Protocol.Hex(data)}");
        if (command == null || session == null) throw new IOException("nicht verbunden");
        var withResponse = command.CharacteristicProperties.HasFlag(GattCharacteristicProperties.Write);
        var option = withResponse ? GattWriteOption.WriteWithResponse : GattWriteOption.WriteWithoutResponse;
        var packet = Math.Min(session.MaxPduSize - 3, MaxPacket);
        for (var start = 0; start < data.Length; start += packet)
        {
            var part = data.AsBuffer(start, Math.Min(packet, data.Length - start));
            var result = Wait(command.WriteValueWithResultAsync(part, option), "Schreiben", 8_000);
            Check(result.Status, result.ProtocolError, "Schreiben");
            if (!withResponse) Thread.Sleep(20);
        }
    }

    public byte[]? Receive(int timeoutMs)
    {
        try
        {
            return received.TryTake(out var message, timeoutMs, closing.Token) ? message : null;
        }
        catch (OperationCanceledException)
        {
            throw new IOException("getrennt");
        }
    }

    public void ClearReceived()
    {
        while (received.TryTake(out _)) { }
    }

    public void Close()
    {
        lock (gate)
        {
            if (closing.IsCancellationRequested) return;
            ready = false;
            closing.Cancel();
        }
        // Windows may block here while it still calls one of the event handlers
        Task.Run(() =>
        {
            List<IDisposable> open;
            lock (resources)
            {
                open = Enumerable.Reverse(resources).ToList();
                resources.Clear();
            }
            Quietly(() => { if (messages != null) messages.ValueChanged -= OnMessage; });
            Quietly(() => { if (device != null) device.ConnectionStatusChanged -= OnConnectionStatusChanged; });
            Quietly(() => { if (session is { CanMaintainConnection: true }) session.MaintainConnection = false; });
            foreach (var resource in open) Quietly(resource.Dispose);
        });
    }

    private void Quietly(Action action)
    {
        try
        {
            action();
        }
        catch (Exception e) // the connection is gone either way
        {
            log($"Beim Trennen: {e.Message}");
        }
    }

    private void OnConnectionStatusChanged(BluetoothLEDevice sender, object args)
    {
        var status = sender.ConnectionStatus;
        log($"Verbindungsstatus {status}");
        bool lost;
        lock (gate) lost = ready && status == BluetoothConnectionStatus.Disconnected;
        if (!lost) return;
        Close();
        onLost();
    }

    private void OnMessage(GattCharacteristic sender, GattValueChangedEventArgs args)
    {
        var value = args.CharacteristicValue.ToArray();
        log($"< {Protocol.Hex(value)}");
        received.Add(value);
    }

    private T Keep<T>(T resource) where T : IDisposable
    {
        lock (gate)
        {
            if (!closing.IsCancellationRequested)
            {
                lock (resources) resources.Add(resource);
                return resource;
            }
        }
        resource.Dispose();
        throw new IOException("getrennt");
    }

    private T Wait<T>(IAsyncOperation<T> operation, string name, int timeoutMs)
    {
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(closing.Token);
        timeout.CancelAfter(timeoutMs);
        try
        {
            return operation.AsTask(timeout.Token).GetAwaiter().GetResult();
        }
        catch (OperationCanceledException)
        {
            throw new IOException(closing.IsCancellationRequested ? "getrennt" : $"{name}: keine Antwort");
        }
        catch (Exception e) // Windows errors come as many types, the number helps to look them up
        {
            throw new IOException($"{name}: {e.Message.Trim()} (0x{e.HResult:X8})", e);
        }
    }

    private static void Check(GattCommunicationStatus status, byte? protocolError, string name)
    {
        if (status == GattCommunicationStatus.Success) return;
        throw new IOException($"{name}: {status}{(protocolError is { } error ? $" (0x{error:X2})" : "")}");
    }
}
