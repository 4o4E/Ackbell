using System.Diagnostics;
using System.Runtime.InteropServices;

namespace ChronosToastBridge;

internal static class WindowsUpdate
{
    private static readonly string[] Managed = ["app", "runtime", "Ackbell.exe"];

    internal static int Run(string[] args)
    {
        var root = Path.GetFullPath(args[2]);
        var stage = Path.GetFullPath(args[3]);
        try
        {
            using var running = FindProcess(int.Parse(args[1]));
            if (running is not null && !running.WaitForExit(30_000))
                throw new IOException("Ackbell 尚未退出，未替换程序文件。");
            try { Replace(root, stage, () => Start(root)); }
            catch (Exception updateError)
            {
                if (File.Exists(Path.Combine(root, "Ackbell.exe"))) Start(root);
                throw new IOException(updateError.Message, updateError);
            }
            Directory.Delete(stage, recursive: true);
            return 0;
        }
        catch (Exception error)
        {
            MessageBoxW(0, $"{error.Message}\n更新文件目录：{stage}", "Ackbell 更新", 0x10);
            return 1;
        }
    }

    private static Process? FindProcess(int id)
    {
        try { return Process.GetProcessById(id); }
        catch (ArgumentException) { return null; }
    }

    internal static void Replace(string root, string stage, Action launch)
    {
        var next = Path.Combine(stage, "next");
        var previous = Path.Combine(stage, "previous");
        Directory.CreateDirectory(previous);
        var oldMoved = new Stack<string>();
        var newMoved = new Stack<string>();
        try
        {
            foreach (var name in Managed)
            {
                Move(root, previous, name);
                oldMoved.Push(name);
                Move(next, root, name);
                newMoved.Push(name);
            }
            launch();
        }
        catch (Exception error)
        {
            try
            {
                while (newMoved.TryPop(out var name)) Move(root, next, name);
                while (oldMoved.TryPop(out var name)) Move(previous, root, name);
            }
            catch (Exception rollback)
            {
                throw new IOException($"自动恢复未完成，原程序文件保留在 {previous}：{rollback.Message}", error);
            }
            throw;
        }
    }

    private static void Move(string from, string to, string name)
    {
        var source = Path.Combine(from, name);
        var destination = Path.Combine(to, name);
        if (name == "Ackbell.exe") File.Move(source, destination);
        else Directory.Move(source, destination);
    }

    private static void Start(string root)
    {
        using var process = Process.Start(new ProcessStartInfo(Path.Combine(root, "Ackbell.exe")) { WorkingDirectory = root });
        if (process is null) throw new IOException("无法启动 Ackbell");
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode, ExactSpelling = true)]
    private static extern int MessageBoxW(nint window, string text, string caption, uint type);
}
