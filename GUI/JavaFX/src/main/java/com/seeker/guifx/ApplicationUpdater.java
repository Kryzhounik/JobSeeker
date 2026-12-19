package com.seeker.guifx;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.ZipInputStream;

final class ApplicationUpdater {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path root;
    private final URI releaseUrl;

    ApplicationUpdater(Path root) {
        this(root, URI.create("https://api.github.com/repos/Kryzhounik/JobSeeker/releases/latest"));
    }

    ApplicationUpdater(Path root, URI releaseUrl) {
        this.root = root;
        this.releaseUrl = releaseUrl;
    }

    String download(Consumer<String> progress) throws Exception {
        progress.accept("Checking for updates...");
        try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
                .connectTimeout(Duration.ofSeconds(20)).build()) {
            Release release;
            try (var body = request(client, releaseUrl)) {
                release = JSON.readValue(body, Release.class);
            }
            Path updates = root.resolve("GUI/JavaFX/update");
            Path pending = updates.resolve("pending");
            if (isVersion(root.resolve("runtime"), release.tag())) return "Already up to date.";
            if (isVersion(pending.resolve("runtime"), release.tag())) return "Ready. Restart the application.";
            Asset asset = release.assets().stream()
                    .filter(item -> "SeekerJobs-windows-x64.zip".equals(item.name())).findFirst()
                    .orElseThrow(() -> new IOException("The release has no Windows package."));
            Files.createDirectories(updates);
            Path staging = Files.createTempDirectory(updates, "download-");
            try {
                progress.accept("Downloading update...");
                Path archive = staging.resolve("package.zip");
                try (var body = request(client, URI.create(asset.url()))) {
                    Files.copy(body, archive);
                }
                progress.accept("Preparing update...");
                unpack(archive, staging.resolve("package"), release.tag());
                deleteTree(pending);
                Files.move(staging.resolve("package"), pending);
            } finally {
                deleteTree(staging);
            }
            return "Ready. Restart the application.";
        }
    }

    private static java.io.InputStream request(HttpClient client, URI url) throws Exception {
        var request = HttpRequest.newBuilder(url).timeout(Duration.ofMinutes(10))
                .header("User-Agent", "SeekerJobs-Updater").GET().build();
        var response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() == 200) return response.body();
        response.body().close();
        throw new IOException("Update download failed: HTTP " + response.statusCode());
    }

    private static boolean isVersion(Path directory, String version) throws IOException {
        Path file = directory.resolve("version.json");
        return Files.isRegularFile(file) && version.equals(JSON.readValue(file.toFile(), Version.class).version());
    }

    private static void unpack(Path archive, Path directory, String expectedVersion) throws IOException {
        var extracted = new HashSet<String>();
        try (var zip = new ZipInputStream(Files.newInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String name = entry.getName().replace('\\', '/');
                Path target = directory.resolve(name).normalize();
                if (!target.startsWith(directory) || name.contains(":")
                        || !(name.startsWith("runtime/") || name.equals("GUI/SeekerJobs.exe")
                             || entry.isDirectory() && name.equals("GUI/")))
                    throw new IOException("Invalid update path: " + name);
                if (entry.isDirectory()) continue;
                Files.createDirectories(target.getParent());
                Files.copy(zip, target);
                extracted.add(name);
            }
        }
        Version version = JSON.readValue(directory.resolve("runtime/version.json").toFile(), Version.class);
        if (!expectedVersion.equals(version.version()) || version.files() == null
                || !extracted.equals(new HashSet<>(version.files()))
                || !extracted.containsAll(List.of("GUI/SeekerJobs.exe",
                        "runtime/GUI/JavaFX/dist/seeker-gui-javafx.jar", "runtime/version.json"))) {
            throw new IOException("Update package does not match its version manifest.");
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        if (!Files.exists(directory)) return;
        try (var files = Files.walk(directory)) {
            for (Path file : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Release(@JsonProperty("tag_name") String tag, List<Asset> assets) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Asset(String name, @JsonProperty("browser_download_url") String url) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Version(String version, List<String> files) { }
}
