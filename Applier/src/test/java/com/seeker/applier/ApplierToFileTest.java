package com.seeker.applier;

import com.seeker.applier.coverletter.CoverLetterWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openpdf.text.pdf.PdfReader;
import org.openpdf.text.pdf.parser.PdfTextExtractor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

class ApplierToFileTest {
    @Test
    void writesUnicodeAndPreservesLineOrder(@TempDir Path directory) throws Exception {
        var api = api(directory);
        Path output = directory.resolve("letters/output.pdf");
        Files.createDirectory(output.getParent());
        String input = "Résumé — café\r\nПривет, мир\r\n\r\nLatin and naïve façade\rLast line";

        api.toFile(input, output);

        String extracted = readText(output);
        assertEquals(normalizeWhitespace(input), extracted);
    }

    @Test
    void wrapsLongParagraphAcrossPages(@TempDir Path directory) throws Exception {
        var api = api(directory);
        String input = ("BEGIN marker wraps across this page; ").repeat(500) + "END marker";
        Path output = directory.resolve("long.pdf");

        api.toFile(input, output);

        assertTrue(pageCount(output) > 1);
        String extracted = readText(output);
        assertEquals(normalizeWhitespace(input), extracted);
    }

    @Test
    void emptyTextProducesOneReadablePage(@TempDir Path directory) throws Exception {
        Path output = directory.resolve("empty.pdf");

        api(directory).toFile("", output);

        assertEquals(1, pageCount(output));
        assertEquals("", readText(output));
    }

    @Test
    void replacesExistingFile(@TempDir Path directory) throws Exception {
        var api = api(directory);
        Path output = directory.resolve("existing.pdf");
        api.toFile("Old text ".repeat(200), output);

        api.toFile("Replacement text", output);

        assertEquals("Replacement text", readText(output));
        assertEquals(1, pageCount(output));
    }

    @Test
    void rejectsNullInputsWithoutChangingExistingDestination(@TempDir Path directory) throws Exception {
        var api = api(directory);
        Path output = directory.resolve("existing.pdf");
        byte[] original = "original destination".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(output, original);

        assertThrows(IllegalArgumentException.class, () -> api.toFile(null, output));
        assertThrows(IllegalArgumentException.class, () -> api.toFile("text", null));
        assertArrayEquals(original, Files.readAllBytes(output));
    }

    @Test
    void missingParentIsNotCreated(@TempDir Path directory) {
        Path output = directory.resolve("missing/child/out.pdf");

        assertThrows(IOException.class, () -> api(directory).toFile("text", output));
        assertFalse(Files.exists(output.getParent()));
    }

    private static ApplierApi api(Path root) {
        return new ApplierApi(mock(ApplierRunner.class), new CoverLetterWriter(root));
    }

    private static int pageCount(Path file) throws IOException {
        try (var reader = new PdfReader(file.toString())) {
            return reader.getNumberOfPages();
        }
    }

    private static String readText(Path file) throws IOException {
        try (var reader = new PdfReader(file.toString())) {
            var extractor = new PdfTextExtractor(reader);
            var text = new StringBuilder();
            for (int page = 1; page <= reader.getNumberOfPages(); page++) {
                text.append(extractor.getTextFromPage(page)).append(' ');
            }
            return normalizeWhitespace(text.toString());
        }
    }

    private static String normalizeWhitespace(String text) {
        return text.replaceAll("\\s+", " ").strip();
    }

}
