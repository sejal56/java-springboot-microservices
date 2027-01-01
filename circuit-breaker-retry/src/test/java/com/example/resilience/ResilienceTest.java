package com.example.resilience;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ResilienceTest {
    private AtomicLong time;
    private List<Duration> delays;
    private CircuitBreaker breaker;

    @BeforeEach
    void setUp() {
        time = new AtomicLong();
        delays = new ArrayList<>();
        breaker = new CircuitBreaker(5, Duration.ofSeconds(10), time::get);
    }

    private ResilientExecutor executor(int attempts) {
        return new ResilientExecutor(breaker, attempts, Duration.ofMillis(100), delays::add);
    }

    private static String fail() {
        throw new TransientServiceException("unavailable");
    }

    private void elapse(Duration duration) {
        time.addAndGet(duration.toNanos());
    }

    @Test
    void returnsFirstSuccessWithoutRetry() {
        var result = executor(3).execute(() -> "live", reason -> "fallback");
        assertEquals("live", result.value());
        assertFalse(result.fallback());
        assertEquals(1, result.attempts());
        assertTrue(delays.isEmpty());
    }

    @Test
    void retriesTransientFailuresWithExponentialBackoff() {
        AtomicInteger calls = new AtomicInteger();
        var result = executor(3).execute(() -> calls.incrementAndGet() < 3 ? fail() : "live", reason -> "fallback");
        assertEquals("live", result.value());
        assertEquals(3, result.attempts());
        assertEquals(List.of(Duration.ofMillis(100), Duration.ofMillis(200)), delays);
    }

    @Test
    void capsBackoffAndReturnsFallbackAfterRetries() {
        var result = new ResilientExecutor(new CircuitBreaker(20, Duration.ofSeconds(10), time::get),
                7, Duration.ofMillis(100), delays::add).execute(ResilienceTest::fail, reason -> "fallback");
        assertTrue(result.fallback());
        assertEquals("RETRIES_EXHAUSTED", result.reason());
        assertEquals(7, result.attempts());
        assertEquals(Duration.ofSeconds(2), delays.get(delays.size() - 1));
    }

    @Test
    void opensAndStopsCallingDownstream() {
        breaker = new CircuitBreaker(3, Duration.ofSeconds(10), time::get);
        AtomicInteger calls = new AtomicInteger();
        var executor = executor(5);
        var first = executor.execute(() -> { calls.incrementAndGet(); return fail(); }, reason -> "fallback");
        assertEquals(3, first.attempts());
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());
        var second = executor.execute(() -> { calls.incrementAndGet(); return "live"; }, reason -> "fallback");
        assertEquals(0, second.attempts());
        assertEquals("CIRCUIT_OPEN", second.reason());
        assertEquals(3, calls.get());
        assertEquals(2, delays.size());
    }

    @Test
    void halfOpenAllowsOneProbeAndSuccessClosesCircuit() {
        breaker = new CircuitBreaker(1, Duration.ofSeconds(10), time::get);
        breaker.failure(breaker.acquire());
        elapse(Duration.ofSeconds(9));
        assertThrows(CircuitBreaker.OpenException.class, breaker::acquire);
        elapse(Duration.ofSeconds(1));

        var probe = breaker.acquire();
        assertTrue(probe.probe());
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.state());
        assertThrows(CircuitBreaker.OpenException.class, breaker::acquire);
        breaker.success(probe);
        assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
        assertFalse(breaker.acquire().probe());
    }

    @Test
    void failedProbeReopensForAnotherCooldown() {
        breaker = new CircuitBreaker(1, Duration.ofSeconds(10), time::get);
        breaker.failure(breaker.acquire());
        elapse(Duration.ofSeconds(10));
        var result = executor(3).execute(ResilienceTest::fail, reason -> "fallback");
        assertEquals(1, result.attempts());
        assertEquals(CircuitBreaker.State.OPEN, breaker.state());
        elapse(Duration.ofSeconds(9));
        assertThrows(CircuitBreaker.OpenException.class, breaker::acquire);
    }

    @Test
    void nonTransientErrorsAreNotRetriedAndReleaseProbe() {
        breaker = new CircuitBreaker(1, Duration.ofSeconds(10), time::get);
        breaker.failure(breaker.acquire());
        elapse(Duration.ofSeconds(10));
        AtomicInteger calls = new AtomicInteger();
        assertThrows(IllegalArgumentException.class, () -> executor(3).execute(() -> {
            calls.incrementAndGet();
            throw new IllegalArgumentException("bad input");
        }, reason -> "fallback"));
        assertEquals(1, calls.get());
        assertTrue(breaker.acquire().probe());

        CircuitBreaker closed = new CircuitBreaker(1, Duration.ofSeconds(10), time::get);
        assertThrows(IllegalArgumentException.class, () ->
                new ResilientExecutor(closed, 3, Duration.ZERO, delays::add).execute(() -> {
                    throw new IllegalArgumentException("bad input");
                }, reason -> "fallback"));
        assertEquals(CircuitBreaker.State.CLOSED, closed.state());
    }

    @Test
    void successResetsConsecutiveFailures() {
        breaker = new CircuitBreaker(2, Duration.ofSeconds(10), time::get);
        breaker.failure(breaker.acquire());
        breaker.success(breaker.acquire());
        breaker.failure(breaker.acquire());
        assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
    }

    @Test
    void ignoresLateResultsFromPreviousState() {
        breaker = new CircuitBreaker(1, Duration.ofSeconds(10), time::get);
        var slow = breaker.acquire();
        breaker.failure(breaker.acquire());
        elapse(Duration.ofSeconds(10));
        var probe = breaker.acquire();
        breaker.success(slow);
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.state());
        breaker.failure(slow);
        assertEquals(CircuitBreaker.State.HALF_OPEN, breaker.state());
        breaker.success(probe);
        assertEquals(CircuitBreaker.State.CLOSED, breaker.state());
    }

    @Test
    void onlyOneConcurrentHalfOpenProbeIsAdmitted() throws Exception {
        breaker = new CircuitBreaker(1, Duration.ofSeconds(10), time::get);
        breaker.failure(breaker.acquire());
        elapse(Duration.ofSeconds(10));
        AtomicInteger admitted = new AtomicInteger();
        var start = new java.util.concurrent.CountDownLatch(1);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(8)) {
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    try {
                        breaker.acquire();
                        admitted.incrementAndGet();
                    } catch (CircuitBreaker.OpenException ignored) {
                        // Expected for every caller except the single probe.
                    }
                    return null;
                }));
            }
            start.countDown();
            for (var future : futures) future.get();
        }
        assertEquals(1, admitted.get());
    }
}
