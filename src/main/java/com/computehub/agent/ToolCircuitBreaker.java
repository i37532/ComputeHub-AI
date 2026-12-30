package com.computehub.agent;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 单工具维度滑动熔断器：CLOSED -> OPEN (持续 openDurationMs) -> HALF_OPEN -> CLOSED/OPEN
 */
public class ToolCircuitBreaker {

    public enum State {
        CLOSED, OPEN, HALF_OPEN
    }

    private final int failureThreshold;
    private final long openDurationMs;
    private final Clock clock;
    private final ConcurrentHashMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public ToolCircuitBreaker(int failureThreshold, long openDurationMs) {
        this(failureThreshold, openDurationMs, Clock.systemUTC());
    }

    public ToolCircuitBreaker(int failureThreshold, long openDurationMs, Clock clock) {
        this.failureThreshold = failureThreshold;
        this.openDurationMs = openDurationMs;
        this.clock = clock;
    }

    public boolean allowRequest(String toolName) {
        Bucket bucket = buckets.computeIfAbsent(toolName, k -> new Bucket());
        long now = clock.millis();
        State current = bucket.state.get();
        if (current == State.CLOSED) {
            return true;
        }
        if (current == State.OPEN) {
            if (now - bucket.openedAtMs.get() >= openDurationMs) {
                return bucket.state.compareAndSet(State.OPEN, State.HALF_OPEN);
            }
            return false;
        }
        // HALF_OPEN：仅允许一次探活竞争
        return false;
    }

    public void recordSuccess(String toolName) {
        Bucket bucket = buckets.computeIfAbsent(toolName, k -> new Bucket());
        bucket.consecutiveFailures.set(0);
        bucket.state.set(State.CLOSED);
    }

    public void recordFailure(String toolName) {
        Bucket bucket = buckets.computeIfAbsent(toolName, k -> new Bucket());
        State current = bucket.state.get();
        if (current == State.HALF_OPEN) {
            bucket.openedAtMs.set(clock.millis());
            bucket.state.set(State.OPEN);
            return;
        }
        int failures = bucket.consecutiveFailures.incrementAndGet();
        if (failures >= failureThreshold) {
            bucket.openedAtMs.set(clock.millis());
            bucket.state.set(State.OPEN);
        }
    }

    public State getState(String toolName) {
        Bucket bucket = buckets.get(toolName);
        return bucket == null ? State.CLOSED : bucket.state.get();
    }

    public int getConsecutiveFailures(String toolName) {
        Bucket bucket = buckets.get(toolName);
        return bucket == null ? 0 : bucket.consecutiveFailures.get();
    }

    private static class Bucket {
        final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
        final AtomicInteger consecutiveFailures = new AtomicInteger(0);
        final AtomicLong openedAtMs = new AtomicLong(0L);
    }
}
