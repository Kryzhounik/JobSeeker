package com.seeker.logging;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.slf4j.event.Level;

/**
 * Logs method entry and, by default, all argument names and values in declaration order.
 * Explicit selections replace the default; they do not add to it.
 *
 * <pre>{@code
 * @LogInput                                      // All arguments
 * @LogInput(include = {"jobUrl"})                 // One named argument
 * @LogInput(include = {"#item.source", "#item.id"}) // Selected properties via SpEL
 * @LogInput(include = {})                        // Entry only, without argument values
 * }</pre>
 * Argument names require compilation with {@code -parameters}.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface LogInput {
    /** Custom message; empty uses the method name followed by {@code input}. */
    String message() default "";

    Level level() default Level.INFO;

    /**
     * Argument names or SpEL expressions selecting values. The standalone
     * {@code "*"} selects all arguments and is the default. An explicit empty
     * array selects no values; the method entry is still logged. The wildcard
     * cannot be combined with other selections. This default is specific to
     * {@code LogInput}; {@link LogOutput} keeps its own selection rules.
     */
    String[] include() default {"*"};

    /** Optional boolean SpEL expression; empty means no additional condition. */
    String condition() default "";
}
