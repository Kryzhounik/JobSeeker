package com.seeker.applier;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.ExceptionConverter;
import org.openpdf.text.Font;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.pdf.BaseFont;
import org.openpdf.text.pdf.PdfWriter;

/** Plain-text PDF layout, independent of cover-letter generation. */
final class PdfTextWriter {
    void write(String text, Path outputFile) throws IOException {
        var baseFont = BaseFont.createFont("liberation/LiberationSans-Regular.ttf",
                BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
        var font = new Font(baseFont, 11);
        try (var output = Files.newOutputStream(outputFile);
             var document = new Document(PageSize.A4, 54, 54, 54, 54)) {
            var writer = PdfWriter.getInstance(document, output);
            document.open();
            // An empty input still represents a valid, single-page document.
            writer.setPageEmpty(false);
            document.add(new Paragraph(15, text.replace("\r\n", "\n").replace('\r', '\n'), font));
        } catch (DocumentException | ExceptionConverter error) {
            throw new IOException("Cannot write PDF to " + outputFile + ": " + error.getMessage(), error);
        }
    }
}
