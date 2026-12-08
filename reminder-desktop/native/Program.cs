using System.Collections.Concurrent;
using System.Diagnostics;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using Microsoft.Toolkit.Uwp.Notifications;
using Microsoft.Win32;
using Windows.UI.Notifications;

namespace ChronosToastBridge;

internal sealed record Command(string Cmd, string? Key = null, long Generation = 0,
    string? Title = null, string? Body = null, bool Update = false,
    bool Enabled = false, string? Launcher = null);
internal sealed record Event(string Kind, string? Action = null, string? Key = null,
    long Generation = 0, string? Message = null);
internal sealed record TrackedToast(string Key, long Generation, DateTimeOffset ShownAt);

internal static class Program
{
    private const string Group = "chronos-reminder";
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string PreferenceKey = @"Software\ChronosReminders";
    private const string RunName = "ChronosReminders";
    private static readonly JsonSerializerOptions JsonOptions = new(JsonSerializerDefaults.Web);
    private static readonly ConcurrentDictionary<string, TrackedToast> Tracked = new(StringComparer.Ordinal);
    private static readonly ConcurrentDictionary<string, long> ProgrammaticRemoval = new(StringComparer.Ordinal);
    private static readonly object OutputLock = new();
    private static readonly object TrackedLock = new();
    private static string? launcherPath;
    private static bool bridgeMode;
    private static Event? coldActivation;

    [STAThread]
    private static async Task<int> Main(string[] args)
    {
        if (args.Length == 4 && args[0] == "--apply-update") return WindowsUpdate.Run(args);

        try
        {
            bridgeMode = args.Contains("--bridge", StringComparer.Ordinal);
            if (bridgeMode)
            {
                var launcherIndex = Array.IndexOf(args, "--launcher");
                launcherPath = launcherIndex >= 0 && launcherIndex + 1 < args.Length
                    ? Path.GetFullPath(args[launcherIndex + 1]) : ReadLauncherPath();
                if (launcherPath is not null) SaveLauncherPath(launcherPath);
            }

            ToastNotificationManagerCompat.OnActivated += OnToastActivated;
            _ = ToastNotificationManagerCompat.CreateToastNotifier();

            if (args.Contains("--remove-autostart", StringComparer.Ordinal))
            {
                SetAutoStart(false, null);
                return 0;
            }
            if (args.Contains("--cleanup-notifications", StringComparer.Ordinal))
            {
                ToastNotificationManagerCompat.Uninstall();
                SetAutoStart(false, null);
                Registry.CurrentUser.DeleteSubKeyTree(PreferenceKey, throwOnMissingSubKey: false);
                if (File.Exists(LauncherFile)) File.Delete(LauncherFile);
                if (File.Exists(TrackedFile)) File.Delete(TrackedFile);
                return 0;
            }

            if (args.Contains("-ToastActivated", StringComparer.Ordinal))
            {
                for (var i = 0; i < 30 && coldActivation is null; i++) await Task.Delay(100);
                if (coldActivation is not null) LaunchClient(coldActivation);
                return 0;
            }

            if (CanRegisterAutoStart(launcherPath) && (!HasAutoStartPreference() || IsAutoStartEnabled()))
                SetAutoStart(true, launcherPath);
            SystemEvents.PowerModeChanged += OnPowerModeChanged;
            SystemEvents.SessionSwitch += OnSessionSwitch;
            LoadTracked();
            await RunBridgeAsync();
            return 0;
        }
        catch (Exception error)
        {
            WriteEvent(new Event("error", Message: error.GetType().Name));
            return 1;
        }
    }

    private static async Task RunBridgeAsync()
    {
        using var cancellation = new CancellationTokenSource();
        var monitor = MonitorHistoryAsync(cancellation.Token);
        string? line;
        while ((line = await Console.In.ReadLineAsync()) is not null)
        {
            if (string.IsNullOrWhiteSpace(line)) continue;
            try
            {
                var command = JsonSerializer.Deserialize<Command>(line, JsonOptions)
                    ?? throw new InvalidDataException("Missing bridge command");
                switch (command.Cmd)
                {
                    case "show":
                        if (!string.IsNullOrEmpty(command.Key)) Show(command);
                        break;
                    case "remove":
                        if (!string.IsNullOrEmpty(command.Key)) Remove(command.Key, command.Generation);
                        break;
                    case "autostart":
                        if (command.Launcher is not null) launcherPath = Path.GetFullPath(command.Launcher);
                        if (command.Enabled && !CanRegisterAutoStart(launcherPath))
                            throw new InvalidOperationException("Login startup requires the packaged Ackbell launcher");
                        SetAutoStart(command.Enabled, launcherPath);
                        WriteEvent(new Event("autostart", Action: command.Enabled ? "enabled" : "disabled"));
                        break;
                    case "status":
                        foreach (var record in Tracked.Values)
                            WriteEvent(new Event("tracked", Key: record.Key, Generation: record.Generation));
                        WriteEvent(new Event("autostart", Action: IsAutoStartEnabled() ? "enabled" : "disabled"));
                        break;
                    case "shutdown":
                        cancellation.Cancel();
                        try { await monitor; } catch (OperationCanceledException) { }
                        return;
                    default:
                        throw new InvalidDataException("Unknown bridge command");
                }
            }
            catch (Exception error)
            {
                WriteEvent(new Event("error", Message: error.GetType().Name));
            }
        }
        cancellation.Cancel();
        try { await monitor; } catch (OperationCanceledException) { }
    }

    private static void Show(Command command)
    {
        var key = command.Key!;
        var tag = TagFor(key);
        var active = ToastNotificationManagerCompat.History.GetHistory()
            .Any(toast => toast.Tag == tag && toast.Group == Group);
        var hadPrevious = Tracked.TryGetValue(tag, out var previous);
        Tracked[tag] = new TrackedToast(key, command.Generation, DateTimeOffset.UtcNow);
        PersistTracked();
        if (active && !command.Update && hadPrevious && previous!.Generation == command.Generation) return;

        var generation = command.Generation.ToString(System.Globalization.CultureInfo.InvariantCulture);
        var toastContent = new ToastContentBuilder()
            .AddArgument("action", "open")
            .AddArgument("key", key)
            .AddArgument("generation", generation)
            .AddText(command.Title ?? "提醒")
            .AddText(command.Body ?? string.Empty)
            .AddButton(new ToastButton()
                .SetContent("已读")
                .AddArgument("action", "read")
                .AddArgument("key", key)
                .AddArgument("generation", generation));

        toastContent.Show(notification =>
        {
            notification.Tag = tag;
            notification.Group = Group;
            notification.ExpirationTime = DateTimeOffset.Now.AddDays(3);
            notification.Dismissed += (sender, args) =>
            {
                if (ProgrammaticRemoval.TryGetValue(tag, out var suppressedGeneration) &&
                    suppressedGeneration == command.Generation)
                {
                    ProgrammaticRemoval.TryRemove(tag, out _);
                    if (Tracked.TryGetValue(tag, out var suppressedTracked) &&
                        suppressedTracked.Generation == command.Generation)
                    {
                        Tracked.TryRemove(tag, out _);
                        PersistTracked();
                    }
                    return;
                }
                if (args.Reason == ToastDismissalReason.UserCanceled &&
                    Tracked.TryGetValue(tag, out var tracked) && tracked.Generation == command.Generation)
                {
                    Tracked.TryRemove(tag, out _);
                    PersistTracked();
                    WriteEvent(new Event("dismissed", Key: tracked.Key, Generation: tracked.Generation));
                }
            };
        });
    }

    private static void Remove(string key, long generation)
    {
        var tag = TagFor(key);
        if (Tracked.TryGetValue(tag, out var current) && current.Generation > generation) return;
        ProgrammaticRemoval[tag] = generation;
        Tracked.TryRemove(tag, out _);
        PersistTracked();
        ToastNotificationManagerCompat.History.Remove(tag, Group);
        _ = Task.Delay(TimeSpan.FromSeconds(5)).ContinueWith(completedTask =>
        {
            if (ProgrammaticRemoval.TryGetValue(tag, out var pending) && pending == generation)
                ProgrammaticRemoval.TryRemove(tag, out _);
        }, TaskScheduler.Default);
    }

    private static async Task MonitorHistoryAsync(CancellationToken cancellationToken)
    {
        using var timer = new PeriodicTimer(TimeSpan.FromSeconds(1));
        while (await timer.WaitForNextTickAsync(cancellationToken))
        {
            try
            {
                var active = ToastNotificationManagerCompat.History.GetHistory()
                    .Select(toast => toast.Tag)
                    .ToHashSet(StringComparer.Ordinal);
                foreach (var pair in Tracked)
                {
                    if (DateTimeOffset.UtcNow - pair.Value.ShownAt < TimeSpan.FromSeconds(5)) continue;
                    if (active.Contains(pair.Key)) continue;
                    if (ProgrammaticRemoval.TryRemove(pair.Key, out var suppressedGeneration) &&
                        suppressedGeneration == pair.Value.Generation) continue;
                    if (Tracked.TryRemove(pair.Key, out var tracked))
                    {
                        PersistTracked();
                        WriteEvent(new Event("dismissed", Key: tracked.Key, Generation: tracked.Generation));
                    }
                }
            }
            catch (Exception error)
            {
                WriteEvent(new Event("error", Message: error.GetType().Name));
            }
        }
    }

    private static void OnToastActivated(ToastNotificationActivatedEventArgsCompat args)
    {
        var values = ToastArguments.Parse(args.Argument);
        if (!values.TryGetValue("action", out var action) ||
            !values.TryGetValue("key", out var key) ||
            !values.TryGetValue("generation", out var generationText) ||
            !long.TryParse(generationText, System.Globalization.NumberStyles.None,
                System.Globalization.CultureInfo.InvariantCulture, out var generation)) return;
        var activation = new Event("activated", action, key, generation);
        if (bridgeMode) WriteEvent(activation);
        else coldActivation = activation;
    }

    private static void LaunchClient(Event activation)
    {
        var target = launcherPath ?? ReadLauncherPath();
        if (target is null || !File.Exists(target)) return;
        var payload = Convert.ToBase64String(Encoding.UTF8.GetBytes(JsonSerializer.Serialize(activation, JsonOptions)));
        var start = new ProcessStartInfo(target) { UseShellExecute = false };
        start.ArgumentList.Add("--toast-activation");
        start.ArgumentList.Add(payload);
        start.Environment["CHRONOS_DATA_DIR"] = DataDirectory;
        Process.Start(start);
    }

    private static void OnPowerModeChanged(object? sender, PowerModeChangedEventArgs args)
    {
        if (args.Mode == PowerModes.Resume) WriteEvent(new Event("resume"));
    }

    private static void OnSessionSwitch(object? sender, SessionSwitchEventArgs args)
    {
        if (args.Reason is SessionSwitchReason.SessionUnlock or SessionSwitchReason.SessionLogon)
            WriteEvent(new Event("resume"));
    }

    private static string TagFor(string key) =>
        Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(key)))[..16].ToLowerInvariant();

    private static void WriteEvent(Event message)
    {
        lock (OutputLock)
        {
            Console.Out.WriteLine(JsonSerializer.Serialize(message, JsonOptions));
            Console.Out.Flush();
        }
    }

    private static string DataDirectory
    {
        get
        {
            var configured = Environment.GetEnvironmentVariable("CHRONOS_DATA_DIR");
            if (!string.IsNullOrWhiteSpace(configured)) return Path.GetFullPath(configured);
            using var preferences = Registry.CurrentUser.OpenSubKey(PreferenceKey, writable: false);
            if (preferences?.GetValue("DataDirectory") is string saved && !string.IsNullOrWhiteSpace(saved))
                return Path.GetFullPath(saved);
            return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "ChronosReminders", "data");
        }
    }
    private static string StateDirectory => Path.Combine(DataDirectory, "native");

    private static string LauncherFile => Path.Combine(StateDirectory, "launcher.txt");
    private static string TrackedFile => Path.Combine(StateDirectory, "notifications.json");

    private static void LoadTracked()
    {
        try
        {
            if (!File.Exists(TrackedFile)) return;
            var saved = JsonSerializer.Deserialize<Dictionary<string, TrackedToast>>(
                File.ReadAllText(TrackedFile, Encoding.UTF8), JsonOptions);
            if (saved is null) return;
            foreach (var pair in saved) Tracked[pair.Key] = pair.Value;
        }
        catch (Exception error) { WriteEvent(new Event("error", Message: $"通知状态读取失败：{error.GetType().Name}")); }
    }

    private static void PersistTracked()
    {
        lock (TrackedLock)
        {
            Directory.CreateDirectory(StateDirectory);
            var temporary = TrackedFile + ".tmp";
            File.WriteAllText(temporary, JsonSerializer.Serialize(
                Tracked.ToDictionary(pair => pair.Key, pair => pair.Value, StringComparer.Ordinal), JsonOptions), Encoding.UTF8);
            File.Move(temporary, TrackedFile, overwrite: true);
        }
    }

    private static void SaveLauncherPath(string path)
    {
        Directory.CreateDirectory(StateDirectory);
        File.WriteAllText(LauncherFile, path, Encoding.UTF8);
        using var preferences = Registry.CurrentUser.CreateSubKey(PreferenceKey, writable: true);
        preferences.SetValue("DataDirectory", DataDirectory, RegistryValueKind.String);
    }

    private static string? ReadLauncherPath()
    {
        try { return File.Exists(LauncherFile) ? File.ReadAllText(LauncherFile, Encoding.UTF8).Trim() : null; }
        catch { return null; }
    }


    private static bool CanRegisterAutoStart(string? path) =>
        path is not null && !string.Equals(Path.GetFileName(path), "java.exe", StringComparison.OrdinalIgnoreCase)
            && !string.Equals(Path.GetFileName(path), "javaw.exe", StringComparison.OrdinalIgnoreCase);

    private static bool HasAutoStartPreference()
    {
        using var key = Registry.CurrentUser.OpenSubKey(PreferenceKey, writable: false);
        return key?.GetValue("AutoStartConfigured") is int configured && configured == 1;
    }

    private static bool IsAutoStartEnabled()
    {
        using var key = Registry.CurrentUser.OpenSubKey(RunKey, writable: false);
        return key?.GetValue(RunName) is string command && !string.IsNullOrWhiteSpace(command);
    }

    private static void SetAutoStart(bool enabled, string? executable)
    {
        using var preference = Registry.CurrentUser.CreateSubKey(PreferenceKey, writable: true);
        preference.SetValue("AutoStartConfigured", 1, RegistryValueKind.DWord);
        using var key = Registry.CurrentUser.CreateSubKey(RunKey, writable: true);
        if (!enabled || string.IsNullOrWhiteSpace(executable))
        {
            key.DeleteValue(RunName, throwOnMissingValue: false);
            return;
        }
        key.SetValue(RunName, $"\"{Path.GetFullPath(executable)}\" --background", RegistryValueKind.String);
    }
}
