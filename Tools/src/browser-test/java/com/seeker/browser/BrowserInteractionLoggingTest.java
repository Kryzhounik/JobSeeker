package com.seeker.browser;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserContext;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BrowserInteractionLoggingTest {
    private static Playwright playwright;
    private static Browser browser;

    @BeforeAll
    static void startBrowser() {
        playwright = Playwright.create();
        browser = playwright.chromium().launch(new BrowserType.LaunchOptions().setHeadless(true));
    }

    @AfterAll
    static void stopBrowser() {
        browser.close();
        playwright.close();
    }

    @Test
    void logsEnabledTargetAndSuccessfulDispatchOnce() throws Exception {
        try (Capture capture = capture(); BrowserContext context = offlineContext()) {
            Page page = context.newPage();
            page.setContent(buttonPage());

            click(page);

            assertTrue(capture.text().contains("matches=1, enabled=true"));
            assertTrue(capture.text().contains("DOM click result"));
            assertTrue(capture.text().contains("#selector=#go"));
            assertTrue(capture.text().contains("#result=true"));
            assertEquals(1, clickCount(page));
        }
    }

    @Test
    void logsSynchronousDispatchFailureAndDoesNotRetry() throws Exception {
        try (Capture capture = capture(); BrowserContext context = offlineContext()) {
            Page page = context.newPage();
            page.setContent(buttonPage());
            page.evaluate("""
                () => {
                  window.dispatchAttempts = 0;
                  document.querySelector('#go').click = () => {
                    window.dispatchAttempts++;
                    throw new Error('dispatch failed');
                  };
                }
                """);

            click(page);

            ILoggingEvent failure = capture.events().stream()
                    .filter(event -> event.getFormattedMessage()
                            .contains("DOM click outcome unknown; dispatch will not be repeated"))
                    .findFirst().orElseThrow();
            assertEquals(Level.ERROR, failure.getLevel());
            assertInstanceOf(ThrowableProxy.class, failure.getThrowableProxy());
            assertTrue(((ThrowableProxy) failure.getThrowableProxy()).getThrowable()
                    .getMessage().contains("dispatch failed"));
            assertFalse(capture.text().contains("DOM click result"));
            assertEquals(1, ((Number) page.evaluate("window.dispatchAttempts")).intValue());
            assertEquals(0, clickCount(page));
        }
    }

    private static BrowserContext offlineContext() {
        BrowserContext context = browser.newContext();
        context.setOffline(true);
        return context;
    }

    private static String buttonPage() {
        return "<button id='go' onclick='window.clicks++'>Go</button><script>window.clicks=0</script>";
    }

    private static void click(Page page) throws Exception {
        try (BrowserInteraction interaction = new BrowserInteraction(page, request -> false)) {
            interaction.clickOnce("clicking local button", "#go");
        }
    }

    private static int clickCount(Page page) {
        return ((Number) page.evaluate("window.clicks")).intValue();
    }

    private static Capture capture() {
        return new Capture();
    }

    private static final class Capture implements AutoCloseable {
        private final Logger logger;
        private final Level previousLevel;
        private final boolean previousAdditivity;
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        private Capture() {
            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            logger = context.getLogger(BrowserInteraction.class);
            previousLevel = logger.getLevel();
            previousAdditivity = logger.isAdditive();
            appender.setContext(context);
            appender.start();
            logger.setLevel(Level.TRACE);
            logger.setAdditive(false);
            logger.addAppender(appender);
        }

        private List<ILoggingEvent> events() {
            return List.copyOf(appender.list);
        }

        private List<String> messages() {
            return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
        }

        private String text() {
            return String.join("\n", messages());
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
            logger.setLevel(previousLevel);
            logger.setAdditive(previousAdditivity);
            appender.stop();
        }
    }
}
