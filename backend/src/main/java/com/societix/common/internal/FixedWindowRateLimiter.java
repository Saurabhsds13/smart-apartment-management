package com.societix.common.internal;

import java.time.Clock;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A small, thread-safe, in-memory <strong>fixed-window</strong> rate limiter (Req 17.4;
 * design.md "Error Handling" / "Rate limiting"). It intentionally depends on nothing but a
 * {@link Clock}, so it is deterministically unit-testable (advance a mutable clock instead of
 * sleeping) and carries no Spring, HTTP, or persistence coupling.
 *
 * <h2>Algorithm</h2>
 * Time is partitioned into contiguous windows of a fixed {@code windowSeconds} duration, aligned to
 * the epoch. Each distinct key gets a counter for the window it currently falls in; the first
 * request in a new window resets that key's counter to zero. A key is permitted while its count
 * within the current window is strictly below the configured {@code maxRequests}; the request that
 * would exceed the limit (and every further request in that window) is rejected. When the window
 * rolls over the key is permitted again — this is the "window resets after the configured duration"
 * behaviour the tests assert.
 *
 * <h2>Thread-safety and unbounded-growth defence</h2>
 * State lives in a {@link ConcurrentHashMap} keyed by the caller-supplied key; each entry holds the
 * window index it was last seen in and an {@link AtomicInteger} count. {@link #tryAcquire(String)}
 * uses an atomic {@code compute} so concurrent callers for the same key observe a consistent
 * count (no lost increments). To keep the map from growing without bound as keys (IPs, emails)
 * churn, every acquire opportunistically evicts entries whose window is older than the current one,
 * and the sweep is throttled to run at most once per window.
 *
 * <p>A non-positive {@code maxRequests} is treated as "limiter disabled" — {@link #tryAcquire(String)}
 * always returns {@code true} and no state is retained. This lets a profile effectively turn the
 * limit off without special-casing the call sites.
 */
final class FixedWindowRateLimiter {

    private final Clock clock;
    private final int maxRequests;
    private final long windowMillis;

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private volatile long lastSweepWindowIndex = Long.MIN_VALUE;

    /**
     * @param clock       time source (injectable for tests)
     * @param maxRequests the maximum number of requests permitted per key per window; {@code <= 0}
     *                    disables the limiter (every request is permitted)
     * @param window      the window duration; must be positive when the limiter is enabled
     */
    FixedWindowRateLimiter(Clock clock, int maxRequests, Duration window) {
        this.clock = clock;
        this.maxRequests = maxRequests;
        long millis = window == null ? 0L : window.toMillis();
        this.windowMillis = millis <= 0 ? 1L : millis;
    }

    /** @return {@code true} if the limiter is enforcing a limit (a positive maxRequests). */
    boolean isEnabled() {
        return maxRequests > 0;
    }

    /** @return the configured window duration (used to populate {@code Retry-After}). */
    Duration window() {
        return Duration.ofMillis(windowMillis);
    }

    /**
     * Attempts to account one request against {@code key}.
     *
     * @param key the limiter key (e.g. {@code "ip:1.2.3.4"} or {@code "login-email:a@b.com"})
     * @return {@code true} if the request is within the limit and may proceed; {@code false} if it
     *     exceeds the limit for the current window and must be rejected
     */
    boolean tryAcquire(String key) {
        if (!isEnabled() || key == null) {
            return true;
        }
        long now = clock.millis();
        long windowIndex = now / windowMillis;

        evictStaleWindows(windowIndex);

        AtomicInteger count = new AtomicInteger();
        windows.compute(key, (k, existing) -> {
            if (existing == null || existing.windowIndex != windowIndex) {
                Window fresh = new Window(windowIndex);
                count.set(fresh.count.incrementAndGet());
                return fresh;
            }
            count.set(existing.count.incrementAndGet());
            return existing;
        });
        return count.get() <= maxRequests;
    }

    /**
     * Returns how long (in whole seconds, at least 1) until the current window rolls over, for the
     * {@code Retry-After} header. Independent of any key.
     */
    long secondsUntilWindowReset() {
        long now = clock.millis();
        long windowIndex = now / windowMillis;
        long windowEnd = (windowIndex + 1) * windowMillis;
        long remaining = windowEnd - now;
        return Math.max(1L, (remaining + 999L) / 1000L);
    }

    /**
     * Drops any key whose last-seen window precedes the current window, so the map cannot grow
     * without bound as keys churn. The sweep runs at most once per window (cheap CAS-free guard):
     * repeated acquires within the same window skip it.
     */
    private void evictStaleWindows(long currentWindowIndex) {
        if (lastSweepWindowIndex == currentWindowIndex) {
            return;
        }
        lastSweepWindowIndex = currentWindowIndex;
        windows.values().removeIf(w -> w.windowIndex < currentWindowIndex);
    }

    /** Per-key window state: the window it belongs to and the count observed within it. */
    private static final class Window {
        private final long windowIndex;
        private final AtomicInteger count = new AtomicInteger(0);

        private Window(long windowIndex) {
            this.windowIndex = windowIndex;
        }
    }
}
