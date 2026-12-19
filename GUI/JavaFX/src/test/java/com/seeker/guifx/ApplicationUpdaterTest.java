package com.seeker.guifx;

import com.sun.net.httpserver.HttpServer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ApplicationUpdaterTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String VERSION = "build-new";
    private static final String ASSET_PATH = "/SeekerJobs-windows-x64.zip";

    @TempDir
    Path temp;

    @Test
    void stagesCompletePayloadWithoutChangingInstalledFiles() throws Exception {
        Path root = temp.resolve("app");
        Map<String, byte[]> files = validFiles();
        Path exe = write(root, "GUI/SeekerJobs.exe", "installed exe");
        Path jar = write(root, "runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar", "installed jar");
        Path python = write(root, "GUI/client_data.py", "installed python");
        Path data = write(root, "Data/jobs.db", "installed data");
        Path profile = write(root, "Data/Profile/settings.properties", "installed profile");

        withServer(200, zip(files), (server, releaseUrl, assetRequests) -> {
            String result = new ApplicationUpdater(root, releaseUrl).download(ignored -> { });
            Path pending = root.resolve("GUI/JavaFX/update/pending");
            assertEquals("Ready. Restart the application.", result);
            assertArrayEquals(files.get("GUI/SeekerJobs.exe"), Files.readAllBytes(pending.resolve("GUI/SeekerJobs.exe")));
            assertArrayEquals(files.get("runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar"),
                    Files.readAllBytes(pending.resolve("runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar")));
            assertArrayEquals(files.get("runtime/GUI/client_data.py"),
                    Files.readAllBytes(pending.resolve("runtime/GUI/client_data.py")));
            assertArrayEquals(files.get("runtime/version.json"), Files.readAllBytes(pending.resolve("runtime/version.json")));
            assertEquals("installed exe", Files.readString(exe));
            assertEquals("installed jar", Files.readString(jar));
            assertEquals("installed python", Files.readString(python));
            assertEquals("installed data", Files.readString(data));
            assertEquals("installed profile", Files.readString(profile));
            assertEquals(1, assetRequests.get());
            try (var paths = Files.list(pending.getParent())) {
                assertEquals(List.of(pending), paths.toList());
            }
        });
    }

    @Test
    void installedVersionSkipsAssetRequestAndStaging() throws Exception {
        Path root = temp.resolve("app");
        write(root, "runtime/version.json", manifest(VERSION, validFiles().keySet()));

        withServer(200, zip(validFiles()), (server, releaseUrl, assetRequests) -> {
            assertEquals("Already up to date.", new ApplicationUpdater(root, releaseUrl).download(ignored -> { }));
            assertEquals(0, assetRequests.get());
            assertFalse(Files.exists(root.resolve("GUI/JavaFX/update/pending")));
        });
    }

    @Test
    void existingPendingVersionSkipsSecondAssetRequest() throws Exception {
        Path root = temp.resolve("app");
        withServer(200, zip(validFiles()), (server, releaseUrl, assetRequests) -> {
            var updater = new ApplicationUpdater(root, releaseUrl);
            updater.download(ignored -> { });
            assertEquals("Ready. Restart the application.",
                    updater.download(ignored -> { }));
            assertEquals(1, assetRequests.get());
        });
    }

    @Test
    void httpErrorLeavesInstalledFilesAndNoPendingDirectory() throws Exception {
        Path root = temp.resolve("app");
        Path installed = write(root, "GUI/SeekerJobs.exe", "installed exe");

        withServer(503, new byte[0], (server, releaseUrl, assetRequests) -> {
            assertThrows(IOException.class, () -> new ApplicationUpdater(root, releaseUrl).download(ignored -> { }));
            assertEquals("installed exe", Files.readString(installed));
            assertFalse(Files.exists(root.resolve("GUI/JavaFX/update/pending")));
            assertEquals(1, assetRequests.get());
        });
    }

    @Test
    void rejectsZipPathEscapeWithoutWritingOutsidePending() throws Exception {
        Path root = temp.resolve("app");
        Map<String, byte[]> files = validFiles();
        files.put("../escaped.txt", bytes("escaped"));

        withServer(200, zip(files), (server, releaseUrl, assetRequests) -> {
            assertThrows(IOException.class, () -> new ApplicationUpdater(root, releaseUrl).download(ignored -> { }));
            assertFalse(Files.exists(temp.resolve("escaped.txt")));
            assertFalse(Files.exists(root.resolve("GUI/JavaFX/update/pending")));
        });
    }

    @Test
    void rejectsManifestFileListOrVersionMismatch() throws Exception {
        Path root = temp.resolve("app");
        Map<String, byte[]> badFiles = validFiles();
        badFiles.put("runtime/version.json", bytes(manifest(VERSION, List.of(
                "GUI/SeekerJobs.exe", "runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar", "runtime/version.json"))));
        assertInvalidPackage(root.resolve("file-list"), badFiles);

        Map<String, byte[]> wrongVersion = validFiles();
        wrongVersion.put("runtime/version.json", bytes(manifest("different-build", wrongVersion.keySet())));
        assertInvalidPackage(root.resolve("version"), wrongVersion);
    }

    @Test
    void rejectsPayloadTargetingEditableSourceTree() throws Exception {
        Map<String, byte[]> files = validFiles();
        files.put("GUI/client_data.py", bytes("overwrite source"));
        files.put("runtime/version.json", bytes(manifest(VERSION, files.keySet())));
        assertInvalidPackage(temp.resolve("source-overwrite"), files);
    }

    private void assertInvalidPackage(Path root, Map<String, byte[]> files) throws Exception {
        withServer(200, zip(files), (server, releaseUrl, assetRequests) -> {
            assertThrows(IOException.class, () -> new ApplicationUpdater(root, releaseUrl).download(ignored -> { }));
            assertFalse(Files.exists(root.resolve("GUI/JavaFX/update/pending")));
        });
    }

    private void withServer(int assetStatus, byte[] archive, ServerAction action) throws Exception {
        AtomicInteger assetRequests = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/latest", exchange -> {
            byte[] response = JSON.writeValueAsBytes(Map.of("tag_name", VERSION, "assets", List.of(Map.of(
                    "name", "SeekerJobs-windows-x64.zip", "browser_download_url",
                    "http://127.0.0.1:" + server.getAddress().getPort() + ASSET_PATH))));
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.createContext(ASSET_PATH, exchange -> {
            assetRequests.incrementAndGet();
            exchange.sendResponseHeaders(assetStatus, assetStatus == 200 ? archive.length : -1);
            if (assetStatus == 200) exchange.getResponseBody().write(archive);
            exchange.close();
        });
        server.start();
        try {
            action.run(server, URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/latest"), assetRequests);
        } finally {
            server.stop(0);
        }
    }

    private static Map<String, byte[]> validFiles() throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("GUI/SeekerJobs.exe", bytes("new exe"));
        files.put("runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar", bytes("new jar"));
        files.put("runtime/GUI/client_data.py", bytes("new python"));
        files.put("runtime/version.json", bytes(manifest(VERSION, List.of("GUI/SeekerJobs.exe",
                "runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar", "runtime/GUI/client_data.py", "runtime/version.json"))));
        return files;
    }

    private static byte[] zip(Map<String, byte[]> files) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(output)) {
            for (var file : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(file.getKey()));
                zip.write(file.getValue());
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }

    private static Path write(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    private static String manifest(String version, Iterable<String> files) throws IOException {
        List<String> names = new ArrayList<>();
        files.forEach(names::add);
        return JSON.writeValueAsString(Map.of("version", version, "files", names));
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    @FunctionalInterface
    private interface ServerAction {
        void run(HttpServer server, URI releaseUrl, AtomicInteger assetRequests) throws Exception;
    }
}
