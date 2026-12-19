using System;
using System.Diagnostics;
using System.IO;
using System.Collections.Generic;
using System.Web.Script.Serialization;
using System.Windows.Forms;

internal static class SeekerLauncher
{
    [STAThread]
    private static int Main()
    {
        string guiDirectory = AppDomain.CurrentDomain.BaseDirectory;
        string directory = Path.Combine(guiDirectory, "JavaFX");
        string root = Path.GetFullPath(Path.Combine(guiDirectory, ".."));
        string runtime = Path.Combine(root, "runtime");
        string jar = Path.Combine(runtime, "GUI", "JavaFX", "dist", "seeker-gui-javafx.jar");
        string runId = DateTime.UtcNow.ToString("yyyyMMdd-HHmmss") + "-" + Guid.NewGuid().ToString("N");
        string log = Path.Combine(directory, "logs", "launch-" + runId + ".log");
        string runtimeJar = null;
        string previousLauncher = null;

        try
        {
            previousLauncher = ApplyPendingUpdate(root);
            string javaHomeFile = Path.Combine(directory, "java-home.txt");
            string javaHome = File.Exists(javaHomeFile)
                    ? File.ReadAllText(javaHomeFile).Trim()
                    : Environment.GetEnvironmentVariable("JAVA_HOME");
            string javaw = Path.Combine(javaHome ?? "", "bin", "javaw.exe");
            if (!File.Exists(javaw))
            {
                throw new FileNotFoundException("Java runtime not found: " + javaw
                        + ". Set JAVA_HOME or configure GUI/JavaFX/java-home.txt for Java 21.");
            }

            Directory.CreateDirectory(Path.GetDirectoryName(log));
            using (StreamWriter writer = new StreamWriter(log, true))
            {
                writer.AutoFlush = true;
                writer.WriteLine("--- " + DateTime.Now.ToString("u") + " ---");
                runtimeJar = CreateRuntimeJar(jar);
                ProcessStartInfo start = new ProcessStartInfo(javaw,
                        "-Dseeker.runtime.root=" + Quote(runtime) + " -jar " + Quote(runtimeJar));
                start.WorkingDirectory = root;
                start.EnvironmentVariables["SEEKER_HOME"] = root;
                start.EnvironmentVariables["PYTHONPATH"] = runtime + ";" + Path.Combine(runtime, "Driver");
                int exitCode = RunLogged(start, writer);
                if (exitCode != 0)
                {
                    MessageBox.Show("JavaFX exited with code " + exitCode
                            + ". See " + log, "Seeker Jobs", MessageBoxButtons.OK,
                            MessageBoxIcon.Error);
                }
                return exitCode;
            }
        }
        catch (Exception error)
        {
            MessageBox.Show(error.Message + "\nSee " + log, "Seeker Jobs", MessageBoxButtons.OK,
                    MessageBoxIcon.Error);
            return 1;
        }
        finally
        {
            if (runtimeJar != null) DeleteRuntimeJar(runtimeJar);
            if (previousLauncher != null)
            {
                try { File.Delete(previousLauncher); }
                catch (IOException) { }
                catch (UnauthorizedAccessException) { }
            }
        }
    }

    internal sealed class UpdateManifest
    {
        public UpdateManifest() { }
        public string version { get; set; }
        public string[] files { get; set; }
    }

    internal static string ApplyPendingUpdate(string root)
    {
        string updates = Path.Combine(root, "GUI", "JavaFX", "update");
        string pending = Path.Combine(updates, "pending");
        if (!Directory.Exists(pending)) return null;
        JavaScriptSerializer json = new JavaScriptSerializer();
        UpdateManifest manifest = json.Deserialize<UpdateManifest>(File.ReadAllText(Path.Combine(pending, "runtime", "version.json")));
        if (manifest == null || String.IsNullOrWhiteSpace(manifest.version) || manifest.files == null)
            throw new InvalidDataException("Invalid update manifest.");
        HashSet<string> files = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (string relative in manifest.files)
        {
            ManagedPath(root, relative);
            if (!files.Add(relative) || !File.Exists(ManagedPath(pending, relative)))
                throw new InvalidDataException("Missing or duplicate update file: " + relative);
        }
        if (!files.Contains("runtime/version.json") || !files.Contains("GUI/SeekerJobs.exe")
                || !files.Contains("runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar"))
            throw new InvalidDataException("Incomplete application update.");

        string installedVersion = Path.Combine(root, "runtime", "version.json");
        List<string> obsolete = new List<string>();
        if (File.Exists(installedVersion))
        {
            UpdateManifest old = json.Deserialize<UpdateManifest>(File.ReadAllText(installedVersion));
            foreach (string relative in old.files)
                if (!files.Contains(relative)) obsolete.Add(ManagedPath(root, relative));
        }
        foreach (string relative in manifest.files)
        {
            if (relative == "runtime/version.json" || relative == "GUI/SeekerJobs.exe") continue;
            string destination = ManagedPath(root, relative);
            Directory.CreateDirectory(Path.GetDirectoryName(destination));
            File.Copy(ManagedPath(pending, relative), destination, true);
        }
        foreach (string file in obsolete) File.Delete(file);
        string launcher = ManagedPath(root, "GUI/SeekerJobs.exe");
        string replacement = ManagedPath(pending, "GUI/SeekerJobs.exe");
        string previous = null;
        if (File.Exists(launcher))
        {
            previous = Path.Combine(updates, "previous-" + Guid.NewGuid().ToString("N") + ".exe");
            File.Replace(replacement, launcher, previous);
        }
        else File.Move(replacement, launcher);
        File.Copy(Path.Combine(pending, "runtime", "version.json"), installedVersion, true);
        Directory.Delete(pending, true);
        return previous;
    }

    private static string ManagedPath(string root, string relative)
    {
        if (String.IsNullOrWhiteSpace(relative) || relative.Contains("\\") || relative.Contains(":")
                || relative.StartsWith("/") || Array.Exists(relative.Split('/'),
                    part => part.Length == 0 || part.TrimEnd(' ', '.') != part))
            throw new InvalidDataException("Invalid update path: " + relative);
        bool managed = relative == "GUI/SeekerJobs.exe" || relative == "runtime/version.json"
                || relative == "runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar" || relative == "runtime/GUI/client_data.py"
                || relative.StartsWith("runtime/Driver/", StringComparison.Ordinal)
                || relative.StartsWith("runtime/Tools/", StringComparison.Ordinal)
                || relative.StartsWith("runtime/Applier/", StringComparison.Ordinal)
                || relative.StartsWith("runtime/EasyReasoning/", StringComparison.Ordinal)
                || relative.StartsWith("runtime/Profile/Template/", StringComparison.Ordinal)
                || relative.StartsWith("runtime/defaults/", StringComparison.Ordinal);
        if (!managed || relative.Equals("runtime/Tools/runtime.properties", StringComparison.OrdinalIgnoreCase)
                || relative.StartsWith("runtime/Driver/collector/config/", StringComparison.OrdinalIgnoreCase)
                || relative.StartsWith("runtime/Driver/collector/deprecated_agent_collection/", StringComparison.OrdinalIgnoreCase)
                || relative.Equals("runtime/Driver/codex_proxy/config.ini", StringComparison.OrdinalIgnoreCase)
                || relative.Equals("runtime/Driver/analyzer/config/execution.ini", StringComparison.OrdinalIgnoreCase)
                || relative.Equals("runtime/EasyReasoning/easy-reasoning.properties", StringComparison.OrdinalIgnoreCase))
            throw new InvalidDataException("Update cannot replace local configuration: " + relative);
        return Path.Combine(root, relative.Replace('/', Path.DirectorySeparatorChar));
    }

    private static int RunLogged(ProcessStartInfo start, TextWriter log)
    {
        start.UseShellExecute = false;
        start.CreateNoWindow = true;
        start.WindowStyle = ProcessWindowStyle.Hidden;
        start.RedirectStandardOutput = true;
        start.RedirectStandardError = true;
        object logLock = new object();
        using (Process process = new Process())
        {
            process.StartInfo = start;
            process.OutputDataReceived += (sender, data) => {
                if (data.Data != null) lock (logLock) log.WriteLine(data.Data);
            };
            process.ErrorDataReceived += (sender, data) => {
                if (data.Data != null) lock (logLock) log.WriteLine(data.Data);
            };
            process.Start();
            process.BeginOutputReadLine();
            process.BeginErrorReadLine();
            process.WaitForExit();
            return process.ExitCode;
        }
    }

    internal static string CreateRuntimeJar(string source)
    {
        string runDirectory = Path.Combine(Path.GetTempPath(), "SeekerJobs", Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(runDirectory);
        string copy = Path.Combine(runDirectory, "seeker-gui-javafx.jar");
        try
        {
            // An atomic publish may rename the source while this handle reads the previous build.
            using (FileStream input = new FileStream(source, FileMode.Open, FileAccess.Read,
                    FileShare.ReadWrite | FileShare.Delete))
            using (FileStream output = new FileStream(copy, FileMode.CreateNew, FileAccess.Write))
            {
                input.CopyTo(output);
            }
            return copy;
        }
        catch
        {
            DeleteRuntimeJar(copy);
            throw;
        }
    }

    internal static void DeleteRuntimeJar(string jar)
    {
        try
        {
            File.Delete(jar);
            Directory.Delete(Path.GetDirectoryName(jar));
        }
        catch (IOException) { }
        catch (UnauthorizedAccessException) { }
    }

    private static string Quote(string value)
    {
        return "\"" + value.Replace("\"", "\\\"") + "\"";
    }
}
