package com.seeker.chatevaluator;

import com.google.gson.JsonObject;
import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.PlaywrightException;
import com.microsoft.playwright.Request;
import com.microsoft.playwright.TimeoutError;
import com.seeker.logging.LogException;
import com.seeker.browser.ManagedBrowser;
import com.seeker.browser.BrowserInteraction;
import com.seeker.browser.LinkedInJobPage;
import com.seeker.tools.LinkedInJobAvailability;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Properties;
import java.util.Set;

/** Sends a vacancy message to the configured existing ChatGPT conversation. */
public final class ChatEvaluatorRunner {
    private static final String CHAT_CONFIG = "Data/chat_evaluator/config.properties";
    private static final String LINKEDIN_CONFIG = "Driver/collector/config/linkedin.properties";
    private static final String COMPOSER_SELECTOR = "form #prompt-textarea, "
            + "form [contenteditable='true'][data-testid='prompt-textarea'], "
            + "form [contenteditable='true'][role='textbox']";

    private ChatEvaluatorRunner() { }

    static String evaluateInBrowser(Path projectRoot, String vacancyUrl) throws Exception {
        return evaluateMessage(projectRoot, vacancyUrl, vacancyUrl);
    }

    static String evaluateTextInBrowser(Path projectRoot, String text) throws Exception {
        return evaluateMessage(projectRoot, text, null);
    }

    private static String evaluateMessage(Path projectRoot, String message, String vacancyUrl) throws Exception {
        Path root = projectRoot.toAbsolutePath().normalize();
        Properties chat = load(root.resolve(CHAT_CONFIG));
        String chatUrl = required(chat, "chat.url", root.resolve(CHAT_CONFIG));
        Properties linkedin = load(root.resolve(LINKEDIN_CONFIG));
        Path profile = root.resolve(ManagedBrowser.LINKEDIN_PROFILE_DIRECTORY);
        String channel = linkedin.getProperty("browserChannel", "chrome").strip();

        boolean availabilityConfirmed = vacancyUrl == null
                || availableViaHttp(() -> LinkedInJobAvailability.fetch(vacancyUrl));
        try (ManagedBrowser browser = ManagedBrowser.connect(profile, channel)) {
            if (!availabilityConfirmed) requireAvailableVacancyInBrowser(browser, vacancyUrl);
            Page page = findConversation(browser.context().pages(), chatUrl);
            boolean openConversation = page == null;
            if (openConversation) page = browser.newBackgroundPage();
            browser.keepOpen(page);
            enableFocusEmulation(browser, page);
            page.setDefaultTimeout(30_000);
            prepareConversation(page, chatUrl, openConversation);
            return sendAndAwait(page, chatUrl, message);

        }
    }

    static Locator messageComposer(Page page) {
        return page.locator(":is(" + COMPOSER_SELECTOR + "):visible");
    }

    private static boolean conversationData(Request request) {
        String path = URI.create(request.url()).getPath();
        return isConversationDataPath(path);
    }

    static boolean isConversationDataPath(String path) {
        return path != null && path.contains("/backend-api/")
                && (path.contains("conversation") || path.endsWith("/me"));
    }

    static Locator prepareConversation(Page page, String chatUrl, boolean navigate) throws IOException {
        try (var interaction = new BrowserInteraction(page, ChatEvaluatorRunner::conversationData)) {
            if (navigate) interaction.open("opening the conversation", chatUrl);
            String[] previousKey = {""};
            int[] stable = {0};
            return interaction.await("preparing the conversation", BrowserInteraction.LOAD, () -> {
                Map<?, ?> state = conversationState(page);
                String stage = state.get("stage").toString();
                if (stage.equals("sign-in required") || stage.equals("Cloudflare verification required"))
                    throw new IOException(stage + ". Complete it manually in the managed browser");
                requireConversation(page, chatUrl);
                if (interaction.hasPendingData()) {
                    stable[0] = 0;
                    previousKey[0] = "";
                    return BrowserInteraction.Observation.pending("", "waiting for conversation data to finish loading");
                }
                String key = state.get("key") + ":" + state.get("historyHeight");
                stable[0] = stage.equals("ready") && key.equals(previousKey[0]) ? stable[0] + 1 : 0;
                previousKey[0] = stage.equals("ready") ? key : "";
                if (stable[0] >= 2) return BrowserInteraction.Observation.ready(messageComposer(page));
                return BrowserInteraction.Observation.pending(stage + ":" + key + ":" + state.get("document"), stage);
            });
        } catch (IOException failure) {
            throw new IOException(failure.getMessage() + ". No URL was sent.", failure);
        }
    }

    private static Map<?, ?> conversationState(Page page) {
        return (Map<?, ?>) BrowserInteraction.read(page,"""
            selector => {
              const visible = node => node.getClientRects().length && getComputedStyle(node).visibility !== 'hidden';
              const has = selector => [...document.querySelectorAll(selector)].some(visible);
              const editors = [...document.querySelectorAll(selector)].filter(visible);
              const editor = editors.length === 1 ? editors[0] : null;
              const last = [...document.querySelectorAll('[data-turn-key]')].at(-1);
              // The composer is fixed; its visibility says nothing about the history position.
              let history = last?.parentElement;
              while (history && !(history.clientHeight > 0
                  && /^(auto|scroll)$/.test(getComputedStyle(history).overflowY)))
                history = history.parentElement;
              history = history || document.scrollingElement;
              if (history) history.scrollTo({top: history.scrollHeight, behavior: 'instant'});
              const atBottom = !history || history.scrollHeight - history.clientHeight - history.scrollTop <= 2;
              const user = last?.querySelector('[data-chatgpt-search-unit-key$=":user"]');
              const key = last?.getAttribute('data-turn-key')?.trim() || '';
              let stage;
              if (has('#mobile-auth-email, #mobile-auth-phone')) stage = 'sign-in required';
              else if (has('#challenge-running, #challenge-stage, iframe[src*="challenges.cloudflare.com"]'))
                stage = 'Cloudflare verification required';
              else if (!editor) stage = 'waiting for a unique message composer (matches=' + editors.length + ')';
              else if (editor.matches(':disabled') || editor.getAttribute('contenteditable') === 'false'
                       || editor.closest('[aria-disabled="true" i], [inert]')) stage = 'message composer is disabled';
              else if (!key || !user?.getAttribute('data-chatgpt-search-message-ids')?.trim()) stage = 'waiting for conversation history';
              else if (has('button[data-testid="stop-button"], button#stop-button')) stage = 'previous response is still generating';
              else if (!atBottom) stage = 'scrolling to the end of conversation';
              else stage = 'ready';
              const turns = [...document.querySelectorAll('[data-turn-key]')].map(turn => {
              const user = turn.querySelector('[data-chatgpt-search-unit-key$=":user"]');
              const assistant = Array.from(turn.querySelectorAll('[data-chatgpt-search-unit-key$=":assistant"]')).at(-1);
              const id = message => (message?.getAttribute('data-chatgpt-search-message-ids') || '').trim().split(/\\s+/)[0];
              const text = message => {
                if (!message) return '';
                // Multiline content can be text nodes separated by <br>, not child text containers.
                if (!message.querySelector(':scope > [data-conversation-role]'))
                  return message.innerText.trim();
                const body = Array.from(message.children)
                  .filter(child => !child.hasAttribute('data-conversation-role'))
                  .map(child => child.innerText).join('\\n');
                return (body || message.innerText).trim();
              };
              // Long user messages acquire a Show more button outside the actual message body.
              const userBody = user?.querySelector('.whitespace-pre-wrap');
              return [turn.getAttribute('data-turn-key') || '', id(user), userBody ? userBody.innerText.trim() : text(user),
                id(assistant), text(assistant),
                turn.querySelector('[data-talvt-turn-state]')?.getAttribute('data-talvt-turn-state') === 'complete'];
            });
              const composerText = editor ? (editor.innerText || editor.value || '') : '';
              return {stage, key, turns, historyHeight: history?.scrollHeight || 0, document: document.readyState,
                composerText, composerEmpty: !!editor && !composerText.trim()};
            }
            """, COMPOSER_SELECTOR);
    }

    private static void enableFocusEmulation(ManagedBrowser browser, Page page) {
        JsonObject focus = new JsonObject();
        focus.addProperty("enabled", true);
        browser.context().newCDPSession(page).send("Emulation.setFocusEmulationEnabled", focus);
    }

    private static void requireNoObstacle(Map<?, ?> state) throws IOException {
        String stage = state.get("stage").toString();
        if (stage.equals("sign-in required") || stage.equals("Cloudflare verification required"))
            throw new IOException(stage + ". Complete it manually in the managed browser");
    }

    static String sendAndAwait(Page page, String chatUrl, String message) throws IOException {
        try (var interaction = new BrowserInteraction(page, ChatEvaluatorRunner::conversationData)) {
            enterMessage(page, interaction, message);
            Map<?, ?> beforeState = interaction.await("checking history before sending", BrowserInteraction.ACTION, () -> {
                requireConversation(page, chatUrl);
                var state = conversationState(page);
                requireNoObstacle(state);
                if (!"ready".equals(state.get("stage")))
                    return BrowserInteraction.Observation.pending(state.get("stage").toString(), state.get("stage").toString());
                List<Turn> turns = turns(state);
                return turns.isEmpty() ? BrowserInteraction.Observation.pending("", "waiting for history")
                        : BrowserInteraction.Observation.ready(state);
            });
            List<Turn> before = turns(beforeState);
            // Editor innerText can contain layout-only newlines absent from the submitted message.
            String submittedMessage = normalizedMessage(message);
            requireConversation(page, chatUrl);
            interaction.clickOnce("sending the vacancy message",
                    "form:has(:is(" + COMPOSER_SELECTOR + ")) button[type='submit']");
            // Confirmation is a separate observation. It never dispatches another action.
            Turn submitted = interaction.await("confirming the new user message (no second submission)",
                    BrowserInteraction.RESPONSE, () -> {
                requireConversation(page, chatUrl);
                var state = conversationState(page);
                requireNoObstacle(state);
                List<Turn> turns = turns(state);
                boolean empty = Boolean.TRUE.equals(state.get("composerEmpty"));
                Turn turn = submittedTurn(before, turns, submittedMessage, empty);
                return turn == null ? BrowserInteraction.Observation.pending("", "new message ID not confirmed")
                        : BrowserInteraction.Observation.ready(turn);
            });
            String[] previous = {""};
            long[] stableSince = {0};
            return interaction.await("waiting for the answer to turn " + submitted.key(), BrowserInteraction.RESPONSE, () -> {
                requireConversation(page, chatUrl);
                var state = conversationState(page);
                requireNoObstacle(state);
                List<Turn> turns = turns(state);
                String response = completedResponse(submitted, before, turns);
                if (!response.equals(previous[0])) stableSince[0] = System.nanoTime();
                previous[0] = response;
                if (!response.isBlank() && (System.nanoTime() - stableSince[0]) / 1_000_000 >= 1500)
                    return BrowserInteraction.Observation.ready(response);
                String progress = turns.stream().filter(t -> submitted.key().equals(t.key())
                        && submitted.userId().equals(t.userId())).map(t -> t.assistantId() + ":" + t.response().length() + ":" + t.response().hashCode()).findFirst().orElse("");
                return BrowserInteraction.Observation.pending(progress, "waiting for a completed, stable answer with the matching IDs");
            });
        }
    }

    static void enterMessage(Page page, BrowserInteraction interaction, String message) throws IOException {
        // Normalize line endings before Chromium inserts multiline contenteditable text.
        String text = message.replace("\r\n", "\n").replace('\r', '\n');
        try {
            fillComposer(page, text);
        } catch (TimeoutError uncertain) {
            // fill can time out after inserting the text. Observe its result instead of inserting again.
            interaction.await("confirming the entered vacancy message", BrowserInteraction.ACTION, () -> {
                String actual = enteredMessage(page);
                if (actual != null && normalizedMessage(text).equals(normalizedMessage(actual)))
                    return BrowserInteraction.Observation.ready(true);
                return BrowserInteraction.Observation.pending("", "editor text does not match the vacancy message; no message was sent");
            });
        }
    }

    static String enteredMessage(Page page) {
        return (String) BrowserInteraction.read(page, """
            selector => {
              const editors = [...document.querySelectorAll(selector)].filter(node =>
                node.getClientRects().length && getComputedStyle(node).visibility !== 'hidden');
              if (editors.length !== 1) return null;
              const editor = editors[0];
              if (editor.value !== undefined) return editor.value;
              // ProseMirror turns each input line into a paragraph; innerText adds layout-only newlines.
              const paragraphs = [...editor.childNodes];
              if (paragraphs.length && paragraphs.every(node => node.nodeName === 'P')) {
                return paragraphs.map(paragraph => {
                  const copy = paragraph.cloneNode(true);
                  copy.querySelectorAll('br:not(.ProseMirror-trailingBreak)').forEach(br => br.replaceWith('\\n'));
                  return copy.textContent;
                }).join('\\n');
              }
              return editor.innerText || '';
            }
            """, COMPOSER_SELECTOR);
    }

    @LogException(types = TimeoutError.class,
            message = "Composer fill timed out; checking the entered text without repeating the insertion")
    private static void fillComposer(Page page, String text) {
        messageComposer(page).fill(text, new Locator.FillOptions().setTimeout(BrowserInteraction.ACTION.probeMillis()));
    }

    @FunctionalInterface
    interface AvailabilityRequest {
        HttpResponse<String> fetch() throws IOException, InterruptedException;
    }

    /** False means HTTP could not confirm availability; check with the existing browser session. */
    static boolean availableViaHttp(AvailabilityRequest request) throws IOException, InterruptedException {
        HttpResponse<String> response;
        try {
            response = request.fetch();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        } catch (IOException networkFailure) {
            return false;
        }
        String outcome;
        try {
            if (response.statusCode() == 429) return false;
            outcome = LinkedInJobAvailability.classifyResponse(response.statusCode(), response.uri(),
                    response.headers().firstValue("Content-Type").orElse(""),
                    response.body() == null ? "" : response.body());
        } catch (IllegalStateException error) {
            throw new IOException("Vacancy HTTP availability check failed: " + failureDetails(error)
                    + " The URL was not sent to ChatGPT.", error);
        }
        if (!"available".equals(outcome)) {
            throw new IOException("Vacancy is " + outcome + "; the URL was not sent to ChatGPT.");
        }
        return true;
    }

    static String failureDetails(Throwable error) {
        StringBuilder details = new StringBuilder(error.toString());
        for (Throwable cause = error.getCause(); cause != null; cause = cause.getCause()) {
            details.append("; caused by ").append(cause);
        }
        return details.toString();
    }

    private static void requireAvailableVacancyInBrowser(ManagedBrowser browser, String vacancyUrl)
            throws IOException {
        Page vacancy = browser.newBackgroundPage();
        try {
            enableFocusEmulation(browser, vacancy);
            requireAvailableVacancy(vacancy, vacancyUrl);
        } finally {
            vacancy.close();
        }
    }

    static void requireAvailableVacancy(Page vacancy, String vacancyUrl) throws IOException {
        try (var interaction = new BrowserInteraction(vacancy,
                request -> request.url().contains("/voyager/api/") && request.url().toLowerCase().contains("job"))) {
            interaction.open("opening the vacancy page", vacancyUrl);
            interaction.await("checking vacancy availability", BrowserInteraction.LOAD, () -> {
                var state = LinkedInJobPage.snapshot(vacancy);
                if (Boolean.TRUE.equals(state.get("auth"))) throw new IOException("LinkedIn requires authentication");
                if (Boolean.TRUE.equals(state.get("closed"))) throw new IOException("Vacancy is closed");
                if (!Boolean.TRUE.equals(state.get("description")))
                    return BrowserInteraction.Observation.pending(state.get("document").toString(), "waiting for the vacancy description or a closure notice");
                String html = (String) BrowserInteraction.read(vacancy, "() => document.documentElement.outerHTML", null);
                String outcome = LinkedInJobAvailability.classifyResponse(200, URI.create(vacancy.url()),
                        "text/html", html, state.get("text").toString());
                if (!"available".equals(outcome)) throw new IOException("Vacancy is " + outcome);
                return BrowserInteraction.Observation.ready(true);
            });
        } catch (IOException | IllegalStateException error) {
            throw new IOException("Vacancy browser availability check failed: " + error.getMessage()
                    + ". The URL was not sent to ChatGPT.", error);
        }
    }

    private static void requireConversation(Page page, String chatUrl) throws IOException {
        if (!sameConversation(page.url(), chatUrl)) {
            throw new IOException("The page is no longer the configured ChatGPT conversation: " + page.url());
        }
    }

    static void awaitReadyHistory(Page page, String chatUrl) throws IOException {
        prepareConversation(page, chatUrl, false);
    }

    static boolean historyReadyForMessage(Page page, List<Turn> turns) {
        if (turns.isEmpty() || turns.getLast().key().isBlank() || turns.getLast().userId().isBlank()) {
            return false;
        }
        // A stopped previous response need not be complete. Check whether the UI
        // accepts a new message without weakening completedResponse for our answer.
        return Boolean.TRUE.equals(BrowserInteraction.read(page, """
            selector => {
              const visible = node => node.getClientRects().length
                && getComputedStyle(node).visibility !== 'hidden';
              const stopping = [...document.querySelectorAll(
                'button[data-testid="stop-button"], button#stop-button'
              )].some(visible);
              const editors = [...document.querySelectorAll(selector)].filter(visible);
              const editor = editors.length === 1 ? editors[0] : null;
              return !stopping && !!editor && !editor.matches(':disabled')
                && editor.getAttribute('contenteditable') !== 'false'
                && !editor.closest('[aria-disabled="true" i], [inert]');
            }
            """, COMPOSER_SELECTOR));
    }

    private static List<Turn> turns(Map<?, ?> state) {
        List<?> values = (List<?>) state.get("turns");
        return values.stream().map(value -> {
            List<?> turn = (List<?>) value;
            return new Turn((String) turn.get(0), (String) turn.get(1), (String) turn.get(2),
                    (String) turn.get(3), (String) turn.get(4), Boolean.TRUE.equals(turn.get(5)));
        }).toList();
    }

    record Turn(String key, String userId, String userText,
                String assistantId, String response, boolean complete) { }

    static Turn submittedTurn(List<Turn> before, List<Turn> current,
                              String message, boolean composerEmpty) {
        if (!composerEmpty) return null;
        Set<String> priorKeys = new HashSet<>();
        Set<String> priorUsers = new HashSet<>();
        for (Turn turn : before) {
            priorKeys.add(turn.key());
            priorUsers.add(turn.userId());
        }
        int anchor = -1;
        if (!before.isEmpty()) {
            String lastKey = before.getLast().key();
            for (int i = 0; i < current.size(); i++) {
                if (lastKey.equals(current.get(i).key())) anchor = i;
            }
            // A missing anchor may mean navigation or replacement of the history.
            if (anchor < 0) return null;
        }
        for (int i = current.size() - 1; i > anchor; i--) {
            Turn turn = current.get(i);
            if (!turn.key().isBlank() && !turn.userId().isBlank()
                    && !priorKeys.contains(turn.key()) && !priorUsers.contains(turn.userId())
                    && normalizedMessage(message).equals(normalizedMessage(turn.userText()))) return turn;
        }
        return null;
    }

    private static String normalizedMessage(String message) {
        return message.replace("\r\n", "\n").replace('\r', '\n').strip();
    }

    static String completedResponse(Turn submitted, List<Turn> before, List<Turn> current) {
        if (submitted == null) return "";
        for (Turn turn : current) {
            if (submitted.key().equals(turn.key())
                    && submitted.userId().equals(turn.userId())
                    && submitted.userText().equals(turn.userText())) {
                if (!turn.complete() || turn.response().isBlank() || turn.assistantId().isBlank()) return "";
                boolean oldAnswer = before.stream().anyMatch(old -> old.assistantId().equals(turn.assistantId()));
                return oldAnswer ? "" : turn.response();
            }
        }
        return "";
    }

    private static Page findConversation(List<Page> pages, String chatUrl) {
        for (Page page : pages) {
            if (!page.isClosed() && sameConversation(page.url(), chatUrl)) return page;
        }
        return null;
    }

    private static boolean sameConversation(String current, String configured) {
        return current.equals(configured) || current.replaceAll("/+$", "").equals(configured.replaceAll("/+$", ""));
    }

    private static Properties load(Path path) throws IOException {
        if (!Files.isRegularFile(path)) throw new IOException("Required configuration file is missing: " + path);
        Properties properties = new Properties();
        try (var reader = Files.newBufferedReader(path)) { properties.load(reader); }
        return properties;
    }

    private static String required(Properties properties, String key, Path source) throws IOException {
        String value = properties.getProperty(key);
        if (value == null || value.isBlank()) throw new IOException("Missing '" + key + "' in " + source);
        return value.strip();
    }

}
