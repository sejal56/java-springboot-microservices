package com.example.resilience;

import java.time.Duration;
import java.util.function.LongSupplier;

/** Thread-safe CLOSED -> OPEN -> HALF_OPEN circuit breaker. */
public class CircuitBreaker {
    public enum State { CLOSED, OPEN, HALF_OPEN }

    public record Permit(long generation, boolean probe) {}

    public static class OpenException extends RuntimeException {
        public OpenException() {
            super("Circuit breaker is not allowing calls");
        }
    }

    private final int failureThreshold;
    private final long openNanos;
    private final LongSupplier nanoTime;
    private State state = State.CLOSED;
    private int consecutiveFailures;
    private long openedAt;
    private boolean probeActive;
    private long generation;

    public CircuitBreaker(int failureThreshold, Duration openDuration, LongSupplier nanoTime) {
        if (failureThreshold < 1 || openDuration.isNegative() || openDuration.isZero()) {
            throw new IllegalArgumentException("Threshold and open duration must be positive");
        }
        this.failureThreshold = failureThreshold;
        this.openNanos = openDuration.toNanos();
        this.nanoTime = nanoTime;
    }

    public synchronized Permit acquire() {
        if (state == State.OPEN) {
            if (nanoTime.getAsLong() - openedAt < openNanos) {
                throw new OpenException();
            }
            state = State.HALF_OPEN;
            generation++;
            probeActive = false;
        }
        if (state == State.HALF_OPEN) {
            if (probeActive) {
                throw new OpenException();
            }
            probeActive = true;
            return new Permit(generation, true);
        }
        return new Permit(generation, false);
    }

    public synchronized void success(Permit permit) {
        if (!current(permit)) return;
        consecutiveFailures = 0;
        if (state == State.HALF_OPEN) {
            state = State.CLOSED;
            probeActive = false;
            generation++;
        }
    }

    public synchronized void failure(Permit permit) {
        if (!current(permit)) return;
        consecutiveFailures++;
        if (permit.probe() || consecutiveFailures >= failureThreshold) {
            state = State.OPEN;
            openedAt = nanoTime.getAsLong();
            probeActive = false;
            generation++;
        }
    }

    /** Frees a probe after a non-transient error without treating it as a downstream outage. */
    public synchronized void release(Permit permit) {
        if (current(permit) && permit.probe()) {
            probeActive = false;
        }
    }

    public synchronized State state() {
        return state;
    }

    // Results from calls started before a state change must not affect the new state.
    private boolean current(Permit permit) {
        return permit.generation() == generation && state != State.OPEN;
    }
}
