package com.tririvenord.publicapi;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Requests per minute, per address, on {@code /api/v1}.
 *
 * <p>Counted in memory rather than in Redis like the assistant's quota. The
 * live deployment is one instance with no Redis, where a Redis counter would
 * never limit anyone. The cost is that several instances would each count
 * their own share, and that a restart forgets the current minute; neither
 * matters for protecting free reads. Questions, which can cost money, also
 * go through the assistant's own quota.
 *
 * <p>All counters live in the current minute's window and are dropped with
 * it, so the map cannot grow for longer than a minute.
 */
@Component
public class PublicApiRateLimiter {
    private record Window(long minute, ConcurrentHashMap<String, AtomicInteger> counts) {
    }

    /** @param retryAfterSeconds how long until the window resets, at least 1 */
    public record Decision(boolean allowed, int limit, int remaining, long retryAfterSeconds) {
    }

    private final Clock clock;
    private final int limit;
    private final AtomicReference<Window> current =
            new AtomicReference<>(new Window(-1, new ConcurrentHashMap<>()));

    @Autowired
    public PublicApiRateLimiter(@Value("${app.public-api.requests-per-minute:60}") int limit) {
        this(Clock.systemUTC(), limit);
    }

    PublicApiRateLimiter(Clock clock, int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("app.public-api.requests-per-minute must be at least 1");
        }
        this.clock = clock;
        this.limit = limit;
    }

    public Decision check(String client) {
        long seconds = clock.instant().getEpochSecond();
        long minute = Math.floorDiv(seconds, 60L);
        // Only ever replaced by a later minute, so a thread that read the
        // clock just before the turn cannot throw the new window away.
        Window window = current.updateAndGet(w ->
                w.minute() < minute ? new Window(minute, new ConcurrentHashMap<>()) : w);

        int count = window.counts().computeIfAbsent(client, key -> new AtomicInteger()).incrementAndGet();
        return new Decision(count <= limit, limit, Math.max(0, limit - count), 60 - Math.floorMod(seconds, 60L));
    }
}
