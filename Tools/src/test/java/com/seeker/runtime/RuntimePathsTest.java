package com.seeker.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RuntimePathsTest {
    private static final String RUNTIME_ROOT = "seeker.runtime.root";

    @TempDir
    Path tempDir;

    @Test
    void usesHomeWhenRuntimeRootIsNotConfigured() {
        withRuntimeRoot(null, () -> assertEquals(
                tempDir.resolve("home").resolve("assets/file.dat"),
                RuntimePaths.resource(tempDir.resolve("home"), "assets/file.dat")));
    }

    @Test
    void usesConfiguredRuntimeRootIndependentlyOfHome() {
        Path home = tempDir.resolve("home");
        Path runtime = tempDir.resolve("runtime");
        withRuntimeRoot(runtime.toString(), () -> assertEquals(
                runtime.resolve("assets/file.dat"),
                RuntimePaths.resource(home, "assets/file.dat")));
    }

    private static void withRuntimeRoot(String value, Runnable assertion) {
        String previous = System.getProperty(RUNTIME_ROOT);
        try {
            if (value == null) {
                System.clearProperty(RUNTIME_ROOT);
            } else {
                System.setProperty(RUNTIME_ROOT, value);
            }
            assertion.run();
        } finally {
            if (previous == null) {
                System.clearProperty(RUNTIME_ROOT);
            } else {
                System.setProperty(RUNTIME_ROOT, previous);
            }
        }
    }
}
