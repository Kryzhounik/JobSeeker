package com.seeker.applier;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.Callable;
import picocli.CommandLine.Command;
import picocli.CommandLine.Parameters;

/** Command declarations and API delegation; CliRunner owns parsing and output. */
@Command(name = "applier", mixinStandardHelpOptions = true)
public final class ApplierAdapter implements Callable<ApplierRunner.Result> {
    private final ApplierApi api;

    // The default resets the value when the same adapter handles another invocation.
    @Parameters(index = "0", arity = "0..1", defaultValue = "", paramLabel = "URL")
    private String url;

    public ApplierAdapter(ApplierApi api) { this.api = api; }

    @Override
    public ApplierRunner.Result call() throws Exception {
        return api.prepare(url);
    }

    @Command(name = "prepare", mixinStandardHelpOptions = true)
    public ApplierRunner.Result prepare(@Parameters(index = "0", paramLabel = "URL") String url) throws Exception {
        return api.prepare(url);
    }

    @Command(name = "cover-letter", mixinStandardHelpOptions = true)
    public String coverLetter(
            @Parameters(index = "0", paramLabel = "jobs.id") long id,
            @Parameters(index = "1", arity = "0..1", paramLabel = "output.txt") Path output) throws Exception {
        return output == null ? api.coverLetter(id) : api.coverLetter(id, output).toString();
    }

    @Command(name = "to-file", mixinStandardHelpOptions = true, description = "Save plain text as a PDF file.")
    public void toFile(
            @Parameters(index = "0", paramLabel = "text") String text,
            @Parameters(index = "1", paramLabel = "output.pdf") Path outputFile) throws IOException {
        api.toFile(text, outputFile);
    }
}
