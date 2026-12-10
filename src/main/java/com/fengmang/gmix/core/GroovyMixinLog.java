package com.fengmang.gmix.core;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Logging facade.
 *
 * <p>
 * Everything this mod reports goes to its own logger as well as to the console,
 * because a broken mixin script most often shows up as "the game simply did not
 * change" rather than an obvious error. Giving the feature a dedicated prefix
 * makes those cases findable in a large crash log.
 */
public final class GroovyMixinLog {

    private static final Logger LOGGER = LogManager.getLogger("GroovyMixin");

    private GroovyMixinLog() {}

    public static void info(String message, Object... args) {
        LOGGER.info(message, args);
    }

    public static void warn(String message, Object... args) {
        LOGGER.warn(message, args);
    }

    public static void error(String message, Object... args) {
        LOGGER.error(message, args);
    }

    /** Verbose diagnostics, only useful while bringing a script up. */
    public static void debug(String message, Object... args) {
        LOGGER.debug(message, args);
    }

    /** Logs a throwable with a message, keeping the stack trace attached. */
    public static void error(String message, Throwable cause) {
        LOGGER.error(message, cause);
    }
}
