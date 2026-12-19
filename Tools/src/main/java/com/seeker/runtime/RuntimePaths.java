package com.seeker.runtime;

import java.nio.file.Path;

/** Separates packaged resources from the installation's writable home. */
public final class RuntimePaths {
    private RuntimePaths() { }

    public static Path resource(Path home, String relative) {
        String runtime = System.getProperty("seeker.runtime.root");
        return (runtime == null ? home : Path.of(runtime)).resolve(relative);
    }

    public static Path pythonModulePath(Path path) {
        String home = System.getenv("SEEKER_HOME");
        if (home == null || System.getProperty("seeker.runtime.root") == null) return path;
        Path base = Path.of(home).toAbsolutePath().normalize();
        Path absolute = path.toAbsolutePath().normalize();
        return absolute.startsWith(base) ? resource(base, base.relativize(absolute).toString()) : path;
    }
}
