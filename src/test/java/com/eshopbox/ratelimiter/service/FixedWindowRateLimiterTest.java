package com.eshopbox.ratelimiter.service;

import com.eshopbox.ratelimiter.model.RateLimiter;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FixedWindowRateLimiterTest {

    private final AtomicLong now = new AtomicLong();

    private RateLimiter limiter(int limit) {
        return new FixedWindowRateLimiter(limit, now::get);
    }

    @Test
    void allowsExactlyLimitThenRejects() {
        RateLimiter limiter = limiter(5);

        for (int i = 0; i < 5; i++) {
            assertTrue(limiter.allowRequest());
        }
        for (int i = 0; i < 100; i++) {
            assertFalse(limiter.allowRequest());
        }
    }

    @Test
    void startsFreshInNextSecond() {
        RateLimiter limiter = limiter(3);

        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());

        now.addAndGet(999);
        assertFalse(limiter.allowRequest());

        now.addAndGet(1);
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());
    }

    @Test
    void limitOfOneAllowsOneCallPerSecond() {
        RateLimiter limiter = limiter(1);

        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());

        now.addAndGet(1_000);
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());
    }

    @Test
    void windowChangesExactlyAtTheSecond() {
        now.set(1_500);
        RateLimiter limiter = limiter(2);

        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());

        now.addAndGet(499);
        assertFalse(limiter.allowRequest());

        now.addAndGet(1);
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());
    }

    @Test
    void rejectsInvalidLimit() {
        assertThrows(IllegalArgumentException.class, () -> new FixedWindowRateLimiter(0));
        assertThrows(IllegalArgumentException.class, () -> new FixedWindowRateLimiter(-5));
    }

    @Test
    void staleClockReadingCannotReopenFullWindow() {
        ArrayDeque<Long> scripted = new ArrayDeque<>();
        LongSupplier clock = () -> {
            Long next = scripted.poll();
            return next != null ? next : now.get();
        };
        RateLimiter limiter = new FixedWindowRateLimiter(2, clock);

        now.set(2_000);
        assertTrue(limiter.allowRequest());

        scripted.add(1_500L);
        assertTrue(limiter.allowRequest());

        assertFalse(limiter.allowRequest());
        assertFalse(limiter.allowRequest());

        now.set(3_000);
        assertTrue(limiter.allowRequest());
        assertTrue(limiter.allowRequest());
        assertFalse(limiter.allowRequest());
    }
}
