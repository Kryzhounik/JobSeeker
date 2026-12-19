using System;
using System.Diagnostics;
using System.IO;
using System.Web.Script.Serialization;

internal static class LauncherSnapshotSmoke
{
    private static int Main(string[] args)
    {
        string fixture = Path.Combine(Path.GetTempPath(), "SeekerLauncherSmoke-" + Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(fixture);
        string published = Path.Combine(fixture, "published.jar");
        string next = Path.Combine(fixture, "next.jar");
        string first = null;
        string second = null;
        try
        {
            File.WriteAllText(next, "first build");
            Publish(args[0], next, published, true);
            first = SeekerLauncher.CreateRuntimeJar(published);
            using (FileStream reader = new FileStream(published, FileMode.Open, FileAccess.Read,
                    FileShare.ReadWrite | FileShare.Delete))
            {
                File.WriteAllText(next, "second build with different bytes");
                Publish(args[0], next, published, true);
                using (StreamReader text = new StreamReader(reader))
                {
                    Check(text.ReadToEnd() == "first build", "Publish changed an already-open archive");
                }
            }
            second = SeekerLauncher.CreateRuntimeJar(published);
            Check(first != second, "Launches shared a runtime path");
            Check(File.ReadAllText(first) == "first build", "Old launch changed after publish");
            Check(File.ReadAllText(second) == "second build with different bytes", "New launch missed the new build");
            Publish(args[0], Path.Combine(fixture, "missing.jar"), published, false);
            Check(File.ReadAllText(published) == File.ReadAllText(second), "Failed publish damaged the last good build");
            Check(Directory.GetFiles(fixture, "*.tmp").Length == 0, "Publish left a staging file");
            SeekerLauncher.DeleteRuntimeJar(first);
            SeekerLauncher.DeleteRuntimeJar(second);
            Check(!Directory.Exists(Path.GetDirectoryName(first)), "First runtime copy was not removed");
            Check(!Directory.Exists(Path.GetDirectoryName(second)), "Second runtime copy was not removed");
            CheckUpdates(Path.Combine(fixture, "app"));
            Console.WriteLine("Launcher snapshots, update installation, atomic publish and cleanup OK");
            return 0;
        }
        catch (Exception error)
        {
            Console.Error.WriteLine(error);
            return 1;
        }
        finally
        {
            if (first != null) SeekerLauncher.DeleteRuntimeJar(first);
            if (second != null) SeekerLauncher.DeleteRuntimeJar(second);
            File.Delete(published);
            File.Delete(next);
            string previous = Path.Combine(fixture, ".runtime");
            if (Directory.Exists(previous)) Directory.Delete(previous);
            Directory.Delete(fixture);
        }
    }

    private static void CheckUpdates(string root)
    {
        try
        {
            Directory.CreateDirectory(root);
            Check(SeekerLauncher.ApplyPendingUpdate(root) == null, "Ordinary launch required an update");
            string pending = Path.Combine(root, "GUI/JavaFX/update/pending");
            string[] files = { "GUI/SeekerJobs.exe", "runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar",
                "runtime/GUI/client_data.py", "runtime/version.json" };
            foreach (string file in files) Write(root, file, "old");
            Write(root, "runtime/Driver/obsolete.py", "old module");
            Write(root, "runtime/version.json", new JavaScriptSerializer().Serialize(new {
                version = "old", files = new[] { "runtime/Driver/obsolete.py", "runtime/version.json" }
            }));
            Write(root, "Data/jobs.sqlite", "personal database");
            Write(root, "Tools/runtime.properties", "local paths");
            Write(root, "Data/Profile/resume.ini", "personal profile");
            Write(root, "GUI/client_data.py", "uncommitted source");
            Write(root, "Driver/analyzer/job_facts/extract.md", "uncommitted prompt");
            foreach (string file in files) Write(pending, file, "new");
            WriteManifest(pending, files);
            string previous = SeekerLauncher.ApplyPendingUpdate(root);
            Check(File.ReadAllText(Path.Combine(root, files[0])) == "new", "Launcher was not updated");
            Check(File.ReadAllText(Path.Combine(root, files[1])) == "new", "JAR was not updated");
            Check(File.ReadAllText(Path.Combine(root, files[2])) == "new", "Python was not updated");
            Check(!File.Exists(Path.Combine(root, "runtime/Driver/obsolete.py")), "Removed managed file remains");
            Check(File.ReadAllText(Path.Combine(root, "GUI/client_data.py")) == "uncommitted source", "Source changed");
            Check(File.ReadAllText(Path.Combine(root, "Driver/analyzer/job_facts/extract.md")) == "uncommitted prompt", "Source prompt changed");
            Check(!Directory.Exists(pending), "Applied update remained pending");
            Check(File.ReadAllText(Path.Combine(root, "Data/jobs.sqlite")) == "personal database", "Database changed");
            Check(File.ReadAllText(Path.Combine(root, "Tools/runtime.properties")) == "local paths", "Runtime paths changed");
            Check(File.ReadAllText(Path.Combine(root, "Data/Profile/resume.ini")) == "personal profile", "Profile changed");
            File.Delete(previous);

            foreach (string invalid in new[] { "Data/jobs.sqlite", "Tools/runtime.properties", "GUI/client_data.py", "Driver/analyzer/job_facts/extract.md", "../outside.txt" })
            {
                WriteManifest(pending, new[] { invalid });
                bool rejected = false;
                try { SeekerLauncher.ApplyPendingUpdate(root); }
                catch (InvalidDataException) { rejected = true; }
                Check(rejected, "Accepted forbidden update path: " + invalid);
                Check(File.ReadAllText(Path.Combine(root, files[1])) == "new", "Rejected update changed installed JAR");
            }
            WriteManifest(pending, files);
            bool incomplete = false;
            try { SeekerLauncher.ApplyPendingUpdate(root); }
            catch (InvalidDataException) { incomplete = true; }
            Check(incomplete, "Accepted an incomplete update");
        }
        finally { if (Directory.Exists(root)) Directory.Delete(root, true); }
    }

    private static void Write(string root, string relative, string value)
    {
        string file = Path.Combine(root, relative);
        Directory.CreateDirectory(Path.GetDirectoryName(file));
        File.WriteAllText(file, value);
    }

    private static void WriteManifest(string directory, string[] files)
    {
        Write(directory, "runtime/version.json", new JavaScriptSerializer().Serialize(new { version = "new", files = files }));
    }

    private static void Publish(string script, string source, string destination, bool success)
    {
        ProcessStartInfo start = new ProcessStartInfo("powershell.exe",
                "-NoProfile -NonInteractive -ExecutionPolicy Bypass -File \"" + script
                + "\" -SourcePath \"" + source + "\" -DestinationPath \"" + destination + "\"");
        start.UseShellExecute = false;
        start.CreateNoWindow = true;
        start.WindowStyle = ProcessWindowStyle.Hidden;
        start.RedirectStandardOutput = true;
        start.RedirectStandardError = true;
        using (Process process = Process.Start(start))
        {
            string output = process.StandardOutput.ReadToEnd() + process.StandardError.ReadToEnd();
            process.WaitForExit();
            Check((process.ExitCode == 0) == success, "Unexpected publish result: " + output);
        }
    }

    private static void Check(bool condition, string message)
    {
        if (!condition) throw new Exception(message);
    }
}
