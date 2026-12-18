package com.seeker.chatevaluator;

import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Local offline page only; no managed profile, external site, or live conversation. */
class ChatEvaluatorTextSubmissionTest {
    private static Playwright playwright;
    private static Browser browser;

    @BeforeAll
    static void openBrowser() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
    }

    @AfterAll
    static void closeBrowser() {
        if (browser != null) browser.close();
        if (playwright != null) playwright.close();
    }

    @Test
    void multilineTextIsSubmittedAndCorrelatedWithTheFullUnicodeAnswer() throws Exception {
        try (var context = browser.newContext()) {
            context.setOffline(true);
            Page page = context.newPage();
            page.setContent("""
                <div data-turn-key="old">
                  <div data-chatgpt-search-unit-key="old:user"
                       data-chatgpt-search-message-ids="old-user">Earlier question</div>
                  <div data-chatgpt-search-unit-key="old:assistant"
                       data-chatgpt-search-message-ids="old-assistant">Earlier answer</div>
                </div>
                <div id="outside" contenteditable="true">Unrelated editor</div>
                <form>
                  <div id="prompt-textarea" contenteditable="true"></div>
                  <button type="submit">Send</button>
                </form>
                <script>
                  window.sends = 0;
                  // Native multiline insertion emits several events; line breaks have null data.
                  let messageText = '';
                  document.querySelector('#prompt-textarea').addEventListener('input', event => {
                    messageText += event.data ?? '\\n';
                  });
                  document.querySelector('form').addEventListener('submit', event => {
                    event.preventDefault();
                    window.sends++;
                    const text = messageText.replace(/\\r\\n?/g, '\\n').trim();
                    const turn = document.createElement('div');
                    turn.dataset.turnKey = 'new';
                    turn.innerHTML = `<div data-chatgpt-search-unit-key="new:user"
                      data-chatgpt-search-message-ids="new-user"></div>
                      <div data-chatgpt-search-unit-key="new:assistant"
                      data-chatgpt-search-message-ids="new-assistant">Полный ответ — 👍</div>`;
                    turn.insertAdjacentHTML('beforeend', '<div data-talvt-turn-state="complete"></div>');
                    turn.querySelector('[data-chatgpt-search-unit-key="new:user"]').innerText = text;
                    document.body.append(turn);
                    document.querySelector('#prompt-textarea').innerText = '';
                  });
                </script>
                """);
            String text = "First line\r\n\r\nSecond line — Unicode ✓";

            assertEquals("Полный ответ — 👍", ChatEvaluatorRunner.sendAndAwait(page, page.url(), text));
            assertEquals(1, ((Number) page.evaluate("window.sends")).intValue());
        }
    }

    @Test
    void showMoreButtonTextDoesNotChangeSubmittedTurnCorrelation() throws Exception {
        try (var context = browser.newContext()) {
            context.setOffline(true);
            Page page = context.newPage();
            page.setContent("""
                <div data-turn-key="old">
                  <div data-chatgpt-search-unit-key="old:user"
                       data-chatgpt-search-message-ids="old-user">Earlier question</div>
                  <div data-chatgpt-search-unit-key="old:assistant"
                       data-chatgpt-search-message-ids="old-assistant">Earlier answer</div>
                </div>
                <form>
                  <div id="prompt-textarea" contenteditable="true"></div>
                  <button type="submit">Send</button>
                </form>
                <script>
                  window.sends = 0;
                  // Native multiline insertion emits several events; line breaks have null data.
                  let messageText = '';
                  document.querySelector('#prompt-textarea').addEventListener('input', event => {
                    messageText += event.data ?? '\\n';
                  });
                  document.querySelector('form').addEventListener('submit', event => {
                    event.preventDefault();
                    window.sends++;
                    const text = messageText.replace(/\\r\\n?/g, '\\n').trim();
                    const turn = document.createElement('div');
                    turn.dataset.turnKey = 'new';
                    turn.innerHTML = `<div data-chatgpt-search-unit-key="new:user"
                      data-chatgpt-search-message-ids="new-user"><div class="whitespace-pre-wrap"></div>
                      <button type="button">Показать ещё</button></div>
                      <div data-chatgpt-search-unit-key="new:assistant"
                      data-chatgpt-search-message-ids="new-assistant">Полный ответ — 👍</div>`;
                    turn.insertAdjacentHTML('beforeend', '<div data-talvt-turn-state="complete"></div>');
                    turn.querySelector('.whitespace-pre-wrap').innerText = text;
                    document.body.append(turn);
                    document.querySelector('#prompt-textarea').innerText = '';
                  });
                </script>
                """);
            String text = "First line\r\n\r\nSecond line — Unicode ✓";

            assertEquals("Полный ответ — 👍", ChatEvaluatorRunner.sendAndAwait(page, page.url(), text));
            assertEquals(1, ((Number) page.evaluate("window.sends")).intValue());
        }
    }

    @Test
    void paragraphEditorReconstructsOriginalLinesAndUnicode() throws Exception {
        try (var context = browser.newContext()) {
            context.setOffline(true);
            Page page = context.newPage();
            page.setContent("<form><div id='prompt-textarea' contenteditable='true'>"
                    + "<p>N-iX</p><p data-empty-paragraph='true'><br class='ProseMirror-trailingBreak'></p>"
                    + "<p>Middle Strong Java Engineer — ✓</p></div></form>");

            assertEquals("N-iX\n\nMiddle Strong Java Engineer — ✓", ChatEvaluatorRunner.enteredMessage(page));
        }
    }

    @Test
    void paragraphEditorPreservesHardBreaksAndIgnoresTrailingBreak() throws Exception {
        try (var context = browser.newContext()) {
            context.setOffline(true);
            Page page = context.newPage();
            page.setContent("<form><div id='prompt-textarea' contenteditable='true'>"
                    + "<p>First<br>Second<br class='ProseMirror-trailingBreak'></p>"
                    + "<p>Last ✓</p></div></form>");

            assertEquals("First\nSecond\nLast ✓", ChatEvaluatorRunner.enteredMessage(page));
        }
    }
}
