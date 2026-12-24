package com.tririvenord.common;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

class LocalClockTest {
    /** 8:30 p.m. on 24 December in Blainville is already the 25th in UTC. */
    @Test
    void theDayIsQuebecsEvenWhenTheServerRunsOnUtc() {
        TimeZone before = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
            Clock clock = LocalClock.system();
            assertThat(LocalDate.ofInstant(Instant.parse("2026-12-25T01:30:00Z"), clock.getZone()))
                    .isEqualTo(LocalDate.parse("2026-12-24"));
        } finally {
            TimeZone.setDefault(before);
        }
    }
}
