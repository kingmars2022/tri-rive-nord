package com.tririvenord.publicapi;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PublicApiRateLimiterTest {
    private Instant now = Instant.parse("2026-12-24T12:00:15Z");
    private final PublicApiRateLimiter limiter = new PublicApiRateLimiter(new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    }, 2);

    @Test
    void refusesPastTheLimitAndSaysWhenToComeBack() {
        assertEquals(1, limiter.check("a").remaining());
        assertTrue(limiter.check("a").allowed());

        var refused = limiter.check("a");
        assertFalse(refused.allowed());
        assertEquals(0, refused.remaining());
        assertEquals(45, refused.retryAfterSeconds());
    }

    @Test
    void countsEachAddressSeparately() {
        limiter.check("a");
        limiter.check("a");
        assertTrue(limiter.check("b").allowed());
    }

    @Test
    void startsAgainTheNextMinute() {
        limiter.check("a");
        limiter.check("a");
        now = now.plusSeconds(45);
        assertTrue(limiter.check("a").allowed());
    }
}
