package com.seeker.logging;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogInputDefaultsTest {
    @Test
    void bareAnnotationLogsArgumentsByNameInDeclarationOrderIncludingNull() {
        try (Capture capture = capture()) {
            Fixture fixture = new Fixture();

            assertArrayEquals(new Object[]{"alpha", null, "omega"}, fixture.callDefaultInput("alpha", null, "omega"));

            assertEquals(1, capture.events().size());
            String message = capture.events().getFirst().getFormattedMessage();
            assertTrue(message.contains("first=alpha"));
            assertTrue(message.contains("nullable=null"));
            assertTrue(message.contains("last=omega"));
            assertTrue(message.indexOf("first=alpha") < message.indexOf("nullable=null"));
            assertTrue(message.indexOf("nullable=null") < message.indexOf("last=omega"));
        }
    }

    @Test
    void explicitEmptyInputAndDefaultOutputDoNotRenderProbe() {
        try (Capture capture = capture()) {
            Fixture fixture = new Fixture();
            Probe probe = new Probe();

            assertSame(probe, fixture.emptyInputAndOutput(probe));

            assertEquals(1, fixture.bodyCalls);
            assertEquals(2, capture.events().size());
            assertEquals("emptyInputAndOutput input", capture.events().getFirst().getFormattedMessage());
            assertEquals("emptyInputAndOutput output", capture.events().get(1).getFormattedMessage());
        }
    }

    @Test
    void explicitSelectionReplacesDefaultAndDoesNotRenderOmittedArgument() {
        try (Capture capture = capture()) {
            Probe omitted = new Probe();

            assertArrayEquals(new Object[]{"value", omitted}, new Fixture().selectedInput("value", omitted));

            assertEquals(1, capture.events().size());
            assertEquals("selectedInput input {selected=value}", capture.events().getFirst().getFormattedMessage());
        }
    }

    @Test
    void bareAnnotationOnStaticNoArgumentMethodLogsOnlyInputEvent() {
        try (Capture capture = capture()) {
            assertEquals("static-result", Fixture.staticNoArgs());

            assertEquals(1, capture.events().size());
            assertEquals("staticNoArgs input", capture.events().getFirst().getFormattedMessage());
        }
    }

    @Test
    void disabledDefaultInputDoesNotRenderProbeAndStillRunsBody() {
        try (Capture capture = capture()) {
            capture.level(Level.INFO);
            Fixture fixture = new Fixture();
            Probe probe = new Probe();

            assertSame(probe, fixture.disabledDefault(probe));

            assertEquals(1, fixture.bodyCalls);
            assertTrue(capture.events().isEmpty());
        }
    }

    private static Capture capture() {
        return new Capture();
    }

    static final class Fixture {
        int bodyCalls;

        Object[] callDefaultInput(String first, Object nullable, String last) {
            return defaultInput(first, nullable, last);
        }

        @LogInput
        private Object[] defaultInput(String first, Object nullable, String last) {
            return new Object[]{first, nullable, last};
        }

        @LogInput(include = "selected")
        Object[] selectedInput(String selected, Probe omitted) {
            return new Object[]{selected, omitted};
        }

        @LogInput(include = {})
        @LogOutput
        Probe emptyInputAndOutput(Probe probe) {
            bodyCalls++;
            return probe;
        }

        @LogInput(level = org.slf4j.event.Level.DEBUG)
        Probe disabledDefault(Probe probe) {
            bodyCalls++;
            return probe;
        }

        @LogInput
        static String staticNoArgs() {
            return "static-result";
        }
    }

    static final class Probe {
        @Override
        public String toString() {
            throw new AssertionError("Probe must not be rendered");
        }
    }

    private static final class Capture implements AutoCloseable {
        private final Logger logger;
        private final Level previousLevel;
        private final boolean previousAdditivity;
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        private Capture() {
            LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
            logger = context.getLogger(Fixture.class);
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

        private void level(Level level) {
            logger.setLevel(level);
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
