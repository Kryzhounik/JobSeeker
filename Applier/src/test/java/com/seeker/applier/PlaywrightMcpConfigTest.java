package com.seeker.applier;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.seeker.browser.ManagedBrowser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PlaywrightMcpConfigTest {
    @TempDir
    Path root;

    @Test
    void preparesRequiredPlaywrightMcpOverrideFromInstalledScript() throws Exception {
        Path script = root.resolve("Applier/node_modules/@playwright/mcp/cli.js");
        Files.createDirectories(script.getParent());
        Files.createFile(script);

        String config = new ApplierRunner(root).playwrightMcpConfig();

        String quotedScript = new ObjectMapper().writeValueAsString(script.toAbsolutePath().normalize().toString());
        assertTrue(config.contains("mcp_servers.playwright={"));
        assertTrue(config.contains("command = \"node\""));
        assertTrue(config.contains("args = [" + quotedScript + ", \"--cdp-endpoint\", "
                + new ObjectMapper().writeValueAsString(ManagedBrowser.CDP_ENDPOINT) + "]"));
        assertTrue(config.contains("default_tools_approval_mode = \"approve\""));
        assertTrue(config.contains("required = true"));
        assertTrue(config.contains("startup_timeout_sec = 45"));
    }

    @Test
    void reportsInstallCommandWhenPlaywrightMcpScriptIsMissing() {
        IOException error = assertThrows(IOException.class, () -> new ApplierRunner(root).playwrightMcpConfig());

        assertTrue(error.getMessage().contains("npm ci --prefix Applier"));
    }

    @Test
    void transportsMcpArgsThroughUtf8JsonFileToPythonBoundary() throws Exception {
        Path fixture = root.resolve("project with spaces and ünicode");
        Path script = fixture.resolve("Applier/node_modules/@playwright/mcp/cli.js");
        Files.createDirectories(script.getParent());
        Files.createFile(script);

        ApplierRunner runner = new ApplierRunner(fixture);
        Path argsFile = root.resolve("args file.json");
        runner.writePlaywrightMcpArgs(argsFile);
        List<String> expected = List.of("--config", runner.playwrightMcpConfig());

        Path moduleDirectory = Path.of(System.getProperty("user.dir")).toAbsolutePath().normalize();
        Path repositoryRoot = moduleDirectory.getParent();
        Path probe = root.resolve("probe.py");
        Files.writeString(probe, """
                import importlib.util, json, sys
                from pathlib import Path
                source = Path(sys.argv[1])
                del sys.argv[1]
                sys.path.insert(0, str(source.parents[2]))
                sys.path.insert(0, str(source.parent.parent))
                spec = importlib.util.spec_from_file_location("metrics_proxy_under_test", source)
                module = importlib.util.module_from_spec(spec)
                spec.loader.exec_module(module)
                from types import SimpleNamespace
                module.run = lambda **kwargs: SimpleNamespace(
                    exit_code=0,
                    final_message=json.dumps({"args": kwargs["codex_args"]}),
                    errors=[])
                module.main()
                """, StandardCharsets.UTF_8);
        Path input = root.resolve("input ü.json");
        Path instruction = root.resolve("instruction.md");
        Path schema = root.resolve("schema.json");
        Files.writeString(input, "{}", StandardCharsets.UTF_8);
        Files.writeString(instruction, "instruction", StandardCharsets.UTF_8);
        Files.writeString(schema, "{}", StandardCharsets.UTF_8);

        Process process = new ProcessBuilder("python", probe.toString(),
                repositoryRoot.resolve("Driver/codex_proxy/metrics_proxy.py").toString(),
                "--run-id", "windows-quoting-regression", "--operation", "test",
                "--instruction", instruction.toString(), "--input", input.toString(),
                "--output-schema", schema.toString(), "--codex-args-file", argsFile.toString())
                .directory(fixture.toFile())
                .redirectErrorStream(true)
                .start();
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "Python boundary probe timed out");
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertEquals(0, process.exitValue(), output);
        assertEquals(Map.of("args", expected), new ObjectMapper().readValue(output, Map.class));
    }
}
