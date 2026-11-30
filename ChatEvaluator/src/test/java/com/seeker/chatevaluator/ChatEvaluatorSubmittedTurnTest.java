package com.seeker.chatevaluator;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ChatEvaluatorSubmittedTurnTest {
    private static final ChatEvaluatorRunner.Turn OLD = new ChatEvaluatorRunner.Turn(
            "old", "old-user", "Earlier question", "old-assistant", "Earlier answer", true);

    @Test
    void acceptsLineEndingDifferencesAndStripsOuterWhitespace() {
        String submitted = "  First line\r\nSecond line\rThird line  ";
        ChatEvaluatorRunner.Turn visible = new ChatEvaluatorRunner.Turn(
                "new", "new-user", "First line\nSecond line\nThird line", "", "", false);

        assertSame(visible, ChatEvaluatorRunner.submittedTurn(List.of(OLD), List.of(OLD, visible), submitted, true));
    }

    @Test
    void rejectsDifferentTextOrReusedTurnIdentifiers() {
        ChatEvaluatorRunner.Turn changedText = new ChatEvaluatorRunner.Turn(
                "new", "new-user", "First line\nChanged", "", "", false);
        ChatEvaluatorRunner.Turn reusedKey = new ChatEvaluatorRunner.Turn(
                "old", "new-user", "First line\nSecond", "", "", false);
        ChatEvaluatorRunner.Turn reusedUser = new ChatEvaluatorRunner.Turn(
                "new", "old-user", "First line\nSecond", "", "", false);

        for (ChatEvaluatorRunner.Turn turn : List.of(changedText, reusedKey, reusedUser))
            assertNull(ChatEvaluatorRunner.submittedTurn(List.of(OLD), List.of(OLD, turn),
                    "First line\r\nSecond", true));
    }
}
