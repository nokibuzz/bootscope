package io.github.nokibuzz.bootscope.core.threads;

import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Contention;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Deadlock;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Edge;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Pool;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Signature;
import io.github.nokibuzz.bootscope.core.threads.ThreadInfo.Frame;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Finds the signal in an Actuator thread dump (JSON format): deadlocks, lock contention, saturated
 * pools and repeated stack signatures. Pure function of the input, no I/O.
 */
public final class ThreadDumpAnalyzer {

    private static final Pattern TRAILING_ID = Pattern.compile("[-_#. ]?\\d+$");
    private static final List<String> FRAMEWORK_PREFIXES = List.of(
            "java.", "javax.", "jdk.", "sun.", "com.sun.", "jakarta.", "kotlin.", "org.springframework.",
            "org.apache.", "io.micrometer.", "ch.qos.", "org.slf4j.", "com.zaxxer.", "io.netty.",
            "reactor.", "org.hibernate.", "com.fasterxml.", "tools.jackson.", "org.eclipse.jetty.",
            "io.undertow.", "org.xnio.");

    private static final int MAX_SIGNATURES = 5;
    private static final int MAX_POOLS = 6;
    private static final int MAX_CONTENTION = 5;

    public ThreadDumpAnalysis analyze(JsonNode dump) {
        List<ThreadInfo> threads = new ArrayList<>();
        for (JsonNode t : dump.path("threads")) {
            threads.add(ThreadInfo.from(t));
        }
        Map<Long, ThreadInfo> byId = new HashMap<>();
        threads.forEach(t -> byId.put(t.id(), t));

        Map<String, Integer> byState = new TreeMap<>();
        threads.forEach(t -> byState.merge(t.state(), 1, Integer::sum));

        List<Deadlock> deadlocks = findDeadlocks(threads, byId);
        Set<Long> inDeadlock = new HashSet<>();
        for (Deadlock d : deadlocks) {
            for (Edge e : d.edges()) {
                threads.stream().filter(t -> t.name().equals(e.thread())).forEach(t -> inDeadlock.add(t.id()));
            }
        }

        return new ThreadDumpAnalysis(threads.size(), byState, deadlocks,
                findContention(threads, byId, inDeadlock), findPools(threads), findSignatures(threads));
    }

    // --- deadlocks: cycles in the "waits for lock owned by" graph -------------------------------

    private List<Deadlock> findDeadlocks(List<ThreadInfo> threads, Map<Long, ThreadInfo> byId) {
        List<Deadlock> out = new ArrayList<>();
        Set<Long> reported = new HashSet<>();
        for (ThreadInfo start : threads) {
            if (reported.contains(start.id()) || !start.waitsOnOwnedLock()) {
                continue;
            }
            List<ThreadInfo> path = new ArrayList<>();
            Map<Long, Integer> indexInPath = new HashMap<>();
            ThreadInfo cur = start;
            while (cur != null && cur.waitsOnOwnedLock() && !indexInPath.containsKey(cur.id())) {
                indexInPath.put(cur.id(), path.size());
                path.add(cur);
                cur = byId.get(cur.lockOwnerId());
            }
            if (cur != null && indexInPath.containsKey(cur.id())) {
                List<ThreadInfo> cycle = path.subList(indexInPath.get(cur.id()), path.size());
                if (cycle.stream().noneMatch(t -> reported.contains(t.id()))) {
                    List<Edge> edges = new ArrayList<>();
                    for (ThreadInfo t : cycle) {
                        ThreadInfo owner = byId.get(t.lockOwnerId());
                        edges.add(new Edge(Text.inline(t.name(), 60), t.state(), Text.inline(t.lockName(), 100),
                                owner == null ? "?" : Text.inline(owner.name(), 60), appFrame(t)));
                        reported.add(t.id());
                    }
                    out.add(new Deadlock(edges));
                }
            }
        }
        return out;
    }

    // --- contention: several threads waiting for the same owned lock ----------------------------

    private List<Contention> findContention(List<ThreadInfo> threads, Map<Long, ThreadInfo> byId, Set<Long> skip) {
        Map<String, List<ThreadInfo>> byLock = new LinkedHashMap<>();
        for (ThreadInfo t : threads) {
            if (t.waitsOnOwnedLock() && t.lockName() != null && !skip.contains(t.id())) {
                byLock.computeIfAbsent(t.lockName(), k -> new ArrayList<>()).add(t);
            }
        }
        return byLock.entrySet().stream()
                .filter(e -> e.getValue().size() >= 2)
                .sorted(Comparator.comparingInt((Map.Entry<String, List<ThreadInfo>> e) -> e.getValue().size()).reversed())
                .limit(MAX_CONTENTION)
                .map(e -> {
                    ThreadInfo first = e.getValue().get(0);
                    ThreadInfo owner = byId.get(first.lockOwnerId());
                    return new Contention(Text.inline(e.getKey(), 100),
                            Text.inline(owner != null ? owner.name() : first.lockOwnerName(), 60),
                            e.getValue().size(), owner == null ? "" : appFrame(owner));
                })
                .toList();
    }

    // --- pools: threads grouped by name prefix ---------------------------------------------------

    private List<Pool> findPools(List<ThreadInfo> threads) {
        Map<String, List<ThreadInfo>> byPrefix = new LinkedHashMap<>();
        for (ThreadInfo t : threads) {
            String prefix = TRAILING_ID.matcher(t.name()).replaceFirst("");
            if (!prefix.equals(t.name())) {
                byPrefix.computeIfAbsent(prefix, k -> new ArrayList<>()).add(t);
            }
        }
        List<Pool> pools = new ArrayList<>();
        for (Map.Entry<String, List<ThreadInfo>> e : byPrefix.entrySet()) {
            List<ThreadInfo> members = e.getValue();
            if (members.size() < 2) {
                continue;
            }
            List<ThreadInfo> busy = members.stream().filter(t -> !isIdle(t)).toList();
            Map<String, Integer> sigCounts = new HashMap<>();
            busy.forEach(t -> sigCounts.merge(signature(t), 1, Integer::sum));
            Map.Entry<String, Integer> dominant = sigCounts.entrySet().stream()
                    .max(Map.Entry.comparingByValue()).orElse(null);
            int waiting = (int) busy.stream().filter(ThreadDumpAnalyzer::waitsOnOtherWork).count();
            pools.add(new Pool(Text.inline(e.getKey(), 60), members.size(), busy.size(),
                    dominant == null ? "" : dominant.getKey(), dominant == null ? 0 : dominant.getValue(), waiting));
        }
        pools.sort(Comparator.comparing(Pool::saturated).reversed()
                .thenComparing(Pool::mostlyWaitingOnOthers)
                .thenComparing(Comparator.comparingInt(Pool::busy).reversed()));
        return pools.stream().limit(MAX_POOLS).toList();
    }

    // --- signatures: what busy threads are doing -------------------------------------------------

    private List<Signature> findSignatures(List<ThreadInfo> threads) {
        Map<String, List<ThreadInfo>> bySig = new HashMap<>();
        for (ThreadInfo t : threads) {
            if (!isIdle(t) && !t.frames().isEmpty() && !isJvmInternal(t)) {
                bySig.computeIfAbsent(signature(t), k -> new ArrayList<>()).add(t);
            }
        }
        return bySig.entrySet().stream()
                .filter(e -> e.getValue().size() >= 2)
                .sorted(Comparator.comparingInt((Map.Entry<String, List<ThreadInfo>> e) -> e.getValue().size()).reversed())
                .limit(MAX_SIGNATURES)
                .map(e -> new Signature(e.getKey(), e.getValue().size(), e.getValue().get(0).state()))
                .toList();
    }

    // --- helpers ---------------------------------------------------------------------------------

    /** Parked waiting for work: the normal state of an idle pool thread. */
    static boolean isIdle(ThreadInfo t) {
        for (Frame f : t.frames()) {
            String c = f.className();
            String m = f.methodName();
            if ((m.equals("getTask") && c.endsWith("ThreadPoolExecutor"))
                    || (m.equals("awaitWork") && c.endsWith("ForkJoinPool"))
                    || (m.equals("take") && c.endsWith("DelayedWorkQueue"))
                    || (m.equals("run") && c.endsWith("NioEndpoint$Poller"))
                    || (m.equals("serverSocketAccept") && c.endsWith("NioEndpoint"))
                    || (m.equals("accept") && c.contains("ServerSocketChannelImpl"))
                    // Waiting for the next item of a queue: the idle state of workers and cleaner threads.
                    || (m.equals("remove") && c.equals("java.lang.ref.ReferenceQueue"))
                    || ((m.equals("take") || m.equals("poll")) && c.startsWith("java.util.concurrent.")
                        && (c.endsWith("BlockingQueue") || c.endsWith("SynchronousQueue") || c.endsWith("TransferQueue")
                            || c.endsWith("DelayQueue") || c.endsWith("BlockingDeque")))) {
                return true;
            }
        }
        return false;
    }

    /** Blocked until another thread produces a result: Future.get, CompletableFuture.join, latches. */
    static boolean waitsOnOtherWork(ThreadInfo t) {
        for (Frame f : t.frames()) {
            String c = f.className();
            String m = f.methodName();
            if ((c.equals("java.util.concurrent.FutureTask") && m.equals("awaitDone"))
                    || (c.equals("java.util.concurrent.CompletableFuture")
                        && (m.equals("waitingGet") || m.equals("timedGet") || m.equals("join") || m.equals("get")))
                    || (c.equals("java.util.concurrent.CountDownLatch") && m.equals("await"))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isJvmInternal(ThreadInfo t) {
        String n = t.name();
        return n.equals("Reference Handler") || n.equals("Finalizer") || n.equals("Signal Dispatcher")
                || n.equals("Common-Cleaner") || n.equals("Notification Thread") || n.startsWith("Attach Listener");
    }

    /** Top frame plus first application frame, for example {@code Thread.sleep <- Gateway.call(Gateway.java:20)}. */
    static String signature(ThreadInfo t) {
        if (t.frames().isEmpty()) {
            return "(no stack)";
        }
        String top = t.frames().get(0).shortName();
        String app = appFrame(t);
        return app.isEmpty() || app.startsWith(t.frames().get(0).className() + "." + t.frames().get(0).methodName())
                ? Text.inline(top, 160)
                : Text.inline(top + " <- " + app, 200);
    }

    static String appFrame(ThreadInfo t) {
        for (Frame f : t.frames()) {
            if (FRAMEWORK_PREFIXES.stream().noneMatch(p -> f.className().startsWith(p))) {
                return f.location();
            }
        }
        return t.frames().isEmpty() ? "" : t.frames().get(0).location();
    }
}
