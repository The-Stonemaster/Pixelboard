using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Threading;

namespace Pixelboard;

/// <summary>
/// The panel as the user interface sees it. Create and call it on the user interface thread, the work runs in the
/// background and the events come back on the user interface thread.
/// </summary>
public sealed class Panel
{
    public enum Status { Disconnected, Connecting, Connected }

    public enum Notice { Sent, SentPixels, ConnectFailed, Lost, SendFailed }

    public Status State { get; private set; }
    public string Name { get; private set; } = "";
    public Protocol.DeviceInfo? Info { get; private set; }

    public event Action? StateChanged;
    public event Action<Notice>? Noticed;

    /// <summary>The panel shows something new: the frames and the time for each.</summary>
    public event Action<IReadOnlyList<int[]>, int>? Displayed;

    private readonly SynchronizationContext ui = SynchronizationContext.Current
        ?? throw new InvalidOperationException("needs the user interface thread");
    private readonly BlockingCollection<Action> work = [];
    private readonly Queue<string> lines = new();
    private readonly Dictionary<int, int> pendingPixels = [];

    /// <summary>Counts connections, so that late results of an old one are ignored.</summary>
    private volatile int session;
    private volatile ILink? link;
    private PanelClient? client; // worker thread only
    private int[] screen = new int[Protocol.Pixels]; // worker thread only

    public Panel() => new Thread(() =>
    {
        foreach (var action in work.GetConsumingEnumerable()) action();
    }) { IsBackground = true, Name = "Panel" }.Start();

    /// <param name="createLink">Gets an action to call when a working connection breaks.</param>
    public void Connect(string name, Func<Action, ILink> createLink)
    {
        Disconnect();
        var id = session;
        SetState(Status.Connecting);
        work.Add(() =>
        {
            for (var attempt = 1; attempt <= 3; attempt++)
            {
                if (id != session) return;
                Log($"Verbinde mit {name}, Versuch {attempt}");
                var current = createLink(() => ui.Post(_ => Lost(id), null));
                link = current;
                try
                {
                    if (id != session) throw new OperationCanceledException("abgebrochen");
                    current.Connect();
                    var panel = new PanelClient(current, Log);
                    var info = panel.ReadDeviceInfo();
                    Log($"Geräteinfo: {info?.ToString() ?? "keine Antwort"}");
                    client = panel;
                    screen = new int[Protocol.Pixels];
                    ui.Post(_ =>
                    {
                        if (id != session) return;
                        Name = name;
                        Info = info;
                        SetState(Status.Connected);
                    }, null);
                    return;
                }
                catch (Exception e) // Windows reports Bluetooth problems with many kinds of exceptions
                {
                    Log($"Fehler: {e.Message}");
                    current.Close();
                    Thread.Sleep(700);
                }
            }
            ui.Post(_ =>
            {
                if (id != session) return;
                SetState(Status.Disconnected);
                Noticed?.Invoke(Notice.ConnectFailed);
            }, null);
        });
    }

    public void Disconnect()
    {
        session++;
        link?.Close();
        link = null;
        lock (pendingPixels) pendingPixels.Clear();
        work.Add(() => client = null);
        SetState(Status.Disconnected);
    }

    public void Show(int[] pixels, bool live, bool silent = false)
    {
        var copy = (int[])pixels.Clone();
        // the whole picture replaces single pixels that still wait
        lock (pendingPixels) pendingPixels.Clear();
        Run(c =>
        {
            var result = c.Show(copy, live);
            Display([copy], 0);
            if (!silent) Notify(result == PanelClient.SendResult.Uploaded ? Notice.Sent : Notice.SentPixels);
        });
    }

    public void Play(IReadOnlyList<int[]> frames, int frameMs)
    {
        lock (pendingPixels) pendingPixels.Clear();
        Run(c =>
        {
            c.Play(GifEncoder.Encode(frames, frameMs));
            Display(frames, frameMs);
            Notify(Notice.Sent);
        });
    }

    /// <summary>Paints pixels while drawing. Pixels that pile up during a transfer go out together.</summary>
    public void SetPixels(IEnumerable<int> indices, int color)
    {
        bool idle;
        lock (pendingPixels)
        {
            idle = pendingPixels.Count == 0;
            foreach (var i in indices) pendingPixels[i] = color;
        }
        if (idle) Run(c =>
        {
            List<KeyValuePair<int, int>> batch;
            lock (pendingPixels)
            {
                batch = pendingPixels.ToList();
                pendingPixels.Clear();
            }
            if (batch.Count == 0) return;
            c.SetPixels(batch);
            var changed = (int[])screen.Clone();
            foreach (var pixel in batch) changed[pixel.Key] = pixel.Value;
            Display([changed], 0);
        });
    }

    public void SetBrightness(int percent) => Run(c => c.SetBrightness(percent));

    public void SetScreen(bool on) => Run(c => c.SetScreen(on));

    public string LogText()
    {
        lock (lines) return string.Join(Environment.NewLine, lines);
    }

    public void Log(string line)
    {
        lock (lines)
        {
            lines.Enqueue($"{DateTime.Now:HH:mm:ss.fff} {line}");
            while (lines.Count > 400) lines.Dequeue();
        }
    }

    private void Run(Action<PanelClient> action)
    {
        var id = session;
        work.Add(() =>
        {
            if (client == null || id != session) return;
            try
            {
                action(client);
            }
            catch (Exception e) // see Connect
            {
                Log($"Fehler: {e.Message}");
                if (id == session) Notify(Notice.SendFailed);
            }
        });
    }

    private void Lost(int id)
    {
        if (id != session) return;
        Disconnect();
        Noticed?.Invoke(Notice.Lost);
    }

    private void Display(IReadOnlyList<int[]> frames, int frameMs)
    {
        screen = frames[0];
        var id = session;
        ui.Post(_ =>
        {
            if (id == session) Displayed?.Invoke(frames, frameMs);
        }, null);
    }

    private void Notify(Notice notice) => ui.Post(_ => Noticed?.Invoke(notice), null);

    private void SetState(Status state)
    {
        State = state;
        StateChanged?.Invoke();
    }
}
