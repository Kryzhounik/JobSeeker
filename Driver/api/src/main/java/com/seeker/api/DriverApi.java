package com.seeker.api;

import com.seeker.logging.ApplicationLogging;

import com.seeker.applier.ApplierRunner;
import com.seeker.applier.ApplierApi;
import com.seeker.codex.UsageLimitExceededException;
import com.seeker.chatevaluator.ChatEvaluatorApi;
import com.seeker.chatevaluator.GptEvaluation;
import com.seeker.collector.core.CollectorApi;
import com.seeker.tools.api.ProgressSnapshot;
import com.seeker.collector.common.CollectionReport;
import com.seeker.collector.common.CollectionSettings;
import com.seeker.collector.common.ScopeItem;
import com.seeker.collector.linkedin.login.LoginResult;
import com.seeker.orchestrator.StageResult;
import com.seeker.orchestrator.OrchestratorApi;
import com.seeker.orchestrator.WorkflowResult;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** Java entry point delegating to the existing module APIs. */
public final class DriverApi {
    private final Path projectRoot;
    private final CollectorApi collector;
    private final OrchestratorApi orchestrator;
    private final ApplierApi applier;
    private final ChatEvaluatorApi chatEvaluator;

    public DriverApi(Path projectRoot) throws IOException {
        ApplicationLogging.initialize(projectRoot);
        this.projectRoot = projectRoot.toAbsolutePath().normalize();
        this.collector = new CollectorApi(this.projectRoot);
        this.orchestrator = new OrchestratorApi(this.projectRoot);
        this.applier = new ApplierApi(this.projectRoot);
        this.chatEvaluator = new ChatEvaluatorApi(this.projectRoot);
    }

    public LoginResult login() throws IOException {
        return collector.login();
    }

    public CollectionReport collectBatch() throws IOException {
        return collector.collectBatch();
    }

    public CollectionReport collectBatch(Consumer<ProgressSnapshot> progress) throws IOException {
        return collector.collectBatch(progress);
    }

    public CollectionReport collectBatch(CollectionSettings settings) throws IOException {
        return collector.collectBatch(settings);
    }

    public CollectionReport collectBatch(CollectionSettings settings, Consumer<ProgressSnapshot> progress) throws IOException {
        return collector.collectBatch(settings, progress);
    }

    public WorkflowResult processBatch(CollectionSettings settings) throws IOException, UsageLimitExceededException {
        return orchestrator.processBatch(settings);
    }

    public WorkflowResult processBatch(CollectionSettings settings, Consumer<ProgressSnapshot> progress)
            throws IOException, UsageLimitExceededException {
        return orchestrator.processBatch(settings, progress);
    }

    public WorkflowResult processBatch() throws IOException, UsageLimitExceededException {
        return orchestrator.processBatch();
    }

    public WorkflowResult processBatch(Consumer<ProgressSnapshot> progress) throws IOException, UsageLimitExceededException {
        return orchestrator.processBatch(progress);
    }

    public WorkflowResult processBatch(String source) throws IOException, UsageLimitExceededException {
        return orchestrator.processBatch(source);
    }

    public WorkflowResult processBatch(String source, Consumer<ProgressSnapshot> progress)
            throws IOException, UsageLimitExceededException {
        return orchestrator.processBatch(source, progress);
    }

    public WorkflowResult processUrls(String... urls) throws IOException, UsageLimitExceededException {
        return orchestrator.processUrls(urls);
    }

    public WorkflowResult processUrls(List<String> urls, Consumer<ProgressSnapshot> progress)
            throws IOException, UsageLimitExceededException {
        return orchestrator.processUrls(urls, progress);
    }

    public WorkflowResult checkRecommendations() throws IOException, UsageLimitExceededException {
        return orchestrator.checkRecommendations();
    }

    public WorkflowResult checkRecommendations(Consumer<ProgressSnapshot> progress)
            throws IOException, UsageLimitExceededException {
        return orchestrator.checkRecommendations(progress);
    }

    public WorkflowResult resume(String runId) throws UsageLimitExceededException {
        return orchestrator.resume(runId);
    }

    public WorkflowResult resume(String runId, Consumer<ProgressSnapshot> progress) throws UsageLimitExceededException {
        return orchestrator.resume(runId, progress);
    }

    public StageResult jobFacts(String runId, List<ScopeItem> scope) throws UsageLimitExceededException {
        return orchestrator.jobFacts(runId, scope);
    }

    public StageResult jobFacts(String runId, List<ScopeItem> scope,
                                Consumer<ProgressSnapshot> progress) throws UsageLimitExceededException {
        return orchestrator.jobFacts(runId, scope, progress);
    }

    public StageResult finishAnalysis(String runId, List<ScopeItem> scope) throws UsageLimitExceededException {
        return orchestrator.finishAnalysis(runId, scope);
    }

    public StageResult finishAnalysis(String runId, List<ScopeItem> scope,
                                      Consumer<ProgressSnapshot> progress) throws UsageLimitExceededException {
        return orchestrator.finishAnalysis(runId, scope, progress);
    }

    public ApplierRunner.Result prepareApplication(String url)
            throws IOException, InterruptedException, UsageLimitExceededException {
        return applier.prepare(url);
    }

    public String coverLetter(long id)
            throws IOException, InterruptedException, UsageLimitExceededException {
        return applier.coverLetter(id);
    }

    public void toFile(String text, Path outputFile) throws IOException {
        applier.toFile(text, outputFile);
    }

    public String evaluateWithChatGPT(String url) throws Exception {
        return chatEvaluator.evaluate(url);
    }

    public GptEvaluation.Result evaluateWithChatGPT(String url, int jobId) throws Exception {
        return chatEvaluator.evaluate(url, jobId);
    }

    public GptEvaluation.Result evaluateTextWithChatGPT(int jobId) throws Exception {
        return chatEvaluator.evaluateText(jobId);
    }
}
