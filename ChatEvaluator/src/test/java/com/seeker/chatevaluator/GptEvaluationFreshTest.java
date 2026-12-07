package com.seeker.chatevaluator;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class GptEvaluationFreshTest {
    private static final int JOB_ID = 42;

    private static final class Store implements GptEvaluation.Store {
        GptEvaluation.Result saved = new GptEvaluation.Result(JOB_ID, "Previous", "before");
        Exception saveFailure;
        final List<String> events = new ArrayList<>();

        @Override public Integer findJobId(String url) { throw new AssertionError("No URL lookup expected"); }
        @Override public GptEvaluation.Result load(int jobId) {
            events.add("load:" + jobId);
            return saved;
        }
        @Override public void save(int jobId, String answer, String evaluatedAt) throws Exception {
            events.add("save:" + jobId);
            if (saveFailure != null) throw saveFailure;
            saved = new GptEvaluation.Result(jobId, answer, evaluatedAt);
        }
    }

    @Test
    void eachFreshEvaluationSkipsCacheAndReplacesAnswerAndTimestamp() throws Exception {
        Store store = new Store();
        List<String> messages = new ArrayList<>();
        GptEvaluation evaluation = new GptEvaluation(message -> {
            messages.add(message);
            return "Updated " + messages.size();
        }, store);

        GptEvaluation.Result first = evaluation.runFresh("Saved vacancy text", JOB_ID);
        GptEvaluation.Result second = evaluation.runFresh("Saved vacancy text", JOB_ID);

        assertEquals(List.of("Saved vacancy text", "Saved vacancy text"), messages);
        assertEquals(List.of("save:42", "save:42"), store.events);
        assertEquals("Updated 1", first.answer());
        assertEquals("Updated 2", second.answer());
        assertEquals("Updated 2", store.saved.answer());
        assertNotEquals("before", first.evaluatedAt());
        assertFalse(java.time.Instant.parse(second.evaluatedAt()).isBefore(
                java.time.Instant.parse(first.evaluatedAt())));
        assertEquals(second, store.saved);
    }

    @Test
    void evaluatorFailureLeavesExistingAnswerUntouchedAndDoesNotSave() {
        Store store = new Store();
        GptEvaluation.Result previous = store.saved;
        IOException failure = new IOException("evaluation failed");
        GptEvaluation evaluation = new GptEvaluation(message -> { throw failure; }, store);

        assertSame(failure, assertThrows(IOException.class,
                () -> evaluation.runFresh("Saved vacancy text", JOB_ID)));

        assertSame(previous, store.saved);
        assertTrue(store.events.isEmpty());
    }

    @Test
    void saveFailureReturnsReceivedAnswerWithoutRetry() {
        Store store = new Store();
        GptEvaluation.Result previous = store.saved;
        store.saveFailure = new IOException("disk full");
        GptEvaluation evaluation = new GptEvaluation(message -> "New answer", store);

        GptEvaluation.SaveException failure = assertThrows(GptEvaluation.SaveException.class,
                () -> evaluation.runFresh("Saved vacancy text", JOB_ID));

        assertEquals("New answer", failure.answer());
        assertSame(store.saveFailure, failure.getCause());
        assertSame(previous, store.saved);
        assertEquals(List.of("save:42"), store.events);
    }
}
