package com.example.resilience;

import java.time.Duration;
import java.util.function.Function;
import java.util.function.Supplier;

/** Retries transient failures with capped exponential backoff, then returns a fallback. */
public class ResilientExecutor {
    public interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    public record Result<T>(T value, boolean fallback, int attempts, String reason) {}

    private static final Duration MAX_BACKOFF = Duration.ofSeconds(2);

    private final CircuitBreaker breaker;
    private final int maxAttempts;
    private final Duration backoff;
    private final Sleeper sleeper;

    public ResilientExecutor(CircuitBreaker breaker, int maxAttempts, Duration backoff, Sleeper sleeper) {
        if (maxAttempts < 1 || backoff.isNegative()) {
            throw new IllegalArgumentException("Invalid retry settings");
        }
        this.breaker = breaker;
        this.maxAttempts = maxAttempts;
        this.backoff = backoff;
        this.sleeper = sleeper;
    }

    public <T> Result<T> execute(Supplier<T> action, Function<String, T> fallback) {
        int attempts = 0;
        String reason = "";
        while (attempts < maxAttempts) {
            CircuitBreaker.Permit permit;
            try {
                permit = breaker.acquire();
            } catch (CircuitBreaker.OpenException e) {
                return new Result<>(fallback.apply("CIRCUIT_OPEN"), true, attempts, "CIRCUIT_OPEN");
            }

            attempts++;
            T value;
            try {
                value = action.get();
            } catch (TransientServiceException e) {
                breaker.failure(permit);
                reason = "RETRIES_EXHAUSTED";
                if (breaker.state() != CircuitBreaker.State.CLOSED) {
                    return new Result<>(fallback.apply("CIRCUIT_OPEN"), true, attempts, "CIRCUIT_OPEN");
                }
                if (attempts < maxAttempts) {
                    pause(delay(attempts));
                }
                continue;
            } catch (RuntimeException | Error e) {
                breaker.release(permit);
                throw e;
            }
            breaker.success(permit);
            return new Result<>(value, false, attempts, "OK");
        }
        return new Result<>(fallback.apply(reason), true, attempts, reason);
    }

    private Duration delay(int attempt) {
        if (attempt > 20) return MAX_BACKOFF;
        Duration wanted = backoff.multipliedBy(1L << (attempt - 1));
        return wanted.compareTo(MAX_BACKOFF) > 0 ? MAX_BACKOFF : wanted;
    }

    private void pause(Duration duration) {
        try {
            sleeper.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Retry interrupted", e);
        }
    }

    public CircuitBreaker breaker() {
        return breaker;
    }
}
