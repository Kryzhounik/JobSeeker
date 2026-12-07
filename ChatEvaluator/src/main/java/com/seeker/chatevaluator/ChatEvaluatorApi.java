package com.seeker.chatevaluator;

import com.seeker.logging.ApplicationLogging;
import com.seeker.logging.LogException;
import com.seeker.logging.LogInput;

import java.net.URI;
import java.nio.file.Path;

/** Reusable evaluation API; construction does not access the browser or database. */
public final class ChatEvaluatorApi {
    private final GptEvaluation evaluation;
    private final GptEvaluation textEvaluation;
    private final PythonEvaluationStore store;

    public ChatEvaluatorApi(Path projectRoot) {
        ApplicationLogging.initialize(projectRoot);
        Path root = projectRoot.toAbsolutePath().normalize();
        store = new PythonEvaluationStore(root);
        evaluation = new GptEvaluation(url -> ChatEvaluatorRunner.evaluateInBrowser(root, url), store);
        textEvaluation = new GptEvaluation(text -> ChatEvaluatorRunner.evaluateTextInBrowser(root, text), store);
    }

    @LogInput(include = "url")
    @LogException
    public String evaluate(String url) throws Exception {
        validateUrl(url);
        return evaluation.run(url).answer();
    }

    @LogInput(include = {"url", "jobId"})
    @LogException
    public GptEvaluation.Result evaluate(String url, int jobId) throws Exception {
        validateUrl(url);
        return evaluation.run(url, jobId);
    }

    /** Sends the saved description again even when an evaluation exists, replacing it only on success. */
    @LogInput(include = "jobId")
    @LogException
    public GptEvaluation.Result evaluateText(int jobId) throws Exception {
        String text = store.loadJobText(jobId);
        return textEvaluation.runFresh(text, jobId);
    }

    private static void validateUrl(String url) {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("Expected one HTTP(S) vacancy URL.");
        URI uri;
        try { uri = URI.create(url); }
        catch (IllegalArgumentException error) { throw new IllegalArgumentException("Expected one HTTP(S) vacancy URL."); }
        if (uri.getHost() == null || !("http".equalsIgnoreCase(uri.getScheme())
                || "https".equalsIgnoreCase(uri.getScheme())))
            throw new IllegalArgumentException("Expected one HTTP(S) vacancy URL.");
    }
}
