package com.seeker.orchestrator;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonNull;
import com.seeker.collector.common.CollectionReport;
import com.seeker.codex.UsageLimitExceededException;
import com.seeker.collector.linkedin.collection.CollectionProgress;
import com.seeker.collector.common.PageReport;
import com.seeker.collector.common.ScopeItem;
import com.seeker.tools.api.ProgressSnapshot;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrchestratorApiTest {
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    @Test
    void deduplicatesOnceAfterCollectionBeforeFilteringForAllCollectionEntrypoints() throws Exception {
        for (String entry : List.of("batch", "urls", "recommendations")) {
            var gateway = new FakeProcessingGateway(List.of());
            var scope = List.of(item("1", "Java"), item("2", "Java"));
            var workflow = new OrchestratorApi(
                    (selection, settings, progress) -> { gateway.calls.add("collect"); return report("complete", scope); },
                    (urls, prefix, progress) -> { gateway.calls.add("collect"); return report("complete", scope); },
                    gateway, progress -> List.of("https://example.com/job"), 1, 10,
                    (runId, progress) -> gateway.calls.add("dedup:" + runId));
            WorkflowResult result = switch (entry) {
                case "batch" -> workflow.processBatch("linkedin");
                case "urls" -> workflow.processUrls("https://example.com/job");
                default -> workflow.checkRecommendations();
            };
            assertEquals(List.of("collect", "dedup:run-1", "filter:run-1"), gateway.calls.subList(0, 3));
            assertEquals(scope, gateway.scope);
            assertEquals(scope, result.processedScope());
        }
    }

    @Test
    void doesNotDeduplicateBlockedOrEmptyCollectionsButDoesResume() throws Exception {
        for (String status : List.of("blocked", "complete")) {
            var gateway = new FakeProcessingGateway(List.of());
            var workflow = new OrchestratorApi((selection, settings, progress) -> report(status, List.of()),
                    (urls, prefix, progress) -> report(status, List.of()), gateway, progress -> List.of(),
                    1, 10, (id, progress) -> gateway.calls.add("dedup:" + id));
            workflow.processBatch("linkedin");
            assertFalse(gateway.calls.contains("dedup:run-1"));
            gateway.batchStatuses.put("run-1", "failed");
            gateway.recoveredScope = List.of(item("1", "Java"));
            workflow.resume("run-1");
            assertEquals(1, gateway.filterInvocations);
            assertEquals(1, gateway.calls.stream().filter(call -> call.equals("dedup:run-1")).count());
        }
    }

    @Test
    void reportsWorkflowStagesCountsAndCurrentJobs() throws Exception {
        List<ProgressSnapshot> updates = new ArrayList<>();
        FakeProcessingGateway gateway = new FakeProcessingGateway(List.of("2"));
        OrchestratorApi workflow = new OrchestratorApi(
                (selection, settings, progress) -> report("complete", List.of(item("1", "Java"), item("2", "Marketing"),
                        item("3", "Backend"))), gateway);

        WorkflowResult result = workflow.processBatch("linkedin", updates::add);

        assertEquals(List.of("Collection", "Deduplication", "Relevance filter", "Job facts", "Candidate fit"),
                updates.stream().map(ProgressSnapshot::stage).distinct().toList());
        assertTrue(updates.stream().allMatch(update -> update.runId().equals("run-1")));
        Map<String, List<String>> stageFields = Map.of(
                "Collection", new ArrayList<>(updates.getFirst().fields().keySet()),
                "Deduplication", List.of(),
                "Relevance filter", List.of("Scope", "Relevance filter", "Relevant", "Rejected by relevance"),
                "Job facts", List.of("Job facts"),
                "Candidate fit", List.of("Candidate fit", "Current vacancy"));
        for (ProgressSnapshot update : updates) {
            assertFalse(update.fields().containsKey("Run ID"));
            assertEquals(update.stage().equals("Collection")
                    ? "Collection " + update.fields().get("Accepted / limit")
                    : update.stage().equals("Deduplication") ? "Deduplication"
                    : update.stage() + " " + update.fields().get(update.stage()), update.progress());
            if (!update.action().equals("Complete")) {
                assertEquals(stageFields.get(update.stage()), new ArrayList<>(update.fields().keySet()));
            }
        }
        assertFalse(updates.getFirst().fields().containsKey("Job facts"));
        assertFalse(updates.getLast().fields().containsKey("Location"));
        assertEquals("1", updates.getLast().fields().get("Rejected by relevance"));
        assertEquals(List.of("1", "3"), updates.stream()
                .filter(update -> update.action().equals("Evaluating fit"))
                .map(update -> update.fields().get("Current vacancy")).toList());
        assertEquals("2 / 2", updates.getLast().fields().get("Job facts"));
        assertEquals("2 / 2", updates.getLast().fields().get("Candidate fit"));
        assertEquals("2", updates.getLast().fields().get("Saved"));
        assertEquals(2, result.savedCount());
        assertEquals("complete", gateway.batchStatuses.get("run-1"));
        assertEquals("Saving", gateway.batchStages.get("run-1"));
        assertEquals(List.of("running:", "running:Relevance filter", "running:Job facts",
                "running:Candidate fit", "running:Saving", "complete:"), gateway.batchUpdates);
    }

    @Test
    void forwardsDeduplicationSnapshotUnchangedThroughGenericProgressListener() throws Exception {
        List<ProgressSnapshot> updates = new ArrayList<>();
        var gateway = new FakeProcessingGateway(List.of());
        var prepared = new com.seeker.tools.api.ImmutableProgressSnapshot("run-1", "Deduplication",
                "Comparing descriptions", "Deduplication 1 / 2",
                Map.of("Comparisons", "1 / 2", "Compared vacancies", "source:A vs source:B"), "pair");
        OrchestratorApi workflow = new OrchestratorApi(
                (selection, settings, progress) -> report("complete", List.of(item("1", "Java"))),
                (urls, prefix, progress) -> report("complete", List.of(item("1", "Java"))),
                gateway, progress -> List.of(), 1, 10,
                (runId, progress) -> progress.accept(prepared));

        workflow.processBatch(updates::add);

        assertTrue(updates.contains(prepared));
        assertSame(prepared, updates.stream().filter(update -> update.fields().containsKey("Comparisons"))
                .findFirst().orElseThrow());
        assertEquals("run-1", updates.stream().filter(update -> update.fields().containsKey("Comparisons"))
                .findFirst().orElseThrow().runId());
    }

    @Test
    void analysisFailureLeavesLastStageWithoutReportingCompletion() {
        List<ProgressSnapshot> updates = new ArrayList<>();
        FakeProcessingGateway gateway = new FakeProcessingGateway(List.of());
        gateway.factsFailure = new IllegalStateException("analysis failed");
        OrchestratorApi workflow = new OrchestratorApi(
                (selection, settings, progress) -> report("complete", List.of(item("1", "Java"))), gateway);

        assertEquals(gateway.factsFailure, assertThrows(IllegalStateException.class,
                () -> workflow.processBatch("linkedin", updates::add)));
        assertEquals("Job facts", updates.getLast().stage());
        assertFalse(updates.getLast().fields().containsKey("Current vacancy"));
        assertEquals("run-1", updates.getLast().runId());
        assertEquals("0 / 1", updates.getLast().fields().get("Job facts"));
        assertFalse(updates.stream().anyMatch(update -> update.action().equals("Complete")));
        assertEquals("failed", gateway.batchStatuses.get("run-1"));
        assertEquals("Job facts", gateway.batchStages.get("run-1"));
    }

    @Test
    void filtersCompleteScopeMarksRejectedJobsAndPreservesRemainingOrder()
            throws Exception {
        CollectionReport collected = report(
                "complete",
                List.of(
                        item("1", "Java Developer"),
                        item("2", "Marketing Manager"),
                        item("3", "Backend Engineer")
                )
        );
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of("2"));
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> collected,
                filter
        );

        WorkflowResult actual = orchestrator.processBatch("linkedin");

        assertEquals("run-1", filter.runId);
        assertEquals(collected.scope(), filter.scope);
        assertEquals("linkedin", filter.markedSource);
        assertEquals(List.of("2"), filter.markedIds);
        assertEquals(List.of("1", "3"), ids(actual.processedScope()));
        assertEquals(2, actual.processedCount());
        assertEquals(1, actual.agentFilteredCount());
        assertEquals(collected.runId(), actual.collection().runId());
        assertEquals(3, actual.collection().acceptedCount());
        assertEquals(List.of("1", "2", "3"), ids(actual.collection().scope()));
        assertEquals(Map.of("raw_saved", 3), actual.collection().outcomes());
        assertEquals("", actual.message());
    }

    @Test
    void processesUrlAndRunsAllExistingAnalysisStagesForAcceptedVacancy()
            throws Exception {
        String url = "https://www.linkedin.com/jobs/view/1";
        List<String> requestedUrls = new ArrayList<>();
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of());
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> {
                    throw new AssertionError("collector must not be called");
                },
                (urls, prefix, progress) -> {
                    assertEquals("", prefix);
                    requestedUrls.addAll(urls);
                    return report("complete", List.of(item("1", "Java Developer")));
                },
                filter
        );

        WorkflowResult actual = orchestrator.processUrls(url);

        assertEquals(List.of(url), requestedUrls);
        assertEquals(List.of("1"), ids(actual.processedScope()));
        assertEquals(1, actual.processedCount());
        assertEquals(List.of(
                "filter:run-1",
                "mark-relevance:",
                "start-analysis:run-1",
                "job-facts:1",
                "candidate-fit:1",
                "job-interest:1",
                "save-scored:1"
        ), filter.calls);
    }

    @Test
    void returnsCollectorRejectionWithoutStartingAnalysis() throws Exception {
        CollectionReport rejected = new CollectionReport(
                "linkedin", "run-1", "complete", 0, List.of(),
                Map.of("preview_filtered", 1), List.of(), "duplicate source_job_id"
        );
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of());
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> rejected,
                filter
        );

        WorkflowResult actual = orchestrator.processUrls(
                "https://www.linkedin.com/jobs/view/1"
        );

        assertEquals(rejected.message(), actual.collection().message());
        assertEquals(0, actual.processedCount());
        assertEquals(List.of(), filter.calls);
    }

    @Test
    void processesMultipleUrlsAsOneScopeAndRunsAnalysisOnce() throws Exception {
        List<String> urls = List.of(
                "https://www.linkedin.com/jobs/view/1",
                "https://www.linkedin.com/jobs/view/2"
        );
        List<String> requestedUrls = new ArrayList<>();
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of());
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> {
                    throw new AssertionError("collector must not be called");
                },
                (requested, prefix, progress) -> {
                    requestedUrls.addAll(requested);
                    return report("complete", List.of(
                            item("1", "Java Developer"),
                            item("2", "Backend Engineer")
                    ));
                },
                filter
        );

        WorkflowResult actual = orchestrator.processUrls(urls.toArray(String[]::new));

        assertEquals(urls, requestedUrls);
        assertEquals(List.of("1", "2"), ids(actual.processedScope()));
        assertEquals(2, actual.processedCount());
        assertEquals(List.of(
                "filter:run-1",
                "mark-relevance:",
                "start-analysis:run-1",
                "job-facts:1",
                "job-facts:2",
                "candidate-fit:1",
                "job-interest:1",
                "candidate-fit:2",
                "job-interest:2",
                "save-scored:1,2"
        ), filter.calls);
    }

    @Test
    void keepsCollectorAndAgentRejectionReasonsForMultipleUrls() throws Exception {
        CollectionReport collected = new CollectionReport(
                "linkedin", "run-1", "complete", 1,
                List.of(item("1", "Java Developer")),
                Map.of("raw_saved", 1, "preview_filtered", 1),
                List.of(), "2: duplicate source_job_id"
        );
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of("1"));
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> collected,
                filter
        );

        WorkflowResult actual = orchestrator.processUrls(
                "https://www.linkedin.com/jobs/view/1",
                "https://www.linkedin.com/jobs/view/2"
        );

        assertEquals(List.of(), actual.processedScope());
        assertEquals(0, actual.processedCount());
        assertEquals(1, actual.collection().outcomes().get("preview_filtered"));
        assertEquals(1, actual.agentFilteredCount());
        assertEquals(1, actual.collection().acceptedCount());
        assertEquals(
                "2: duplicate source_job_id; Vacancies rejected by agent relevance filter: 1",
                actual.message()
        );
        assertEquals(List.of("filter:run-1", "mark-relevance:1"), filter.calls);
    }

    @Test
    void explainsAgentRejectionWithoutStartingLaterAnalysis() throws Exception {
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of("1"));
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> report("complete", List.of(item("1", "Java Developer"))),
                filter
        );

        WorkflowResult actual = orchestrator.processUrls(
                "https://www.linkedin.com/jobs/view/1"
        );

        assertEquals("complete", actual.status());
        assertEquals(0, actual.processedCount());
        assertEquals(List.of(), actual.processedScope());
        assertEquals(1, actual.agentFilteredCount());
        assertEquals("Vacancy rejected by agent relevance filter", actual.message());
        assertEquals(List.of("filter:run-1", "mark-relevance:1"), filter.calls);
    }

    @Test
    void rejectsFilterIdsOutsideCollectedScopeBeforeUpdatingStatuses()
            throws Exception {
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of("outside"));
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> report("complete", List.of(item("1", "Java Developer"))),
                filter
        );

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> orchestrator.processBatch("linkedin")
        );

        assertEquals(
                "Agent filter returned job ID outside scope: linkedin:outside",
                error.getMessage()
        );
        assertEquals(List.of(), filter.markedIds);
    }

    @Test
    void skipsAgentFilterWhenCollectionDidNotComplete() throws Exception {
        CollectionReport blocked = report(
                "blocked",
                List.of(item("1", "Java Developer"))
        );
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of());
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> blocked,
                filter
        );

        WorkflowResult actual = orchestrator.processBatch("linkedin");

        assertEquals(blocked.status(), actual.collection().status());
        assertEquals("blocked", actual.status());
        assertEquals(0, actual.processedCount());
        assertEquals(0, filter.filterInvocations);
    }

    @Test
    void rejectsUnsupportedProcessSourceBeforeCallingCollector() {
        AtomicInteger invocations = new AtomicInteger();
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> {
                    invocations.incrementAndGet();
                    throw new AssertionError("collector must not be called");
                },
                new FakeProcessingGateway(List.of())
        );

        assertThrows(
                IllegalArgumentException.class,
                () -> orchestrator.processBatch("unknown")
        );
        assertEquals(0, invocations.get());
    }

    @Test
    void refusesToResumeRunningBatchWithoutChangingItsState() {
        FakeProcessingGateway gateway = new FakeProcessingGateway(List.of());
        gateway.batchStatuses.put("run-1", "running");
        OrchestratorApi workflow = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("collector must not be called"); }, gateway);

        assertThrows(IllegalStateException.class, () -> workflow.resume("run-1"));
        assertEquals("running", gateway.batchStatuses.get("run-1"));
        assertTrue(gateway.batchUpdates.isEmpty());
        assertTrue(gateway.calls.isEmpty());
    }

    @Test
    void resumesMixedStagesAndRejectsCompletedRun() throws Exception {
        FakeProcessingGateway filter = new FakeProcessingGateway(List.of());
        filter.recoveredScope = List.of(
                item("1", "Java"), item("2", "Java"), item("3", "Java"),
                item("4", "Java"), item("5", "Java"), item("6", "Marketing")
        );
        filter.states.putAll(Map.of(
                new JobKey("linkedin", "1"), "CLEANED", new JobKey("linkedin", "2"), "RELEVANT", new JobKey("linkedin", "3"), "ANALYZED",
                new JobKey("linkedin", "4"), "SCORED", new JobKey("linkedin", "5"), "SAVED", new JobKey("linkedin", "6"), "NONRELEVANT"
        ));
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("collector must not be called"); }, filter
        );

        WorkflowResult result = orchestrator.resume("run-1");

        assertEquals(List.of("1"), ids(filter.scope));
        assertEquals(List.of(
                "filter:run-1", "mark-relevance:", "start-analysis:run-1",
                "job-facts:1", "job-facts:2",
                "candidate-fit:1", "job-interest:1",
                "candidate-fit:2", "job-interest:2",
                "candidate-fit:3", "job-interest:3",
                "save-scored:1,2,3", "save-scored:4"
        ), filter.calls);
        assertEquals(List.of("1", "2", "3", "4", "5"), ids(result.processedScope()));
        assertEquals(1, result.agentFilteredCount());
        assertEquals(4, result.savedCount());
        assertNull(result.collection());
        assertEquals(JsonNull.INSTANCE, GSON.toJsonTree(result).getAsJsonObject().get("collection"));
        int completedCalls = filter.calls.size();

        assertThrows(IllegalStateException.class, () -> orchestrator.resume("run-1"));
        assertEquals(completedCalls, filter.calls.size());
        assertEquals("complete", filter.batchStatuses.get("run-1"));
    }

    @Test
    void serializesWorkflowContractWithoutChangingCollectorReport() throws Exception {
        Gson gson = GSON;
        CollectionReport collected = new CollectionReport(
                "linkedin", "run-1", "complete", 2,
                List.of(item("1", "Java"), item("2", "Marketing")),
                Map.of("raw_saved", 2),
                List.of(gson.fromJson("{\"label\":\"Ukraine\"}", PageReport.class)), ""
        );
        WorkflowResult result = new WorkflowResult(
                "linkedin", "run-1", "complete", collected,
                List.of(item("1", "Java")), 1, ""
        );

        var json = gson.toJsonTree(result).getAsJsonObject();

        assertEquals(1, result.processedCount());
        assertEquals(1, json.get("processed_count").getAsInt());
        assertEquals(2, json.getAsJsonObject("collection").get("accepted_count").getAsInt());
        assertFalse(json.getAsJsonObject("collection").has("pages"));
        assertEquals(1, collected.pages().size());
        assertEquals("Ukraine", collected.pages().getFirst().label());
        assertEquals(1, gson.toJsonTree(collected).getAsJsonObject().getAsJsonArray("pages").size());
    }

    @Test
    void recommendationsUseTheExistingWorkflowWithAPrefix() throws Exception {
        List<String> urls = List.of("https://www.linkedin.com/jobs/view/1");
        FakeProcessingGateway processing = new FakeProcessingGateway(List.of());
        AtomicInteger collections = new AtomicInteger();
        AtomicInteger mailCalls = new AtomicInteger();
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("search must not be called"); },
                (requested, prefix, progress) -> {
                    collections.incrementAndGet();
                    assertEquals(urls, requested);
                    assertEquals("recommendations", prefix);
                    return report("complete", List.of(item("1", "Java")));
                }, processing,
                progress -> {
                    mailCalls.incrementAndGet();
                    progress.accept(new com.seeker.mailer.Mailer.RecommendationStats(7, 4, 1));
                    return urls;
                }
        );

        List<com.seeker.tools.api.ProgressSnapshot> updates = new ArrayList<>();
        WorkflowResult result = orchestrator.checkRecommendations(updates::add);
        assertEquals("Email recommendations", updates.get(1).stage());
        assertEquals(Map.of("Checked emails", "7", "Filtered emails", "4", "Unique vacancy URLs", "1"),
                updates.get(1).fields());

        assertEquals(1, collections.get());
        assertEquals(1, mailCalls.get());
        assertEquals(1, result.processedCount());
        assertEquals("save-scored:1", processing.calls.getLast());
    }

    @Test
    void emptyRecommendationsAndMailErrorsDoNotStartCollection() throws Exception {
        OrchestratorApi.BatchCollection search =
                (selection, settings, progress) -> { throw new AssertionError("search must not be called"); };
        OrchestratorApi.LinkedInUrls urls =
                (requested, prefix, progress) -> { throw new AssertionError("URLs must not be collected"); };
        OrchestratorApi empty = new OrchestratorApi(
                search, urls, new FakeProcessingGateway(List.of()), progress -> {
                    progress.accept(new com.seeker.mailer.Mailer.RecommendationStats(3, 3, 0));
                    return List.of();
                });

        List<com.seeker.tools.api.ProgressSnapshot> updates = new ArrayList<>();
        WorkflowResult result = empty.checkRecommendations(updates::add);
        assertEquals("3", updates.getLast().fields().get("Checked emails"));
        assertEquals("complete", result.status());
        assertEquals(0, result.processedCount());
        assertNull(result.runId());
        assertNull(result.collection());

        IOException failure = new IOException("mail failed");
        OrchestratorApi failed = new OrchestratorApi(
                search, urls, new FakeProcessingGateway(List.of()), progress -> { throw failure; });
        assertEquals(failure, assertThrows(IOException.class, failed::checkRecommendations));
    }

    @Test
    void partialMethodsReturnTheirJsonContract() throws Exception {
        FakeProcessingGateway gateway = new FakeProcessingGateway(List.of());
        OrchestratorApi orchestrator = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("collector must not be called"); },
                gateway
        );
        List<ScopeItem> scope = List.of(item("1", "Java"));
        Gson gson = GSON;
        var expected = gson.fromJson("""
                {"source":"linkedin","run_id":"run-1","status":"complete",
                 "processed_count":1,"saved_count":0,"message":"",
                 "processed_scope":[{"source":"linkedin","job_id":"1","title":"Java"}]}
                """, com.google.gson.JsonObject.class);

        assertEquals(expected, gson.toJsonTree(orchestrator.jobFacts("run-1", scope)));
        assertEquals("pending", gateway.batchStatuses.get("run-1"));
        expected.addProperty("saved_count", 1);
        assertEquals(expected, gson.toJsonTree(orchestrator.finishAnalysis("run-1", scope)));
    }

    @Test
    void reusedOrchestratorKeepsCollectionAndWorkflowHandlersLocalToEachCall() throws Exception {
        AtomicInteger runs = new AtomicInteger();
        OrchestratorApi workflow = new OrchestratorApi((selection, settings, progress) -> {
            String runId = "run-" + runs.incrementAndGet();
            progress.accept(new CollectionProgress(runId, "processing", "Poland", "priority", 1, 25,
                    1, 100, Map.of("raw_saved", 1, "age_filtered", 2, "processing_failed", 1), "collecting"));
            return new CollectionReport("linkedin", runId, "complete", 1,
                    List.of(item("1", "Java")), Map.of("raw_saved", 1, "processing_failed", 1), List.of(), "");
        }, new FakeProcessingGateway(List.of()));
        List<ProgressSnapshot> first = new ArrayList<>();
        List<ProgressSnapshot> second = new ArrayList<>();

        workflow.processBatch("linkedin", first::add);
        int firstCount = first.size();
        workflow.processBatch("linkedin", second::add);
        int secondCount = second.size();
        workflow.processBatch("linkedin");

        assertEquals(firstCount, first.size());
        assertEquals(secondCount, second.size());
        assertTrue(first.stream().allMatch(update -> update.runId().equals("run-1")));
        assertTrue(second.stream().allMatch(update -> update.runId().equals("run-2")));
        assertEquals("Collection", first.getFirst().stage());
        assertEquals("1 / 100", first.getFirst().fields().get("Accepted / limit"));
        assertFalse(first.getFirst().fields().containsKey("Saved"));
        assertEquals("1", first.getLast().fields().get("Saved"));
        assertEquals("1", first.getLast().fields().get("Collection failures"));
        assertEquals("Poland", first.getFirst().fields().get("Location"));
        assertEquals("Priority companies", first.getFirst().fields().get("Search"));
        assertEquals("25", first.getFirst().fields().get("Cards on page"));
        assertEquals("2", first.getFirst().fields().get("Rejected by age"));
        assertEquals("1", first.getFirst().fields().get("Processing failures"));
        assertFalse(first.getLast().fields().containsKey("Cards on page"));
        assertEquals("Complete", second.getLast().action());
        assertEquals("1", second.getLast().fields().get("Already saved"));
        assertEquals("0", second.getLast().fields().get("Saved"));
    }

    @Test
    void propagatesUsageLimitUnchangedAndAllowsTheNextCall() throws Exception {
        for (String stage : List.of("filter", "job_facts", "candidate_fit")) {
            FakeProcessingGateway gateway = new FakeProcessingGateway(List.of());
            UsageLimitExceededException limit = new UsageLimitExceededException(
                    "Quota exhausted", Instant.parse("2026-10-22T12:20:00Z"));
            gateway.usageLimit = limit;
            gateway.limitStage = stage;
            OrchestratorApi workflow = new OrchestratorApi(
                    (selection, settings, progress) -> report("complete", List.of(item("1", "Java"))), gateway);
            List<ProgressSnapshot> updates = new ArrayList<>();

            assertSame(limit, assertThrows(UsageLimitExceededException.class,
                    () -> workflow.processBatch("linkedin", updates::add)));
            assertFalse(updates.stream().anyMatch(update -> "Complete".equals(update.action())));
            String lastAction = switch (stage) {
                case "filter" -> "Filtering vacancies";
                case "job_facts" -> "Extracting facts";
                case "candidate_fit" -> "Evaluating fit";
                default -> throw new AssertionError(stage);
            };
            assertEquals(lastAction, updates.getLast().action());
            assertEquals(stage.equals("candidate_fit") ? "Java" : "", updates.getLast().details());
            assertEquals(stage.equals("candidate_fit") ? "1" : null, updates.getLast().fields().get("Current vacancy"));
            int previousCount = updates.size();
            gateway.usageLimit = null;
            assertEquals("complete", workflow.processBatch("linkedin").status());
            assertEquals(previousCount, updates.size());
        }
    }

    @Test
    void savedStatisticsUseConfirmedWritesRatherThanScopeSize() throws Exception {
        FakeProcessingGateway gateway = new FakeProcessingGateway(List.of());
        gateway.confirmedSaved = 1;
        OrchestratorApi workflow = new OrchestratorApi(
                (selection, settings, progress) -> report("complete", List.of(item("1", "Java"), item("2", "Java"))), gateway);
        List<ProgressSnapshot> updates = new ArrayList<>();

        WorkflowResult result = workflow.processBatch("linkedin", updates::add);

        assertEquals(2, result.processedCount());
        assertEquals(1, result.savedCount());
        assertEquals("1", updates.getLast().fields().get("Saved"));
        assertEquals("Complete", updates.getLast().action());
    }

    @Test
    void runsThreeGroupsConcurrentlyWithSequentialSessionsAndCallerThreadProgress() throws Exception {
        CountDownLatch firstThree = new CountDownLatch(3);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximum = new AtomicInteger();
        Map<String, List<String>> groups = new ConcurrentHashMap<>();
        Map<String, Boolean> seen = new ConcurrentHashMap<>();
        FakeProcessingGateway gateway = new FakeProcessingGateway(List.of()) {
            @Override
            public void initializeAnalysisRun(String runId, int parallelAgents, int vacanciesPerAgent) {
                assertEquals(3, parallelAgents);
                assertEquals(2, vacanciesPerAgent);
            }

            @Override
            public String extractJobFacts(String runId, String source, String jobId,
                                          String target, String threadId) {
                int running = active.incrementAndGet();
                maximum.accumulateAndGet(running, Math::max);
                try {
                    firstThree.countDown();
                    assertTrue(firstThree.await(5, TimeUnit.SECONDS), "Three groups must overlap");
                    assertNull(seen.putIfAbsent(jobId, true), "Each job must run exactly once");
                    List<String> jobs = groups.computeIfAbsent(target, ignored -> new ArrayList<>());
                    assertEquals(jobs.isEmpty() ? null : "thread-" + target, threadId);
                    jobs.add(jobId);
                    return "thread-" + target;
                } catch (InterruptedException error) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(error);
                } finally {
                    active.decrementAndGet();
                }
            }
        };
        OrchestratorApi workflow = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("No collection expected"); },
                (urls, prefix, progress) -> { throw new AssertionError("No collection expected"); },
                gateway, ignored -> List.of(), 3, 2);
        List<ScopeItem> scope = java.util.stream.IntStream.rangeClosed(1, 8)
                .mapToObj(id -> item(Integer.toString(id), "Job " + id)).toList();
        Thread caller = Thread.currentThread();
        List<ProgressSnapshot> updates = new ArrayList<>();

        workflow.jobFacts("parallel-run", scope, update -> {
            assertSame(caller, Thread.currentThread());
            updates.add(update);
        });

        assertEquals(3, maximum.get());
        assertEquals(0, active.get());
        assertEquals(8, seen.size());
        for (int group = 1; group <= 4; group++) {
            assertEquals(List.of(Integer.toString(group * 2 - 1), Integer.toString(group * 2)),
                    groups.get("linkedin:job_facts:group-" + group));
        }
        assertEquals(java.util.stream.IntStream.rangeClosed(0, 8).mapToObj(n -> n + " / 8").toList(),
                updates.stream().filter(update -> update.action().equals("Extracting facts"))
                        .map(update -> update.fields().get("Job facts")).toList());
        assertTrue(updates.stream().noneMatch(update -> update.fields().containsKey("Current vacancy")));
        assertEquals("pending", gateway.batchStatuses.get("parallel-run"));
    }

    @Test
    void failedGroupDoesNotStartItsNextVacancyOrQueuedGroups() {
        FakeProcessingGateway gateway = new FakeProcessingGateway(List.of());
        gateway.factsFailure = new IllegalStateException("failed first turn");
        OrchestratorApi workflow = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("No collection expected"); },
                (urls, prefix, progress) -> { throw new AssertionError("No collection expected"); },
                gateway, ignored -> List.of(), 1, 2);

        assertSame(gateway.factsFailure, assertThrows(IllegalStateException.class,
                () -> workflow.jobFacts("failed-run",
                        List.of(item("1", "Java"), item("2", "Java"), item("3", "Java")))));
        assertEquals(List.of("start-analysis:failed-run", "job-facts:1"), gateway.calls);
        assertEquals("failed", gateway.batchStatuses.get("failed-run"));
    }

    private static CollectionReport report(String status, List<ScopeItem> scope) {
        return new CollectionReport(
                "linkedin",
                "run-1",
                status,
                scope.size(),
                scope,
                Map.of("raw_saved", scope.size()),
                List.of(),
                ""
        );
    }

    @Test void savedDuplicateSkipsAgentsWithoutNewComparisons() throws Exception {
        var original = item("1", "Java");
        var duplicate = item("2", "Java");
        var gateway = new FakeProcessingGateway(List.of());
        gateway.recoveredScope = List.of(original, duplicate);
        gateway.duplicateJobs.add(JobKey.of(duplicate));
        var workflow = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("No collection on resume"); },
                (urls, prefix, progress) -> { throw new AssertionError("No URL collection"); }, gateway,
                progress -> List.of(), 1, 10,
                (runId, progress) -> { });

        var result = workflow.resume("duplicate-run");

        assertEquals(List.of(original, duplicate), result.processedScope());
        assertEquals(2, result.savedCount());
        assertEquals(List.of(original), gateway.scope);
        assertEquals(List.of(new JobKey("linkedin", "1")), gateway.factsJobs);
        assertEquals(List.of(new JobKey("linkedin", "1")), gateway.fitJobs);
        assertEquals(List.of(new JobKey("linkedin", "1")), gateway.interestJobs);
        assertTrue(gateway.calls.indexOf("save-scored:1") < gateway.calls.indexOf("save-scored:2:inherit-fit"));
        assertEquals("SAVED", gateway.states.get(JobKey.of(duplicate)));
    }

    @Test void vacanciesWithoutDuplicateLinksProcessNormally() throws Exception {
        var scope = List.of(item("1", "Java"), item("2", "Java"));
        var gateway = new FakeProcessingGateway(List.of());
        gateway.recoveredScope = scope;
        var workflow = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("No collection on resume"); },
                (urls, prefix, progress) -> { throw new AssertionError("No URL collection"); }, gateway,
                progress -> List.of(), 1, 10, (runId, progress) -> { });

        var result = workflow.resume("duplicate-run");

        var keys = scope.stream().map(JobKey::of).toList();
        assertEquals(scope, result.processedScope());
        assertEquals(keys, gateway.factsJobs);
        assertEquals(keys, gateway.fitJobs);
        assertEquals(keys, gateway.interestJobs);
        assertFalse(gateway.calls.stream().anyMatch(call -> call.endsWith(":inherit-fit")));
    }

    @Test void resumeFinalizesPendingDuplicateAfterOriginalWasSaved() throws Exception {
        var original = item("1", "Java");
        var duplicate = item("2", "Java");
        var gateway = new FakeProcessingGateway(List.of());
        gateway.recoveredScope = List.of(original, duplicate);
        gateway.states.put(JobKey.of(original), "SAVED");
        gateway.duplicateJobs.add(JobKey.of(duplicate));
        var workflow = new OrchestratorApi(
                (selection, settings, progress) -> { throw new AssertionError("No collection on resume"); },
                (urls, prefix, progress) -> { throw new AssertionError("No URL collection"); }, gateway,
                progress -> List.of(), 1, 10,
                (runId, progress) -> { });

        var result = workflow.resume("duplicate-run");

        assertEquals(List.of(original, duplicate), result.processedScope());
        assertEquals(1, result.savedCount());
        assertTrue(gateway.factsJobs.isEmpty());
        assertTrue(gateway.fitJobs.isEmpty());
        assertTrue(gateway.interestJobs.isEmpty());
        assertEquals(List.of("save-scored:2:inherit-fit"), gateway.calls);
        assertEquals("SAVED", gateway.states.get(JobKey.of(duplicate)));
    }

    private static ScopeItem item(String id, String title) {
        return new ScopeItem("linkedin", id, title);
    }

    private static List<String> ids(List<ScopeItem> scope) {
        return scope.stream().map(ScopeItem::jobId).toList();
    }

    @Test void resumeDistinguishesSameIdInTwoSourcesWhenOnlyOneIsRejected() throws Exception {
        var gateway = new FakeProcessingGateway(List.of());
        var linkedin = item("123", "Java");
        var justjoin = new ScopeItem("justjoin", "123", "Marketing");
        gateway.recoveredScope = List.of(linkedin, justjoin);
        gateway.rejectedJobs = List.of(JobKey.of(justjoin));
        var workflow = new OrchestratorApi((selection, settings, progress) -> { throw new AssertionError("No collection on resume"); }, gateway);
        var result = workflow.resume("mixed-run");
        assertEquals("mixed", result.source());
        assertEquals(List.of(linkedin), result.processedScope());
        assertEquals("SAVED", gateway.states.get(JobKey.of(linkedin)));
        assertEquals("NONRELEVANT", gateway.states.get(JobKey.of(justjoin)));
        assertEquals(List.of(JobKey.of(linkedin)), gateway.factsJobs);
        assertEquals(List.of(JobKey.of(linkedin)), gateway.fitJobs);
    }

    @Test void analysisAndSaveKeepSourceForBothPublicationsWithTheSameId() throws Exception {
        var gateway = new FakeProcessingGateway(List.of());
        var scope = List.of(item("123", "Java"), new ScopeItem("justjoin", "123", "Java"));
        gateway.recoveredScope = scope;
        var workflow = new OrchestratorApi((selection, settings, progress) -> { throw new AssertionError("No collection on resume"); }, gateway);
        var result = workflow.resume("mixed-run");
        var keys = scope.stream().map(JobKey::of).toList();
        assertEquals(scope, result.processedScope());
        assertEquals(keys, gateway.factsJobs);
        assertEquals(keys, gateway.fitJobs);
        assertEquals(keys, gateway.interestJobs);
        assertEquals(keys, gateway.savedJobs);
        assertEquals(2, result.savedCount());
    }

    @Test void filterCannotRejectAnotherSourceUsingAnIdThatExistsInScope() {
        var gateway = new FakeProcessingGateway(List.of());
        gateway.recoveredScope = List.of(item("123", "Java"));
        gateway.rejectedJobs = List.of(new JobKey("justjoin", "123"));
        var workflow = new OrchestratorApi((selection, settings, progress) -> { throw new AssertionError(); }, gateway);
        assertThrows(IllegalArgumentException.class, () -> workflow.resume("run"));
        assertTrue(gateway.markedIds.isEmpty());
        assertTrue(gateway.factsJobs.isEmpty());
    }

    @Test void configuredWorkflowProcessesEitherSourceOrBothAndResumeDoesNotCollectAgain() throws Exception {
        for (String mode : List.of("linkedin", "justjoin", "mixed")) {
            var scope = mode.equals("mixed") ? List.of(item("123", "Java"), new ScopeItem("justjoin", "123", "Java"))
                    : List.of(new ScopeItem(mode, "123", "Java"));
            var gateway = new FakeProcessingGateway(List.of());
            var collects = new java.util.concurrent.atomic.AtomicInteger();
            var contributions = scope.stream().map(item -> new com.seeker.collector.common.SourceCollectionResult(
                    item.source(), "complete", 1, 1, Map.of("raw_saved", 1), "limit_reached", "")).toList();
            var collected = new CollectionReport(mode, "run-1", "complete", scope.size(), scope,
                    Map.of("raw_saved", scope.size()), List.of(), "", contributions);
            var deduplicated = new ArrayList<String>();
            var workflow = new OrchestratorApi((selection, settings, progress) -> {
                assertNull(selection, "Default workflow delegates selection to the collector config");
                assertNull(settings, "Default loading belongs to Collector");
                collects.incrementAndGet(); return collected;
            }, (urls, prefix, progress) -> { throw new AssertionError("Not URL collection"); }, gateway,
                    progress -> List.of(), 1, 10, (id, progress) -> deduplicated.add(id));
            var updates = new ArrayList<ProgressSnapshot>();
            var result = workflow.processBatch(updates::add);
            assertEquals(mode, result.source());
            assertEquals(scope, result.processedScope());
            assertEquals(scope.size(), result.savedCount());
            assertEquals(contributions, result.collection().sourceResults());
            assertEquals(List.of("run-1"), deduplicated);
            assertEquals(scope.stream().map(JobKey::of).toList(), gateway.factsJobs);
            if (mode.equals("mixed")) assertEquals(List.of("linkedin:123", "justjoin:123"), updates.stream()
                    .filter(update -> update.action().equals("Evaluating fit"))
                    .map(update -> update.fields().get("Current vacancy")).toList());
            gateway.recoveredScope = scope;
            gateway.batchStatuses.put("run-1", "failed");
            var resumed = workflow.resume("run-1");
            assertEquals(scope, resumed.processedScope());
            assertEquals(0, resumed.savedCount());
            assertEquals(1, collects.get());
            assertEquals(List.of("run-1", "run-1"), deduplicated);
        }
    }

    @Test void explicitJustJoinSelectionIsPassedToTheCollector() throws Exception {
        var gateway = new FakeProcessingGateway(List.of());
        var workflow = new OrchestratorApi((selection, settings, progress) -> {
            assertEquals("justjoin", selection);
            assertNull(settings);
            return new CollectionReport("justjoin", "run", "complete", 1,
                    List.of(new ScopeItem("justjoin", "123", "Java")), Map.of("raw_saved", 1), List.of(), "");
        }, gateway);
        assertEquals("justjoin", workflow.processBatch("justjoin").source());
    }

    @Test void explicitSnapshotsPassUnchangedThroughConsecutiveBatchRuns() throws Exception {
        var first = new com.seeker.collector.common.CollectionSettings(List.of("linkedin"),
                new com.seeker.collector.common.CollectionSettings.LinkedIn(List.of("Java"), List.of("Poland"), List.of(),
                        List.of("remote"), List.of("remote"), List.of(), "week", 4), null);
        var second = new com.seeker.collector.common.CollectionSettings(List.of("justjoin"), null,
                new com.seeker.collector.common.CollectionSettings.JustJoin("kotlin", "all-locations", "7",
                        List.of("en"), List.of("senior"), "DESC", "published", 0));
        var seen = new ArrayList<com.seeker.collector.common.CollectionSettings>();
        var gateway = new FakeProcessingGateway(List.of());
        var workflow = new OrchestratorApi((selection, settings, progress) -> {
            assertNull(selection);
            seen.add(settings);
            var source = settings.sources().getFirst();
            int limit = source.equals("linkedin") ? settings.linkedin().limit() : settings.justjoin().limit();
            return new CollectionReport(source, "explicit-" + seen.size(), "complete", 1,
                    List.of(new ScopeItem(source, "1", "Java")), Map.of("raw_saved", 1), List.of(), "",
                    List.of(new com.seeker.collector.common.SourceCollectionResult(source, "complete", limit, 1,
                            Map.of("raw_saved", 1), "done", "")), settings);
        }, gateway);
        var firstResult = workflow.processBatch(first);
        var secondResult = workflow.processBatch(second);
        assertSame(first, seen.get(0));
        assertSame(second, seen.get(1));
        assertSame(first, firstResult.collection().settings());
        assertSame(second, secondResult.collection().settings());
        assertEquals(4, firstResult.collection().sourceResults().getFirst().limit());
        assertEquals(0, secondResult.collection().sourceResults().getFirst().limit());
        assertEquals(List.of(new JobKey("linkedin", "1"), new JobKey("justjoin", "1")), gateway.factsJobs);
    }

    private static class FakeProcessingGateway implements ProcessingGateway {
        private final List<JobKey> factsJobs = new ArrayList<>();
        private final List<JobKey> fitJobs = new ArrayList<>();
        private final List<JobKey> interestJobs = new ArrayList<>();
        private final List<JobKey> savedJobs = new ArrayList<>();
        private final List<String> rejectedIds;
        private List<JobKey> rejectedJobs;
        private final List<String> calls = new ArrayList<>();
        private final Map<JobKey, String> states = new HashMap<>();
        private final Set<JobKey> duplicateJobs = new HashSet<>();
        private List<ScopeItem> recoveredScope = List.of();
        private int filterInvocations;
        private String runId;
        private List<ScopeItem> scope = List.of();
        private String markedSource;
        private List<String> markedIds = new ArrayList<>();
        private RuntimeException factsFailure;
        private UsageLimitExceededException usageLimit;
        private String limitStage;
        private Integer confirmedSaved;
        private final Map<String, String> batchStatuses = new HashMap<>();
        private final Map<String, String> batchStages = new HashMap<>();
        private final List<String> batchUpdates = new ArrayList<>();

        private FakeProcessingGateway(List<String> rejectedIds) {
            this.rejectedIds = rejectedIds;
        }

        @Override
        public void updateBatch(String runId, String status, String stage, String message) {
            batchUpdates.add(status + ":" + stage);
            batchStatuses.put(runId, status);
            batchStages.putIfAbsent(runId, "Collection");
            if (!stage.isEmpty()) batchStages.put(runId, stage);
        }

        @Override
        public List<ScopeItem> loadCollectedScope(String runId) {
            if ("running".equals(batchStatuses.get(runId))) {
                throw new IllegalStateException("Batch is already running: " + runId);
            }
            if ("complete".equals(batchStatuses.get(runId))) {
                throw new IllegalStateException("Batch is already complete: " + runId);
            }
            return recoveredScope;
        }

        @Override
        public List<JobStatus> loadStatuses(List<ScopeItem> scope) {
            for (ScopeItem item : scope) {
                states.putIfAbsent(JobKey.of(item), "CLEANED");
            }
            return scope.stream().map(item -> new JobStatus(item.source(), item.jobId(),
                    states.get(JobKey.of(item)), duplicateJobs.contains(JobKey.of(item)))).toList();
        }

        @Override
        public AgentFilterResult runRelevanceFilter(String runId, List<ScopeItem> scope)
                throws UsageLimitExceededException {
            if (usageLimit != null && "filter".equals(limitStage)) throw usageLimit;
            calls.add("filter:" + runId);
            filterInvocations++;
            this.runId = runId;
            this.scope = scope;
            return new AgentFilterResult(rejectedJobs != null ? rejectedJobs : rejectedIds == null ? null :
                    rejectedIds.stream().map(id -> id == null ? null : new JobKey("linkedin", id)).toList());
        }

        @Override
        public void markRelevance(
                List<ScopeItem> scope, List<JobKey> jobs
        ) {
            List<String> jobIds = jobs.stream().map(JobKey::jobId).toList();
            calls.add("mark-relevance:" + String.join(",", jobIds));
            markedSource = scope.getFirst().source();
            markedIds = List.copyOf(jobIds);
            for (ScopeItem item : scope) {
                states.put(JobKey.of(item), jobs.contains(JobKey.of(item))
                        ? "NONRELEVANT" : "RELEVANT");
            }
        }

        @Override
        public void initializeAnalysisRun(String runId, int parallelAgents, int vacanciesPerAgent) {
            calls.add("start-analysis:" + runId);
        }

        @Override
        public String extractJobFacts(
                String runId,
                String source,
                String jobId,
                String target,
                String threadId
        ) throws UsageLimitExceededException {
            if (usageLimit != null && "job_facts".equals(limitStage)) throw usageLimit;
            calls.add("job-facts:" + jobId);
            factsJobs.add(new JobKey(source, jobId));
            if (factsFailure != null) throw factsFailure;
            states.put(new JobKey(source, jobId), "ANALYZED");
            return threadId == null ? target : threadId;
        }

        @Override
        public String evaluateCandidateFit(
                String runId,
                String source,
                String jobId,
                String target,
                String threadId
        ) throws UsageLimitExceededException {
            if (usageLimit != null && "candidate_fit".equals(limitStage)) throw usageLimit;
            calls.add("candidate-fit:" + jobId);
            fitJobs.add(new JobKey(source, jobId));
            return threadId == null ? target : threadId;
        }

        @Override
        public void calculateJobInterest(String source, String jobId) {
            calls.add("job-interest:" + jobId);
            interestJobs.add(new JobKey(source, jobId));
            states.put(new JobKey(source, jobId), "SCORED");
        }

        @Override
        public int saveScored(List<ScopeItem> scope, boolean inheritFit) {
            List<String> jobIds = ids(scope);
            savedJobs.addAll(scope.stream().map(JobKey::of).toList());
            calls.add("save-scored:" + String.join(",", jobIds) + (inheritFit ? ":inherit-fit" : ""));
            scope.forEach(item -> states.put(JobKey.of(item), "SAVED"));
            return confirmedSaved == null ? jobIds.size() : confirmedSaved;
        }

    }
}
