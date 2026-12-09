package io.github.nokibuzz.bootscope.core.metrics;

import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;

/**
 * The vital signs of a Spring Boot app, each with a short "ok" or "SUSPICIOUS" note. Metrics the app
 * does not expose are listed once at the end, so the agent knows what it cannot see.
 *
 * <p>Timer counts and totals from Actuator are cumulative since start; the note says so.
 */
public final class MetricsSnapshot {

    // Phase 1: fixed queries.
    static final MetricQuery HEAP_USED = MetricQuery.of("jvm.memory.used", "area:heap");
    static final MetricQuery HEAP_MAX = MetricQuery.of("jvm.memory.max", "area:heap");
    /** Old generation in use right after the last major collection: memory that the app still holds. */
    static final MetricQuery GC_LIVE = MetricQuery.of("jvm.gc.live.data.size");
    static final MetricQuery GC_MAX_DATA = MetricQuery.of("jvm.gc.max.data.size");
    static final MetricQuery GC_PAUSE = MetricQuery.of("jvm.gc.pause");
    static final MetricQuery GC_OVERHEAD = MetricQuery.of("jvm.gc.overhead");
    static final MetricQuery UPTIME = MetricQuery.of("process.uptime");
    static final MetricQuery CPU = MetricQuery.of("process.cpu.usage");
    static final MetricQuery THREADS_LIVE = MetricQuery.of("jvm.threads.live");
    static final MetricQuery THREADS_PEAK = MetricQuery.of("jvm.threads.peak");
    static final MetricQuery THREADS_BLOCKED = MetricQuery.of("jvm.threads.states", "state:blocked");
    static final MetricQuery THREADS_WAITING = MetricQuery.of("jvm.threads.states", "state:waiting");
    static final MetricQuery HTTP = MetricQuery.of("http.server.requests");
    static final MetricQuery HTTP_5XX = MetricQuery.of("http.server.requests", "outcome:SERVER_ERROR");
    static final MetricQuery HTTP_ACTIVE = MetricQuery.of("http.server.requests.active");
    static final MetricQuery TOMCAT_BUSY = MetricQuery.of("tomcat.threads.busy");
    static final MetricQuery TOMCAT_MAX = MetricQuery.of("tomcat.threads.config.max");
    static final MetricQuery HIKARI_ACTIVE = MetricQuery.of("hikaricp.connections.active");
    static final MetricQuery HIKARI_MAX = MetricQuery.of("hikaricp.connections.max");
    static final MetricQuery HIKARI_PENDING = MetricQuery.of("hikaricp.connections.pending");
    static final MetricQuery KAFKA_LAG = MetricQuery.of("kafka.consumer.fetch.manager.records.lag.max");
    static final MetricQuery EXECUTOR_ACTIVE = MetricQuery.of("executor.active");
    static final MetricQuery GC_ALLOCATED = MetricQuery.of("jvm.gc.memory.allocated");
    static final MetricQuery KAFKA_LAST_POLL = MetricQuery.of("kafka.consumer.last.poll.seconds.ago");
    static final MetricQuery KAFKA_POLL_GAP = MetricQuery.of("kafka.consumer.time.between.poll.max");
    /** Spring Kafka polls at least every 5 s (pollTimeout) when healthy. Three times that is not normal. */
    static final double KAFKA_POLL_GAP_WARN_SECONDS = 15;
    public static final MetricQuery GC_ALLOCATED_QUERY = GC_ALLOCATED;

    /**
     * Read twice, {@link #SAMPLE_SECONDS} apart: recent GC rates instead of averages since start, and CPU and
     * BLOCKED threads, which spike for a moment in a healthy app (startup, JIT) and only matter when they stay.
     */
    public static final List<MetricQuery> RATE_SAMPLES = List.of(GC_PAUSE, GC_ALLOCATED, THREADS_BLOCKED, CPU);
    public static final int SAMPLE_SECONDS = 2;
    /** Keys for the second sample: the same query with a marker, so both samples fit in one map. */
    public static String secondSampleKey(MetricQuery q) {
        return q.key() + "#2";
    }
    static final int MAX_PARTITIONS = 30;
    static final double GC_PAUSES_PER_SECOND_WARN = 10;

    /**
     * Read first and one at a time: Bootscope's own parallel requests would otherwise show up as busy
     * request threads (observer effect).
     */
    public static final List<MetricQuery> IN_FLIGHT = List.of(TOMCAT_BUSY, TOMCAT_MAX, HTTP_ACTIVE);

    public static final List<MetricQuery> PHASE_ONE = List.of(
            HEAP_USED, HEAP_MAX, GC_LIVE, GC_MAX_DATA, GC_PAUSE, GC_OVERHEAD, UPTIME, CPU, THREADS_LIVE, THREADS_PEAK,
            THREADS_BLOCKED, THREADS_WAITING, HTTP, HTTP_5XX, HIKARI_ACTIVE, HIKARI_MAX, HIKARI_PENDING, KAFKA_LAG, KAFKA_LAST_POLL, KAFKA_POLL_GAP,
            EXECUTOR_ACTIVE);

    static final double HEAP_WARN = 0.85;
    static final double LIVE_DATA_WARN = 0.70;
    static final double GC_WARN = 0.10;
    static final double CPU_WARN = 0.90;
    static final double ERROR_RATE_WARN = 0.05;
    static final double KAFKA_LAG_WARN = 1000;

    private MetricsSnapshot() {
    }

    /** Phase 2: per-executor queries, built from the {@code name} tag of {@code executor.active}. */
    public static List<MetricQuery> phaseTwo(MetricValues phaseOne) {
        List<MetricQuery> out = new ArrayList<>();
        // Kafka poll gaps are per consumer client. A sum over clients means nothing, so read each one.
        for (MetricQuery q : List.of(KAFKA_LAST_POLL, KAFKA_POLL_GAP)) {
            for (String client : phaseOne.tagValues(q, "client.id")) {
                if (out.size() < MAX_PARTITIONS) {
                    out.add(MetricQuery.of(q.name(), "client.id:" + client));
                }
            }
        }
        // Kafka: the untagged lag gauge is NaN when partitions disagree. Read each topic/partition.
        if (phaseOne.has(KAFKA_LAG)) {
            for (String topic : phaseOne.tagValues(KAFKA_LAG, "topic")) {
                for (String partition : phaseOne.tagValues(KAFKA_LAG, "partition")) {
                    if (out.size() < MAX_PARTITIONS) {
                        out.add(MetricQuery.of(KAFKA_LAG.name(), "topic:" + topic, "partition:" + partition));
                    }
                }
            }
        }
        for (String name : phaseOne.tagValues(EXECUTOR_ACTIVE, "name")) {
            out.add(MetricQuery.of("executor.active", "name:" + name));
            out.add(MetricQuery.of("executor.pool.max", "name:" + name));
            out.add(MetricQuery.of("executor.queued", "name:" + name));
        }
        return out;
    }

    public static ToolResult summarize(String target, MetricValues v, int sourceBytes) {
        List<String> lines = new ArrayList<>();
        List<String> suspicious = new ArrayList<>();
        List<String> missing = new ArrayList<>();

        // Heap
        OptionalDouble used = v.value(HEAP_USED);
        OptionalDouble max = v.value(HEAP_MAX);
        if (used.isPresent()) {
            String line = "Heap: " + Text.mib(used.getAsDouble());
            if (max.isPresent() && max.getAsDouble() > 0) {
                double ratio = used.getAsDouble() / max.getAsDouble();
                line += " of " + Text.mib(max.getAsDouble()) + " (" + Text.pct(ratio) + ")";
                line += note(ratio >= HEAP_WARN, "heap above " + Text.pct(HEAP_WARN), suspicious, "heap");
            }
            lines.add(line);
        } else {
            missing.add("jvm.memory.*");
        }

        // Heap use swings with garbage. Live data after GC does not: if it stays high, the app holds the memory.
        OptionalDouble liveData = v.value(GC_LIVE);
        OptionalDouble liveDataMax = v.value(GC_MAX_DATA);
        if (liveData.isPresent() && liveDataMax.isPresent() && liveDataMax.getAsDouble() > 0) {
            if (liveData.getAsDouble() <= 0) {
                lines.add("Live data after GC: not measured yet (no old-generation collection since start) -> ok");
            } else {
                double ratio = liveData.getAsDouble() / liveDataMax.getAsDouble();
                lines.add("Live data after GC: " + Text.mib(liveData.getAsDouble()) + " of " + Text.mib(liveDataMax.getAsDouble())
                        + " (" + Text.pct(ratio) + ")" + note(ratio >= LIVE_DATA_WARN,
                        "memory stays in use after GC; the app holds it (leak, or a heap too small for the data)",
                        suspicious, "memory retained after GC"));
            }
        }

        // GC
        OptionalDouble gcCount = v.stat(GC_PAUSE, "COUNT");
        OptionalDouble gcTotal = v.stat(GC_PAUSE, "TOTAL_TIME");
        OptionalDouble gcMax = v.stat(GC_PAUSE, "MAX");
        OptionalDouble overhead = v.value(GC_OVERHEAD);
        OptionalDouble uptime = v.value(UPTIME);
        OptionalDouble gcCount2 = v.stat2(GC_PAUSE, "COUNT");
        OptionalDouble gcTotal2 = v.stat2(GC_PAUSE, "TOTAL_TIME");
        OptionalDouble alloc = v.stat(GC_ALLOCATED, "COUNT");
        OptionalDouble alloc2 = v.stat2(GC_ALLOCATED, "COUNT");
        if (gcCount.isPresent() && gcCount2.isPresent() && gcTotal.isPresent() && gcTotal2.isPresent()) {
            double pausesPerSecond = (gcCount2.getAsDouble() - gcCount.getAsDouble()) / SAMPLE_SECONDS;
            double recentShare = (gcTotal2.getAsDouble() - gcTotal.getAsDouble()) / SAMPLE_SECONDS;
            StringBuilder line = new StringBuilder("GC (last ").append(SAMPLE_SECONDS).append(" s): ")
                    .append(Text.num(Math.round(pausesPerSecond * 10) / 10.0)).append(" pauses/s, ")
                    .append(Text.pct(recentShare)).append(" of wall time in pauses");
            if (alloc.isPresent() && alloc2.isPresent()) {
                line.append(", allocating ").append(Text.mib((alloc2.getAsDouble() - alloc.getAsDouble()) / SAMPLE_SECONDS)).append("/s");
            }
            gcMax.ifPresent(m -> line.append(", recent max pause ").append(Text.millis(m)));
            boolean warn = recentShare >= GC_WARN / 2 || pausesPerSecond >= GC_PAUSES_PER_SECOND_WARN;
            line.append(note(warn, "GC is running very often; check allocation churn or a heap that is too small", suspicious, "gc"));
            lines.add(line.toString());
        } else if (gcCount.isPresent() || overhead.isPresent()) {
            StringBuilder line = new StringBuilder("GC:");
            Double share = null;
            if (overhead.isPresent()) {
                share = overhead.getAsDouble();
                line.append(" overhead ").append(Text.pct(share)).append(" of CPU (recent)");
            } else if (gcTotal.isPresent() && uptime.isPresent() && uptime.getAsDouble() > 0) {
                share = gcTotal.getAsDouble() / uptime.getAsDouble();
                line.append(" ").append(Text.pct(share)).append(" of uptime in pauses");
            }
            gcCount.ifPresent(c -> line.append(", ").append(Text.num(c)).append(" pauses since start"));
            gcMax.ifPresent(m -> line.append(", recent max ").append(Text.millis(m)));
            line.append(note(share != null && share >= GC_WARN, "GC share above " + Text.pct(GC_WARN), suspicious, "gc"));
            lines.add(line.toString());
        } else {
            missing.add("jvm.gc.*");
        }

        // CPU
        v.value(CPU).ifPresentOrElse(cpu -> {
            // Warn only when CPU is still high SAMPLE_SECONDS later, so a startup or JIT spike is not a finding.
            OptionalDouble later = v.stat2(CPU, "VALUE");
            String text = "Process CPU: " + Text.pct(cpu)
                    + later.stream().mapToObj(c -> " (" + Text.pct(c) + " " + SAMPLE_SECONDS + " s later)").findFirst().orElse("");
            boolean warn = cpu >= CPU_WARN && (later.isEmpty() || later.getAsDouble() >= CPU_WARN);
            lines.add(text + note(warn, "CPU stays above " + Text.pct(CPU_WARN), suspicious, "cpu"));
        }, () -> missing.add("process.cpu.usage"));

        // Threads
        OptionalDouble live = v.value(THREADS_LIVE);
        if (live.isPresent()) {
            StringBuilder line = new StringBuilder("Threads: ").append(Text.num(live.getAsDouble())).append(" live");
            v.value(THREADS_PEAK).ifPresent(p -> line.append(" (peak ").append(Text.num(p)).append(")"));
            OptionalDouble blocked = v.value(THREADS_BLOCKED);
            blocked.ifPresent(b -> line.append(", ").append(Text.num(b)).append(" BLOCKED"));
            v.value(THREADS_WAITING).ifPresent(w -> line.append(", ").append(Text.num(w)).append(" WAITING"));
            // A single read can catch threads that wait a moment for a monitor, for example at startup.
            // With a second read, warn only when 2+ threads are still BLOCKED SAMPLE_SECONDS later.
            OptionalDouble blockedLater = v.stat2(THREADS_BLOCKED, "VALUE");
            blockedLater.ifPresent(b -> line.append(" (").append(Text.num(b)).append(" BLOCKED ")
                    .append(SAMPLE_SECONDS).append(" s later)"));
            boolean warn = blocked.isPresent() && blocked.getAsDouble() >= 2
                    && (blockedLater.isEmpty() || blockedLater.getAsDouble() >= 2);
            line.append(note(warn, "2+ threads stay BLOCKED on monitors; run thread_dump_summary", suspicious, "threads"));
            lines.add(line.toString());
        } else {
            missing.add("jvm.threads.*");
        }

        // HTTP
        OptionalDouble count = v.stat(HTTP, "COUNT");
        if (count.isPresent() && count.getAsDouble() > 0) {
            double c = count.getAsDouble();
            StringBuilder line = new StringBuilder("HTTP server: ").append(Text.num(c)).append(" requests since start");
            v.stat(HTTP, "TOTAL_TIME").ifPresent(t -> line.append(", avg ").append(Text.millis(t / c)));
            v.stat(HTTP, "MAX").ifPresent(m -> line.append(", recent max ").append(Text.millis(m)));
            double errors = v.stat(HTTP_5XX, "COUNT").orElse(0);
            double rate = errors / c;
            line.append(", 5xx ").append(Text.pct(rate));
            line.append(note(rate >= ERROR_RATE_WARN, "5xx rate above " + Text.pct(ERROR_RATE_WARN), suspicious, "http errors"));
            lines.add(line.toString());
        } else if (count.isPresent()) {
            lines.add("HTTP server: no requests recorded yet");
        } else {
            missing.add("http.server.requests");
        }
        OptionalDouble active = v.stat(HTTP_ACTIVE, "ACTIVE_TASKS");
        OptionalDouble busy = v.value(TOMCAT_BUSY);
        OptionalDouble tMax = v.value(TOMCAT_MAX);
        if (active.isPresent() || busy.isPresent()) {
            List<String> parts = new ArrayList<>();
            active.ifPresent(a -> parts.add(Text.num(a) + " active"));
            v.stat(HTTP_ACTIVE, "MAX").ifPresent(d -> parts.add("oldest running " + Text.millis(d)));
            boolean warn = false;
            StringBuilder line = new StringBuilder("In-flight requests: ");
            if (busy.isPresent()) {
                String b = "Tomcat threads busy " + Text.num(busy.getAsDouble());
                if (tMax.isPresent() && tMax.getAsDouble() > 0) {
                    b += " of max " + Text.num(tMax.getAsDouble());
                    warn = busy.getAsDouble() / tMax.getAsDouble() >= 0.9;
                }
                parts.add(b);
            }
            line.append(String.join(", ", parts));
            OptionalDouble oldest = v.stat(HTTP_ACTIVE, "MAX");
            boolean stuck = oldest.isPresent() && oldest.getAsDouble() >= 10;
            line.append(note(warn || stuck, warn ? "request threads nearly exhausted" : "a request has been running 10s+", suspicious, "in-flight requests"));
            lines.add(line.toString());
        }

        // Executors
        for (String name : v.tagValues(EXECUTOR_ACTIVE, "name")) {
            OptionalDouble a = v.value(MetricQuery.of("executor.active", "name:" + name));
            OptionalDouble m = v.value(MetricQuery.of("executor.pool.max", "name:" + name));
            OptionalDouble q = v.value(MetricQuery.of("executor.queued", "name:" + name));
            if (a.isEmpty()) {
                continue;
            }
            StringBuilder line = new StringBuilder("Executor '").append(Text.inline(name, 40)).append("': ")
                    .append(Text.num(a.getAsDouble())).append(" active");
            boolean full = false;
            if (m.isPresent() && m.getAsDouble() > 0 && m.getAsDouble() < Integer.MAX_VALUE) {
                line.append(" of max ").append(Text.num(m.getAsDouble()));
                full = a.getAsDouble() >= m.getAsDouble();
            }
            q.ifPresent(x -> line.append(", ").append(Text.num(x)).append(" queued"));
            boolean warn = full && q.isPresent() && q.getAsDouble() > 0;
            line.append(note(warn, "pool full with a queue; tasks are waiting", suspicious, "executor " + name));
            lines.add(line.toString());
        }

        // Hikari
        OptionalDouble hActive = v.value(HIKARI_ACTIVE);
        if (hActive.isPresent()) {
            StringBuilder line = new StringBuilder("DB pool (Hikari): ").append(Text.num(hActive.getAsDouble())).append(" active");
            v.value(HIKARI_MAX).ifPresent(m -> line.append(" of ").append(Text.num(m)));
            OptionalDouble pending = v.value(HIKARI_PENDING);
            pending.ifPresent(p -> line.append(", ").append(Text.num(p)).append(" threads waiting for a connection"));
            line.append(note(pending.orElse(0) > 0, "threads are waiting for DB connections", suspicious, "db pool"));
            lines.add(line.toString());
        } else {
            missing.add("hikaricp.*");
        }

        // Kafka
        OptionalDouble lag = v.value(KAFKA_LAG);
        String worstPartition = null;
        double worst = Double.NEGATIVE_INFINITY;
        for (String topic : v.tagValues(KAFKA_LAG, "topic")) {
            for (String partition : v.tagValues(KAFKA_LAG, "partition")) {
                OptionalDouble p = v.value(MetricQuery.of(KAFKA_LAG.name(), "topic:" + topic, "partition:" + partition));
                if (p.isPresent() && p.getAsDouble() > worst) {
                    worst = p.getAsDouble();
                    worstPartition = Text.inline(topic, 60) + "/" + Text.inline(partition, 10);
                }
            }
        }
        if (worstPartition != null) {
            lag = OptionalDouble.of(worst);
        }
        if (lag.isPresent()) {
            lines.add("Kafka consumer lag (max records): " + Text.num(lag.getAsDouble())
                    + (worstPartition == null ? "" : " on " + worstPartition)
                    + note(lag.getAsDouble() >= KAFKA_LAG_WARN, "lag above " + Text.num(KAFKA_LAG_WARN), suspicious, "kafka lag"));
        } else if (v.has(KAFKA_LAG)) {
            lines.add("Kafka consumer lag: the metric exists but has no current value (no recent fetch). Check again, "
                    + "or use metric kafka.consumer.fetch.manager.records.consumed.rate");
        } else {
            missing.add("kafka consumer metrics");
        }

        // A consumer stuck in processing does not poll, so its lag metric goes stale. The poll gap shows it.
        double lastPoll = maxOverTag(v, KAFKA_LAST_POLL, "client.id", false);
        double pollGapMs = maxOverTag(v, KAFKA_POLL_GAP, "client.id", true);
        if (!Double.isNaN(lastPoll) || !Double.isNaN(pollGapMs)) {
            StringBuilder line = new StringBuilder("Kafka consumer polling:");
            if (!Double.isNaN(lastPoll)) {
                line.append(" last poll ").append(Text.num(lastPoll)).append(" s ago");
            }
            if (!Double.isNaN(pollGapMs)) {
                line.append(Double.isNaN(lastPoll) ? " " : ", ").append("longest gap between polls ")
                        .append(Text.num(Math.round(pollGapMs / 100) / 10.0)).append(" s");
            }
            boolean warn = (!Double.isNaN(lastPoll) && lastPoll >= KAFKA_POLL_GAP_WARN_SECONDS)
                    || (!Double.isNaN(pollGapMs) && pollGapMs / 1000 >= KAFKA_POLL_GAP_WARN_SECONDS);
            line.append(note(warn, "the consumer spends a long time processing between polls, so lag metrics can be stale",
                    suspicious, "kafka polling"));
            lines.add(line.toString());
        }

        if (!missing.isEmpty()) {
            lines.add("Not exposed by this app: " + String.join(", ", missing));
        }

        String verdict = suspicious.isEmpty()
                ? "No vital sign looks suspicious."
                : "Suspicious: " + String.join(", ", suspicious) + ".";
        return ToolResult.of("metrics_snapshot", target, verdict).sourceBytes(sourceBytes).lines(lines);
    }

    /** Max of a metric over the values of one tag, or the untagged value. NaN when nothing is known. */
    private static double maxOverTag(MetricValues v, MetricQuery q, String tag, boolean useMaxStat) {
        double best = Double.NaN;
        for (String value : v.tagValues(q, tag)) {
            MetricQuery tagged = MetricQuery.of(q.name(), tag + ":" + value);
            OptionalDouble x = useMaxStat && v.stat(tagged, "MAX").isPresent() ? v.stat(tagged, "MAX") : v.value(tagged);
            if (x.isPresent() && (Double.isNaN(best) || x.getAsDouble() > best)) {
                best = x.getAsDouble();
            }
        }
        if (Double.isNaN(best)) {
            OptionalDouble x = v.value(q);
            if (x.isPresent()) {
                best = x.getAsDouble();
            }
        }
        return best;
    }

    private static String note(boolean warn, String reason, List<String> suspicious, String label) {
        if (warn) {
            suspicious.add(label);
            return " -> SUSPICIOUS: " + reason;
        }
        return " -> ok";
    }
}
