package com.seeker.applier;

import com.seeker.tools.cli.CliRunner;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ToFileAdapterTest {
    @Test
    void passesExactTextAndPath(@TempDir Path directory) throws Exception {
        var api = mock(ApplierApi.class);
        var adapter = new ApplierAdapter(api);
        String text = "First line\n\nТретья line";
        Path output = directory.resolve("folder with spaces/output.pdf");
        var outputCapture = new Output();

        int code = CliRunner.run(adapter, outputCapture.out(), outputCapture.err(),
                "to-file", text, output.toString());

        assertEquals(0, code);
        assertEquals("", outputCapture.stdout());
        assertEquals("", outputCapture.stderr());
        verify(api).toFile(text, output);
        verifyNoMoreInteractions(api);
    }

    @Test
    void missingArgumentReturnsTwoWithoutCallingApi() {
        var api = mock(ApplierApi.class);
        var output = new Output();

        int code = CliRunner.run(new ApplierAdapter(api), output.out(), output.err(), "to-file", "text");

        assertEquals(2, code);
        assertEquals("", output.stdout());
        verifyNoInteractions(api);
    }

    @Test
    void ioFailureReturnsOneAndWritesOnlyMessageToStderr(@TempDir Path directory) throws Exception {
        var api = mock(ApplierApi.class);
        Path output = directory.resolve("out.pdf");
        doThrow(new IOException("write failed")).when(api).toFile("text", output);
        var capture = new Output();

        int code = CliRunner.run(new ApplierAdapter(api), capture.out(), capture.err(),
                "to-file", "text", output.toString());

        assertEquals(1, code);
        assertEquals("", capture.stdout());
        assertEquals("write failed" + System.lineSeparator(), capture.stderr());
        verify(api).toFile("text", output);
        verifyNoMoreInteractions(api);
    }

    private static final class Output {
        private final StringWriter stdout = new StringWriter();
        private final StringWriter stderr = new StringWriter();

        PrintWriter out() { return new PrintWriter(stdout, true); }
        PrintWriter err() { return new PrintWriter(stderr, true); }
        String stdout() { return stdout.toString(); }
        String stderr() { return stderr.toString(); }
    }
}
