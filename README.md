# Rate limiter — Eshopbox backend test

A shared rate limiter for outbound sales-channel calls. At most `N` calls are allowed per
second, even when many threads call it at the same time. Java 21, Maven, no runtime
dependencies.

```java
RateLimiter limiter = new FixedWindowRateLimiter(100);

if (limiter.allowRequest()) {
    callChannelApi();
} else {
    // skip for now and retry on the next sync
}
```

Create one limiter per channel and share it across all threads that call that channel. The
limit `N` is passed to the constructor.

## How it works

The limiter is a fixed window of one second: the window is `now / 1000` (monotonic time
since JVM start). One `AtomicLong` holds the whole state:

```
 63                          31 30                              0
+------------------------------+---------------------------------+
|          window id           |     permits used in window      |
+------------------------------+---------------------------------+
```

`allowRequest()` is a CAS loop. It reads the clock and the state word, then:

- state window older than the current one → CAS to `(current window, 1)`;
- state window is the current one and `used < N` → CAS `used` to `used + 1`;
- state window is the current one and `used == N` → return `false` without writing.

The window roll and the first permit are written in the same CAS, so they cannot be split
by another thread.

## How it stays correct with many threads

This is the note the task asks for.

- **The check and the increment are one atomic step.** A thread gets `true` only when its
  CAS moved the counter from `c` to `c + 1` with `c < N`. Two threads cannot both see
  `N - 1` and both take the last permit, and the counter cannot pass `N` inside a window.
- **Every permit is exactly one successful CAS.** Nothing else in the code increments the
  count, so the number of successes in a window is bounded by the counter, and the counter
  is bounded by `N`.
- **Rolling the window is atomic with taking permit #1.** There is no moment where one
  thread has reset the counter and another thread can still add to the old window.
- **The stored window can only move forward.** The clock is read on every retry and the
  value written is `max(observed, stored)`. A thread that read the time just before a
  boundary and then won its CAS after other threads rolled the window cannot write its old
  window back; doing so would re-open a full window. This was a real bug in the first
  version, caught by running 64 threads against a 100/s limiter: it allowed about 700 calls
  per second. A regression test with a scripted clock now covers it.
- **Visibility comes from the `AtomicLong`.** `get`/`compareAndSet` have volatile
  semantics, so a winner sees all earlier writes. The other fields are `final`, so a
  published limiter is safe to share.
- **Rejected calls do not mutate anything.** They read and return, so denials cost nothing
  and cannot block an accepted call. Every failed CAS means another thread made progress,
  so the loop always terminates.
- **No locks.** There is no blocking section that could delay another channel's sync, and
  no lock ordering to get wrong.

Fairness is not guaranteed: a busy thread can win more permits than a quiet one. That is
acceptable for inventory syncs.

## What I was unsure about

1. **Fixed or rolling second.** "Under the limit for the current second" reads as a fixed
   window, so that is what this does. The trade-off is that up to `2N` calls can succeed
   across a boundary (N just before 1.00 s, N just after). If the channel means "no more
   than N in any rolling 1000 ms", this needs a timestamp deque instead of a counter. I did
   not build that, since it is a different requirement.
2. **Scope of the guarantee.** It is per limiter instance, per JVM. Two application
   instances would each allow N per second, so N must be split between them or the counter
   moved to a shared store (for example Redis with a Lua script). Not attempted here.
3. **Which clock.** Windows follow `System.nanoTime` from JVM start, not the wall clock, so
   an NTP correction cannot hand out a second batch. The side effect is that windows do not
   line up with the channel's own clock, which does not matter at one-second granularity.
4. **Caller behaviour on `false`.** `allowRequest()` does not sleep or queue. Dropping the
   sync or retrying with back-off is left to the caller; the assignment only asked for the
   decision.
5. **Observability.** Nothing is logged or counted. In production I would add allowed and
   denied counters per channel.
6. **Very large N.** The counter uses 31 bits, so any `int` limit fits. The window id wraps
   after about 272 years of uptime.

## Tests

`mvn test` runs 9 tests.

| Test | Covers |
| --- | --- |
| `allowsExactlyLimitThenRejects` | N successes, every later call denied. |
| `startsFreshInNextSecond` | No reset at 999 ms, reset at 1000 ms. |
| `limitOfOneAllowsOneCallPerSecond` | Smallest limit. |
| `windowChangesExactlyAtTheSecond` | Boundaries with a non-zero starting time. |
| `rejectsInvalidLimit` | `N < 1` is rejected. |
| `staleClockReadingCannotReopenFullWindow` | Regression test for the boundary race above. |
| `exactlyLimitWhenManyThreadsRaceOnce` | 128 threads race for 64 permits, 200 rounds: exactly 64 every round. |
| `limitOneHasExactlyOneWinner` | 256 threads, one permit: exactly one winner, 50 rounds. |
| `neverExceedsLimitWhileClockMoves` | 32 threads while the clock advances: never more than N per window overall. |

The clock is injected in tests, so assertions are exact and the suite takes under a second
instead of sleeping through real seconds.

## Structure

```
src/main/java/com/eshopbox/ratelimiter/
  model/RateLimiter.java                    the allowRequest() contract
  service/FixedWindowRateLimiter.java       the implementation
src/test/java/com/eshopbox/ratelimiter/service/
  FixedWindowRateLimiterTest.java
  FixedWindowRateLimiterConcurrencyTest.java
```

There is no `controller` or `repository` package: the task asks for a limiter, not an HTTP
endpoint or persistence. Adding them would mean inventing an API and a database that nobody
asked for.

## Run

```bash
mvn test
```
