package io.github.nokibuzz.bootscope.core.policy;

import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/**
 * Sliding-window limit per tool and target. It protects the target from an agent that loops, and
 * protects the context window from the same loop.
 */
public final class RateLimiter {

    private static final long WINDOW_MILLIS = 60_000;

    private final int limitPerMinute;
    private final Clock clock;
    private final Map<String, Deque<Long>> calls = new HashMap<>();

    public RateLimiter(int limitPerMinute, Clock clock) {
        this.limitPerMinute = limitPerMinute;
        this.clock = clock;
    }

    public int limitPerMinute() {
        return limitPerMinute;
    }

    /** Records the call and returns true, or returns false when the window is full. */
    public synchronized boolean tryAcquire(String tool, String target) {
        long now = clock.millis();
        Deque<Long> window = calls.computeIfAbsent(tool + "@" + target, k -> new ArrayDeque<>());
        while (!window.isEmpty() && now - window.peekFirst() >= WINDOW_MILLIS) {
            window.pollFirst();
        }
        if (window.size() >= limitPerMinute) {
            return false;
        }
        window.addLast(now);
        return true;
    }
}
