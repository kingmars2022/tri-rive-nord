package com.tririvenord.common;

import java.time.Clock;
import java.time.ZoneId;

/**
 * The clock on the wall in the towns this application serves.
 *
 * <p>"Today" used to be read in the server's own time zone. A container
 * defaults to UTC, where the day turns at 7 or 8 in the evening in Quebec: the
 * collection of the day left the home page, and a notice expired, while
 * residents still had an evening to go.
 */
public final class LocalClock {
    public static final ZoneId ZONE = ZoneId.of("America/Toronto");

    private LocalClock() {
    }

    public static Clock system() {
        return Clock.system(ZONE);
    }
}
