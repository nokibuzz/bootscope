package io.github.nokibuzz.bootscope.core.threads;

import java.util.List;
import java.util.Map;

/** Structured result of analyzing one thread dump. Kept separate from rendering so it is easy to test. */
public record ThreadDumpAnalysis(
        int total,
        Map<String, Integer> byState,
        List<Deadlock> deadlocks,
        List<Contention> contention,
        List<Pool> pools,
        List<Signature> busySignatures) {

    /** A cycle of threads each waiting for a lock held by the next. */
    public record Deadlock(List<Edge> edges) {
    }

    /** One link in a deadlock cycle. */
    public record Edge(String thread, String state, String lock, String heldBy, String at) {
    }

    /** Several threads waiting for the same lock. */
    public record Contention(String lock, String owner, int waiters, String ownerAt) {
    }

    /**
     * Threads grouped by name prefix (for example {@code http-nio-8080-exec}). A thread is idle when
     * it is parked waiting for work in its pool's queue.
     */
    public record Pool(String prefix, int size, int busy, String dominantSignature, int dominantCount,
                       int waitingOnOtherWork) {

        public boolean saturated() {
            return size >= 2 && busy == size;
        }

        /**
         * Most busy threads only wait for a result from other threads (a Future, a latch). Such a pool
         * is usually a symptom; the pool doing the slow work is the better lead.
         */
        public boolean mostlyWaitingOnOthers() {
            return busy > 0 && waitingOnOtherWork * 2 > busy;
        }
    }

    /** Busy (non-idle) threads that share the same stack signature. */
    public record Signature(String signature, int count, String state) {
    }

    public boolean hasDeadlock() {
        return !deadlocks.isEmpty();
    }

    /** Saturated pools, the likely cause first (pools doing the slow work before pools waiting on them). */
    public List<Pool> saturatedPools() {
        return pools.stream().filter(Pool::saturated)
                .sorted(java.util.Comparator.comparing(Pool::mostlyWaitingOnOthers))
                .toList();
    }
}
