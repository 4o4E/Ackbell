using ChronosToastBridge;

RunCase(null);
RunCase("runtime");
RunCase("launch");
Console.WriteLine("Windows update passed: replacement and two rollback paths.");

static void RunCase(string? fault)
{
    var root = Directory.CreateTempSubdirectory("ackbell-update-test-").FullName;
    try
    {
        var stage = Path.Combine(root, "stage");
        var next = Path.Combine(stage, "next");
        var files = new[] { "app/main.jar", "runtime/jvm.dll", "Ackbell.exe" };
        Write(root, "reminders.db", "data");
        foreach (var file in files)
        {
            Write(root, file, "old");
            if (fault != "runtime" || !file.StartsWith("runtime/")) Write(next, file, "new");
        }
        bool launched = false;
        try
        {
            WindowsUpdate.Replace(root, stage, () =>
            {
                launched = true;
                foreach (var file in files) Verify(root, file, "new");
                if (fault == "launch") throw new IOException("simulated start failure");
            });
            if (fault is not null) throw new Exception("Update should have failed");
        }
        catch (IOException) when (fault is not null) { }
        if (launched != (fault != "runtime")) throw new Exception("Launcher called at the wrong time");
        foreach (var file in files) Verify(root, file, fault is null ? "new" : "old");
        Verify(root, "reminders.db", "data");
    }
    finally { Directory.Delete(root, recursive: true); }
}

static void Write(string root, string relative, string value)
{
    var path = Path.Combine(root, relative);
    Directory.CreateDirectory(Path.GetDirectoryName(path)!);
    File.WriteAllText(path, value);
}

static void Verify(string root, string relative, string expected)
{
    if (File.ReadAllText(Path.Combine(root, relative)) != expected) throw new Exception($"{relative}: expected {expected}");
}
