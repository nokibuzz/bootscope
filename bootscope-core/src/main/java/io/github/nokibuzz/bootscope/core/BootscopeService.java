package io.github.nokibuzz.bootscope.core;

import io.github.nokibuzz.bootscope.core.actuator.ActuatorClient;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorException;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorResponse;
import io.github.nokibuzz.bootscope.core.audit.AuditLog;
import io.github.nokibuzz.bootscope.core.config.Settings;
import io.github.nokibuzz.bootscope.core.env.ConfigOverrides;
import io.github.nokibuzz.bootscope.core.env.ConfigProperty;
import io.github.nokibuzz.bootscope.core.health.HealthSummarizer;
import io.github.nokibuzz.bootscope.core.inspect.AppInfo;
import io.github.nokibuzz.bootscope.core.inspect.HttpMappings;
import io.github.nokibuzz.bootscope.core.inspect.Loggers;
import io.github.nokibuzz.bootscope.core.inspect.Migrations;
import io.github.nokibuzz.bootscope.core.inspect.ScheduledTasks;
import io.github.nokibuzz.bootscope.core.logs.RecentErrors;
import io.github.nokibuzz.bootscope.core.metrics.MetricDetail;
import io.github.nokibuzz.bootscope.core.metrics.MetricQuery;
import io.github.nokibuzz.bootscope.core.metrics.MetricValues;
import io.github.nokibuzz.bootscope.core.metrics.MetricsSnapshot;
import io.github.nokibuzz.bootscope.core.output.DumpStore;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.Similar;
import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import io.github.nokibuzz.bootscope.core.policy.RateLimiter;
import io.github.nokibuzz.bootscope.core.target.Target;
import io.github.nokibuzz.bootscope.core.target.TargetRegistry;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalyzer;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpSummarizer;
import io.github.nokibuzz.bootscope.core.triage.Triage;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Transport-free entry point for every Bootscope tool. Every call goes through the same steps:
 * <ol>
 *   <li>refuse the call if the tool is disabled or the rate limit is reached,</li>
 *   <li>read Actuator (GET only) and summarize,</li>
 *   <li>scrub secrets from the result and fit it into the response budget,</li>
 *   <li>write one audit line (never the content).</li>
 * </ol>
 * Errors become short, honest messages, so the agent can tell "the app is unreachable" from "the
 * app is unhealthy".
 */
public final class BootscopeService {

    static final int LOG_TAIL_BYTES = 512 * 1024;
    static final int TRIAGE_ERROR_MINUTES = 15;
    /** Triage merges six summaries, so it gets a larger budget than a single tool. */
    static final int TRIAGE_MIN_TOKENS = 1200;
    private static final Pattern METRIC_NAME = Pattern.compile("[A-Za-z0-9._-]{1,200}");
    private static final Pattern PROPERTY_NAME = Pattern.compile("[A-Za-z0-9._\\[\\]-]{1,200}");
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9._-]{1,100}:[^\\s&]{1,200}");

    private final TargetRegistry targets;
    private final ActuatorClient client;
    private final DumpStore dumps;
    private final Masker masker;
    private final AuditLog audit;
    private final RateLimiter rateLimiter;
    private final Set<String> disabledTools;
    private final int maxResponseTokens;
    private final Clock clock;
    private final HealthSummarizer health;
    private final RecentErrors recentErrors;
    private final ConfigProperty configProperty;
    private final ThreadDumpAnalyzer threadAnalyzer = new ThreadDumpAnalyzer();
    private final java.util.concurrent.ExecutorService triageExecutor =
            java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();

    public BootscopeService(Settings settings, ActuatorClient client, Clock clock) {
        this.targets = new TargetRegistry(settings.targets());
        this.client = client;
        this.dumps = new DumpStore(settings.dumpDir(), clock);
        this.masker = new Masker(settings.maskPatterns());
        this.audit = new AuditLog(settings.auditFile(), clock);
        this.rateLimiter = new RateLimiter(settings.rateLimitPerMinute(), clock);
        this.disabledTools = settings.disabledTools();
        this.maxResponseTokens = settings.maxResponseTokens();
        this.clock = clock;
        this.health = new HealthSummarizer(masker);
        this.recentErrors = new RecentErrors(masker);
        this.configProperty = new ConfigProperty(masker);
    }

    // --- tools -----------------------------------------------------------------------------------

    public String listTargets() {
        long start = clock.millis();
        if (disabledTools.contains("list_targets")) {
            return disabled("list_targets");
        }
        List<Target> all = targets.all();
        if (all.isEmpty()) {
            return "No targets are configured. Start Bootscope with --target <actuator-url> or --config <file>.";
        }
        List<CompletableFuture<String>> rows = new ArrayList<>();
        for (Target t : all) {
            String head = "- " + t.name() + " [" + t.environment() + (t.isProduction() ? ", read-only enforced" : "") + "] "
                    + t.actuatorUrl() + " (auth: " + t.auth().describe() + "): ";
            String warning = t.sendsCredentialsInClear() ? " WARNING: credentials travel over plain HTTP to a remote host." : "";
            rows.add(client.getAsync(t, "").handle((resp, err) -> {
                if (err != null) {
                    return head + "UNREACHABLE (" + rootMessage(err) + ")" + warning;
                }
                if (!resp.found()) {
                    return head + "reachable, but the base URL returned 404. Check the Actuator base path." + warning;
                }
                List<String> endpoints = new ArrayList<>();
                resp.body().path("_links").propertyNames().forEach(n -> {
                    if (!n.equals("self") && !n.contains("-")) {
                        endpoints.add(Text.inline(n, 40));
                    }
                });
                return head + "reachable. Exposed endpoints: "
                        + String.join(", ", endpoints.stream().distinct().sorted().toList()) + "." + warning;
            }));
        }
        StringBuilder sb = new StringBuilder("Targets:\n");
        rows.forEach(f -> sb.append(f.join()).append('\n'));
        sb.append("Each tool needs one endpoint: health, metrics (metrics_snapshot, metric), threaddump, logfile (recent_errors), "
                + "env (config_property), loggers, flyway or liquibase (migrations), mappings, scheduledtasks, info and sbom (app_info).");
        if (!disabledTools.isEmpty()) {
            sb.append("\nDisabled by configuration: ").append(String.join(", ", disabledTools.stream().sorted().toList())).append('.');
        }
        String out = sb.toString();
        audit.record("*", "list_targets", Map.of(), "ok", out.length(), clock.millis() - start);
        return out;
    }

    public String health(String target) {
        return execute("health", target, Map.of(), this::healthResult);
    }

    public String metricsSnapshot(String target) {
        return execute("metrics_snapshot", target, Map.of(), t -> metricsResult(t, readInFlight(t)));
    }

    public String metric(String target, String name, List<String> tags) {
        List<String> safeTags = tags == null ? List.of() : tags;
        return execute("metric", target, args("name", name, "tags", safeTags), t -> {
            if (name == null || !METRIC_NAME.matcher(name).matches()) {
                throw new InvalidArgumentException("name must be a metric name such as jvm.memory.used");
            }
            for (String tag : safeTags) {
                if (!TAG.matcher(tag).matches()) {
                    throw new InvalidArgumentException("each tag must look like key:value, for example area:heap");
                }
            }
            MetricQuery q = new MetricQuery(name, safeTags);
            ActuatorResponse r = client.get(t, q.path());
            if (!r.found()) {
                ActuatorResponse index = require(t, client.get(t, "/metrics"), "metrics");
                List<String> similar = MetricDetail.similar(index.body(), name, 10);
                String verdict = "Metric " + q.key() + " does not exist on this app"
                        + (safeTags.isEmpty() ? "." : " (or no series matches the tags).");
                return ToolResult.of("metric", t.name(), verdict).sourceBytes(index.bytes())
                        .line(similar.isEmpty() ? "No similar metric names." : "Similar names: " + String.join(", ", similar));
            }
            return MetricDetail.summarize(t.name(), q, r.body(), r.bytes());
        });
    }

    public String threadDumpSummary(String target) {
        return execute("thread_dump_summary", target, Map.of(), this::threadsResult);
    }

    public String recentErrors(String target, Integer minutes, Integer limit) {
        int window = minutes == null ? 60 : minutes;
        int max = limit == null ? 5 : limit;
        return execute("recent_errors", target, args("minutes", window, "limit", max), t -> {
            if (window < 1 || window > 7 * 24 * 60) {
                throw new InvalidArgumentException("minutes must be between 1 and 10080");
            }
            if (max < 1 || max > 20) {
                throw new InvalidArgumentException("limit must be between 1 and 20");
            }
            return errorsResult(t, window, max);
        });
    }

    public String configProperty(String target, String name) {
        return execute("config_property", target, args("name", name), t -> {
            if (name == null || !PROPERTY_NAME.matcher(name).matches()) {
                throw new InvalidArgumentException("name must be a property name such as server.port");
            }
            ActuatorResponse r = client.get(t, "/env/" + name);
            if (!r.found()) {
                ActuatorResponse root = client.get(t, "/env");
                if (!root.found()) {
                    throw new ActuatorException("Target '" + t.name() + "' does not expose /actuator/env. "
                            + "Add 'env' to management.endpoints.web.exposure.include on the app.");
                }
                List<String> names = new ArrayList<>();
                for (JsonNode ps : root.body().path("propertySources")) {
                    ps.path("properties").propertyNames().forEach(names::add);
                }
                List<String> similar = Similar.rank(names, name, 10);
                return ToolResult.of("config_property", t.name(),
                                "Property '" + Text.inline(name, 100) + "' is not set in any property source.")
                        .sourceBytes(root.bytes())
                        .line(similar.isEmpty() ? "No similar property names." : "Similar names that are set: "
                                + String.join(", ", similar.stream().map(n -> Text.inline(n, 100)).toList()));
            }
            return configProperty.summarize(t.name(), name, r.body(), r.bytes());
        });
    }

    public String loggers(String target, List<String> packages) {
        List<String> prefixes = packages == null ? List.of() : packages.stream().map(String::trim).filter(p -> !p.isEmpty()).toList();
        return execute("loggers", target, args("packages", prefixes), t -> {
            ActuatorResponse r = require(t, client.get(t, "/loggers"), "loggers");
            return Loggers.summarize(t.name(), r.body(), prefixes, r.bytes());
        });
    }

    public String migrations(String target) {
        return execute("migrations", target, Map.of(), this::migrationsResult);
    }

    public String httpMappings(String target, String filter) {
        return execute("http_mappings", target, args("filter", filter == null ? "" : filter), t -> {
            ActuatorResponse r = require(t, client.get(t, "/mappings"), "mappings");
            return HttpMappings.summarize(t.name(), r.body(), filter, r.bytes());
        });
    }

    public String scheduledTasks(String target) {
        return execute("scheduled_tasks", target, Map.of(), t -> {
            ActuatorResponse r = require(t, client.get(t, "/scheduledtasks"), "scheduledtasks");
            return ScheduledTasks.summarize(t.name(), r.body(), masker, r.bytes());
        });
    }

    public String appInfo(String target) {
        return execute("app_info", target, Map.of(), t -> {
            ActuatorResponse info = require(t, client.get(t, "/info"), "info");
            JsonNode sbom = null;
            int bytes = info.bytes();
            try {
                ActuatorResponse s = client.get(t, "/sbom/application", "*/*");
                if (s.found() && s.status() == 200) {
                    sbom = s.body();
                    bytes += s.bytes();
                }
            } catch (ActuatorException e) {
                // The SBOM is optional. Its absence is reported in the result.
            }
            return AppInfo.summarize(t.name(), info.body(), sbom, masker, bytes);
        });
    }

    /**
     * The first look in one call: health, vital signs, threads, recent errors, migrations and config
     * overrides, read in parallel and ranked cause before symptom. Each part that cannot run (endpoint
     * not exposed, timeout) is listed as "could not check", never guessed.
     */
    public String triage(String target) {
        return execute("triage", target, Map.of(), t -> {
            // In-flight request metrics first and alone, so Bootscope's own parallel reads do not count as load.
            Map<String, JsonNode> inFlight = readInFlight(t);
            List<String> areas = List.of("health", "metrics", "threads", "errors", "migrations", "config");
            List<CompletableFuture<Triage.Section>> parts = new ArrayList<>();
            for (String area : areas) {
                parts.add(CompletableFuture.supplyAsync(() -> section(area, () -> switch (area) {
                    case "health" -> healthResult(t);
                    case "metrics" -> metricsResult(t, inFlight);
                    case "threads" -> threadsResult(t);
                    case "errors" -> errorsResult(t, TRIAGE_ERROR_MINUTES, 3);
                    case "migrations" -> migrationsResult(t);
                    default -> configOverridesResult(t);
                }), triageExecutor));
            }
            return Triage.combine(t.name(), parts.stream().map(CompletableFuture::join).toList());
        }, Math.max(maxResponseTokens, TRIAGE_MIN_TOKENS));
    }

    private Triage.Section section(String area, java.util.function.Supplier<ToolResult> call) {
        try {
            return Triage.Section.of(area, call.get());
        } catch (ActuatorException | InvalidArgumentException e) {
            return Triage.Section.unavailable(area, firstSentence(masker.scrub(e.getMessage()).text()));
        } catch (RuntimeException e) {
            return Triage.Section.unavailable(area, "read failed: " + rootMessage(e));
        }
    }

    private static String firstSentence(String s) {
        int dot = s.indexOf(". ");
        return dot > 0 ? s.substring(0, dot) : s;
    }

    // --- summaries shared by the tools and by triage ---------------------------------------------

    private ToolResult healthResult(Target t) {
        ActuatorResponse r = require(t, client.get(t, "/health"), "health");
        return health.summarize(t.name(), r.body(), r.bytes());
    }

    private Map<String, JsonNode> readInFlight(Target t) {
        Map<String, JsonNode> values = new HashMap<>();
        AtomicInteger ignored = new AtomicInteger();
        for (MetricQuery q : MetricsSnapshot.IN_FLIGHT) {
            values.putAll(fetch(t, List.of(q), ignored));
        }
        return values;
    }

    private ToolResult metricsResult(Target t, Map<String, JsonNode> inFlight) {
        ActuatorResponse index = require(t, client.get(t, "/metrics"), "metrics");
        AtomicInteger bytes = new AtomicInteger(index.bytes());
        Map<String, JsonNode> values = new HashMap<>(inFlight);
        values.putAll(fetch(t, MetricsSnapshot.PHASE_ONE, bytes));
        values.putAll(fetch(t, List.of(MetricsSnapshot.GC_ALLOCATED_QUERY), bytes));
        values.putAll(fetch(t, MetricsSnapshot.phaseTwo(new MetricValues(values)), bytes));
        // Second sample for recent GC rates. Counters since start hide a problem that began a minute ago.
        sleep(Duration.ofSeconds(MetricsSnapshot.SAMPLE_SECONDS));
        fetch(t, MetricsSnapshot.RATE_SAMPLES, bytes)
                .forEach((key, node) -> values.put(key + "#2", node));
        return MetricsSnapshot.summarize(t.name(), new MetricValues(values), bytes.get());
    }

    private ToolResult threadsResult(Target t) {
        ActuatorResponse r = require(t, client.get(t, "/threaddump"), "threaddump");
        if (!r.body().has("threads")) {
            throw new ActuatorException("Target '" + t.name() + "' returned a thread dump that is not JSON");
        }
        Path saved = dumps.save(t.name(), "threaddump", "json", r.raw());
        return ThreadDumpSummarizer.summarize(t.name(), threadAnalyzer.analyze(r.body()), r.bytes())
                .reference(saved.toString());
    }

    private ToolResult errorsResult(Target t, int window, int max) {
        ActuatorResponse r = client.getText(t, "/logfile", LOG_TAIL_BYTES);
        if (!r.found()) {
            throw new ActuatorException("Target '" + t.name() + "' does not expose /actuator/logfile. "
                    + "The app needs logging.file.name (or logging.file.path) and 'logfile' in management.endpoints.web.exposure.include.");
        }
        boolean partial = r.status() == 206;
        long total = partial ? totalFromContentRange(r) : r.bytes();
        return recentErrors.summarize(t.name(), r.raw(), partial, clock.instant(), Duration.ofMinutes(window), max,
                r.bytes(), total);
    }

    private ToolResult migrationsResult(Target t) {
        ActuatorResponse flyway = client.get(t, "/flyway");
        if (flyway.found()) {
            return Migrations.flyway(t.name(), flyway.body(), flyway.bytes());
        }
        ActuatorResponse liquibase = client.get(t, "/liquibase");
        if (liquibase.found()) {
            return Migrations.liquibase(t.name(), liquibase.body(), liquibase.bytes());
        }
        throw new ActuatorException("Target '" + t.name() + "' exposes neither /actuator/flyway nor /actuator/liquibase. "
                + "Either the app has no migration tool, or the endpoint is not in management.endpoints.web.exposure.include.");
    }

    private ToolResult configOverridesResult(Target t) {
        ActuatorResponse r = require(t, client.get(t, "/env"), "env");
        return ConfigOverrides.summarize(t.name(), r.body(), masker, r.bytes());
    }

    // --- shared pipeline -------------------------------------------------------------------------

    private interface ToolCall {
        ToolResult call(Target target);
    }

    private String execute(String tool, String targetName, Map<String, ?> args, ToolCall call) {
        return execute(tool, targetName, args, call, maxResponseTokens);
    }

    private String execute(String tool, String targetName, Map<String, ?> args, ToolCall call, int budget) {
        long start = clock.millis();
        if (disabledTools.contains(tool)) {
            audit.record(String.valueOf(targetName), tool, args, "disabled", 0, 0);
            return disabled(tool);
        }
        Target target;
        try {
            target = targets.resolve(targetName);
        } catch (TargetRegistry.UnknownTargetException e) {
            audit.record(String.valueOf(targetName), tool, args, "unknown-target", 0, 0);
            return tool + " failed: " + e.getMessage();
        }
        if (!rateLimiter.tryAcquire(tool, target.name())) {
            audit.record(target.name(), tool, args, "rate-limited", 0, 0);
            return tool + " refused: more than " + rateLimiter.limitPerMinute() + " calls per minute for target '"
                    + target.name() + "'. Wait, or use the results you already have.";
        }
        String out;
        String outcome = "ok";
        try {
            ToolResult result = call.call(target);
            int masked = result.scrub(masker);
            if (masked > 0) {
                result.line("(" + masked + " secret-looking value(s) masked by Bootscope)");
            }
            out = result.render(budget);
        } catch (InvalidArgumentException e) {
            outcome = "invalid-argument";
            out = tool + " failed: " + e.getMessage();
        } catch (ActuatorException e) {
            outcome = "target-error";
            out = tool + " failed: " + masker.scrub(e.getMessage()).text()
                    + "\nThis says nothing about the health of the app. Bootscope could not read the data.";
        }
        audit.record(target.name(), tool, args, outcome, out.length(), clock.millis() - start);
        return out;
    }

    private String disabled(String tool) {
        return tool + " is disabled by the Bootscope configuration (tools.disabled).";
    }

    private Map<String, JsonNode> fetch(Target t, List<MetricQuery> queries, AtomicInteger bytes) {
        Map<String, CompletableFuture<ActuatorResponse>> futures = new HashMap<>();
        for (MetricQuery q : queries) {
            futures.put(q.key(), client.getAsync(t, q.path()));
        }
        Map<String, JsonNode> out = new HashMap<>();
        futures.forEach((key, f) -> {
            try {
                ActuatorResponse r = f.join();
                if (r.found() && r.status() == 200) {
                    out.put(key, r.body());
                    bytes.addAndGet(r.bytes());
                }
            } catch (RuntimeException e) {
                // One metric that fails must not hide the others. It is reported as "not exposed".
            }
        });
        return out;
    }

    private static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static ActuatorResponse require(Target t, ActuatorResponse r, String endpoint) {
        if (!r.found()) {
            throw new ActuatorException("Target '" + t.name() + "' does not expose /actuator/" + endpoint
                    + ". Add it to management.endpoints.web.exposure.include on the app.");
        }
        return r;
    }

    private static long totalFromContentRange(ActuatorResponse r) {
        return r.contentRangeTotal() > 0 ? r.contentRangeTotal() : r.bytes();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur && !(cur instanceof ActuatorException)) {
            cur = cur.getCause();
        }
        return Text.inline(cur.getMessage(), 160);
    }

    /** An argument from the agent failed validation. Nothing was sent to the target. */
    static final class InvalidArgumentException extends RuntimeException {
        InvalidArgumentException(String message) {
            super(message);
        }
    }
}
