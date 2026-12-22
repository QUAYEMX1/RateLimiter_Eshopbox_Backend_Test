package com.eshopbox.ratelimiter.service;

import com.eshopbox.ratelimiter.model.RateLimiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FixedWindowRateLimiterConcurrencyTest {

    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        pool = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        pool.shutdownNow();
        assertTrue(pool.awaitTermination(5, TimeUnit.SECONDS));
    }

    @Test
    void exactlyLimitWhenManyThreadsRaceOnce() throws Exception {
        int limit = 64;
        int threads = 128;
        AtomicLong now = new AtomicLong();
        RateLimiter limiter = new FixedWindowRateLimiter(limit, now::get);

        for (int round = 0; round < 200; round++) {
            assertEquals(limit, raceOnce(threads, limiter), "round " + round);
            now.addAndGet(1_000);
        }
    }

    @Test
    void limitOneHasExactlyOneWinner() throws Exception {
        int threads = 256;
        AtomicLong now = new AtomicLong();
        RateLimiter limiter = new FixedWindowRateLimiter(1, now::get);

        for (int round = 0; round < 50; round++) {
            assertEquals(1, raceOnce(threads, limiter), "round " + round);
            now.addAndGet(1_000);
        }
    }

    @Test
    void neverExceedsLimitWhileClockMoves() throws Exception {
        int limit = 20;
        int threads = 32;
        int advances = 50;
        AtomicLong now = new AtomicLong();
        RateLimiter limiter = new FixedWindowRateLimiter(limit, now::get);

        AtomicInteger allowed = new AtomicInteger();
        AtomicBoolean running = new AtomicBoolean(true);
        List<Future<Void>> futures = new ArrayList<>(threads);

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                while (running.get()) {
                    if (limiter.allowRequest()) {
                        allowed.incrementAndGet();
                    }
                }
                return null;
            }));
        }

        for (int i = 0; i < advances; i++) {
            Thread.sleep(2);
            now.addAndGet(1_000);
        }
        running.set(false);
        awaitAll(futures);

        long windows = now.get() / 1_000 + 1;
        long ceiling = (long) limit * windows;

        assertTrue(allowed.get() <= ceiling,
                "admitted " + allowed.get() + " calls over " + windows + " windows, ceiling " + ceiling);
        assertTrue(allowed.get() >= limit);
    }

    private int raceOnce(int threads, RateLimiter limiter) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(threads);
        AtomicInteger allowed = new AtomicInteger();
        List<Future<Void>> futures = new ArrayList<>(threads);

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                barrier.await();
                if (limiter.allowRequest()) {
                    allowed.incrementAndGet();
                }
                return null;
            }));
        }

        awaitAll(futures);
        return allowed.get();
    }

    private static void awaitAll(List<Future<Void>> futures) throws Exception {
        for (Future<Void> future : futures) {
            future.get(60, TimeUnit.SECONDS);
        }
    }
}
