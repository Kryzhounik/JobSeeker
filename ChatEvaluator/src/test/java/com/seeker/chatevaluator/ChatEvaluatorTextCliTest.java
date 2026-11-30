package com.seeker.chatevaluator;

import com.seeker.tools.cli.CliRunner;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ChatEvaluatorTextCliTest {
    private final ChatEvaluatorApi api = mock(ChatEvaluatorApi.class);
    private final ByteArrayOutputStream output = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errors = new ByteArrayOutputStream();
    private final PrintWriter stdout = new PrintWriter(output, true, StandardCharsets.UTF_8);
    private final PrintWriter stderr = new PrintWriter(errors, true, StandardCharsets.UTF_8);

    private int run(String... args) {
        return CliRunner.run(new ChatEvaluatorAdapter(api), stdout, stderr, args);
    }

    @Test
    void evaluateTextDelegatesOnceAndPrintsResultAsJson() throws Exception {
        GptEvaluation.Result result = new GptEvaluation.Result(17, "Ответ — 👍\nОценка", "2026-11-30T10:00:00Z");
        when(api.evaluateText(17)).thenReturn(result);

        assertEquals(0, run("evaluate-text", "17"));

        String json = output.toString(StandardCharsets.UTF_8);
        assertTrue(json.contains("\"jobId\":17"));
        assertTrue(json.contains("Ответ — 👍\\nОценка"));
        assertTrue(json.contains("2026-11-30T10:00:00Z"));
        verify(api).evaluateText(17);
        verifyNoMoreInteractions(api);
        assertEquals("", errors.toString(StandardCharsets.UTF_8));
    }

    @Test
    void missingExtraAndNonnumericIdsAreRejectedWithoutCallingApi() {
        for (String[] args : new String[][]{
                {"evaluate-text"}, {"evaluate-text", "abc"},
                {"evaluate-text", "17", "extra"}
        }) assertEquals(2, run(args));

        verifyNoInteractions(api);
        assertEquals("", output.toString(StandardCharsets.UTF_8));
    }

    @Test
    void operationalFailureReturnsOneOnStderr() throws Exception {
        when(api.evaluateText(17)).thenThrow(new IllegalStateException("evaluation failed"));

        assertEquals(1, run("evaluate-text", "17"));

        assertEquals("", output.toString(StandardCharsets.UTF_8));
        assertEquals("evaluation failed" + System.lineSeparator(), errors.toString(StandardCharsets.UTF_8));
    }
}
