package com.seeker.chatevaluator;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.TimeoutError;
import com.seeker.browser.BrowserInteraction;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatEvaluatorFillTimeoutTest {
    private static final String MESSAGE = "First line\r\n\r\nSecond line — Unicode ✓";
    private static final String NORMALIZED = "First line\n\nSecond line — Unicode ✓";

    @Test
    void timeoutAfterFullTextWasInsertedAcceptsItWithoutRefilling() throws Exception {
        Page page = mock(Page.class);
        Locator composer = mock(Locator.class);
        BrowserInteraction interaction = mock(BrowserInteraction.class);
        when(page.locator(anyString())).thenReturn(composer);
        doAnswer(invocation -> {
            assertEquals(NORMALIZED, invocation.getArgument(0));
            throw new TimeoutError("fill timed out after insertion");
        }).when(composer).fill(anyString(), any());
        when(interaction.await(anyString(), any(), any())).thenAnswer(invocation -> {
            BrowserInteraction.Probe<?> probe = invocation.getArgument(2);
            Object result = probe.poll().result();
            assertEquals(Boolean.TRUE, result);
            return result;
        });

        try (MockedStatic<BrowserInteraction> reads = org.mockito.Mockito.mockStatic(
                BrowserInteraction.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
            reads.when(() -> BrowserInteraction.read(any(Page.class), anyString(), any()))
                    .thenReturn(NORMALIZED);

            ChatEvaluatorRunner.enterMessage(page, interaction, MESSAGE);
        }

        verify(composer, times(1)).fill(anyString(), any());
        verify(interaction, times(1)).await(anyString(), any(), any());
    }

    @Test
    void timeoutWithoutExpectedTextFailsWithoutRefilling() throws Exception {
        Page page = mock(Page.class);
        Locator composer = mock(Locator.class);
        BrowserInteraction interaction = mock(BrowserInteraction.class);
        when(page.locator(anyString())).thenReturn(composer);
        doAnswer(invocation -> {
            assertEquals(NORMALIZED, invocation.getArgument(0));
            throw new TimeoutError("fill timed out before insertion");
        }).when(composer).fill(anyString(), any());
        when(interaction.await(anyString(), any(), any())).thenAnswer(invocation -> {
            BrowserInteraction.Probe<?> probe = invocation.getArgument(2);
            BrowserInteraction.Observation<?> observation = probe.poll();
            if (observation.result() == null) throw new IOException("editor text did not match");
            return observation.result();
        });

        try (MockedStatic<BrowserInteraction> reads = org.mockito.Mockito.mockStatic(
                BrowserInteraction.class, org.mockito.Mockito.CALLS_REAL_METHODS)) {
            reads.when(() -> BrowserInteraction.read(any(Page.class), anyString(), any()))
                    .thenReturn("partially inserted");

            assertThrows(IOException.class, () -> ChatEvaluatorRunner.enterMessage(page, interaction, MESSAGE));
        }

        verify(composer, times(1)).fill(anyString(), any());
        verify(interaction, times(1)).await(anyString(), any(), any());
    }
}
