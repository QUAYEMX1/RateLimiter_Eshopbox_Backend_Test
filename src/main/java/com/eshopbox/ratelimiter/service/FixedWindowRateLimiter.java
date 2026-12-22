package com.eshopbox.ratelimiter.service;

import com.eshopbox.ratelimiter.model.RateLimiter;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

public final class FixedWindowRateLimiter implements RateLimiter {

    private static final int COUNT_BITS = 31;
    private static final long COUNT_MASK = (1L << COUNT_BITS) - 1;
    private static final long MAX_WINDOW_ID = Long.MAX_VALUE >>> COUNT_BITS;
    private static final long WINDOW_MILLIS = 1_000L;
    private static final long START_NANOS = System.nanoTime();

    private final int limit;
    private final LongSupplier clock;
    private final AtomicLong state = new AtomicLong();

    public FixedWindowRateLimiter(int limit) {
        this(limit, FixedWindowRateLimiter::monotonicMillis);
    }

    FixedWindowRateLimiter(int limit, LongSupplier clock) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be >= 1, was " + limit);
        }
        this.limit = limit;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public boolean allowRequest() {
        while (true) {
            long observedWindow = windowId();
            long current = state.get();
            long storedWindow = current >>> COUNT_BITS;
            int used = (int) (current & COUNT_MASK);
            long window = Math.max(observedWindow, storedWindow);

            if (window != storedWindow) {
                if (state.compareAndSet(current, pack(window, 1))) {
                    return true;
                }
            } else if (used >= limit) {
                return false;
            } else if (state.compareAndSet(current, pack(window, used + 1))) {
                return true;
            }
        }
    }

    private long windowId() {
        long window = clock.getAsLong() / WINDOW_MILLIS;
        if (window < 0 || window > MAX_WINDOW_ID) {
            throw new IllegalStateException("clock out of supported range: " + window);
        }
        return window;
    }

    private static long pack(long window, int used) {
        return (window << COUNT_BITS) | used;
    }

    static long monotonicMillis() {
        return (System.nanoTime() - START_NANOS) / 1_000_000L;
    }
}
