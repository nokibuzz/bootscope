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

    /**
     * Read first and one at a time: Bootscope's own parallel requests would otherwise show up as busy
     * request threads (observer effect).
     */
    public static final List<MetricQuery> IN_FLIGHT = List.of(TOMCAT_BUSY, TOMCAT_MAX, HTTP_ACTIVE);

    public static final List<MetricQuery> PHASE_ONE = List.of(
            HEAP_USED, HEAP_MAX, GC_PAUSE, GC_OVERHEAD, UPTIME, CPU, THREADS_LIVE, THREADS_PEAK,
            THREADS_BLOCKED, THREADS_WAITING, HTTP, HTTP_5XX, HIKARI_ACTIVE, HIKARI_MAX, HIKARI_PENDING, KAFKA_LAG, EXECUTOR_ACTIVE);

    static final double HEAP_WARN = 0.85;
    static final double GC_WARN = 0.10;
    static final double CPU_WARN = 0.90;
    static final double ERROR_RATE_WARN = 0.05;
    static final double KAFKA_LAG_WARN = 1000;

    private MetricsSnapshot() {
    }

    /** Phase 2: per-executor queries, built from the {@code name} tag of {@code executor.active}. */
    public static List<MetricQuery> phaseTwo(MetricValues phaseOne) {
        List<MetricQuery> out = new ArrayList<>();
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

        // GC
        OptionalDouble gcCount = v.stat(GC_PAUSE, "COUNT");
        OptionalDouble gcTotal = v.stat(GC_PAUSE, "TOTAL_TIME");
        OptionalDouble gcMax = v.stat(GC_PAUSE, "MAX");
        OptionalDouble overhead = v.value(GC_OVERHEAD);
        OptionalDouble uptime = v.value(UPTIME);
        if (gcCount.isPresent() || overhead.isPresent()) {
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
        v.value(CPU).ifPresentOrElse(
                cpu -> lines.add("Process CPU: " + Text.pct(cpu) + note(cpu >= CPU_WARN, "CPU above " + Text.pct(CPU_WARN), suspicious, "cpu")),
                () -> missing.add("process.cpu.usage"));

        // Threads
        OptionalDouble live = v.value(THREADS_LIVE);
        if (live.isPresent()) {
            StringBuilder line = new StringBuilder("Threads: ").append(Text.num(live.getAsDouble())).append(" live");
            v.value(THREADS_PEAK).ifPresent(p -> line.append(" (peak ").append(Text.num(p)).append(")"));
            OptionalDouble blocked = v.value(THREADS_BLOCKED);
            blocked.ifPresent(b -> line.append(", ").append(Text.num(b)).append(" BLOCKED"));
            v.value(THREADS_WAITING).ifPresent(w -> line.append(", ").append(Text.num(w)).append(" WAITING"));
            boolean warn = blocked.isPresent() && blocked.getAsDouble() >= 2;
            line.append(note(warn, "2+ threads BLOCKED on monitors; run thread_dump_summary", suspicious, "threads"));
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
                    b += "/" + Text.num(tMax.getAsDouble());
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
        v.value(KAFKA_LAG).ifPresentOrElse(
                lag -> lines.add("Kafka consumer lag (max records): " + Text.num(lag)
                        + note(lag >= KAFKA_LAG_WARN, "lag above " + Text.num(KAFKA_LAG_WARN), suspicious, "kafka lag")),
                () -> missing.add("kafka consumer metrics"));

        if (!missing.isEmpty()) {
            lines.add("Not exposed by this app: " + String.join(", ", missing));
        }

        String verdict = suspicious.isEmpty()
                ? "No vital sign looks suspicious."
                : "Suspicious: " + String.join(", ", suspicious) + ".";
        return ToolResult.of("metrics_snapshot", target, verdict).sourceBytes(sourceBytes).lines(lines);
    }

    private static String note(boolean warn, String reason, List<String> suspicious, String label) {
        if (warn) {
            suspicious.add(label);
            return " -> SUSPICIOUS: " + reason;
        }
        return " -> ok";
    }
}
