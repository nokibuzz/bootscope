package io.github.nokibuzz.bootscope.core;

import io.github.nokibuzz.bootscope.core.actuator.ActuatorClient;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorException;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorResponse;
import io.github.nokibuzz.bootscope.core.health.HealthSummarizer;
import io.github.nokibuzz.bootscope.core.metrics.MetricQuery;
import io.github.nokibuzz.bootscope.core.metrics.MetricValues;
import io.github.nokibuzz.bootscope.core.metrics.MetricsSnapshot;
import io.github.nokibuzz.bootscope.core.output.DumpStore;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import io.github.nokibuzz.bootscope.core.target.Target;
import io.github.nokibuzz.bootscope.core.target.TargetRegistry;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalyzer;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpSummarizer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import tools.jackson.databind.JsonNode;

/**
 * Transport-free entry point for every Bootscope tool. Each method returns rendered text that fits
 * the response budget. Errors become short, honest messages instead of exceptions, so the agent can
 * tell "the app is unreachable" from "the app is unhealthy".
 */
public final class BootscopeService {

    private final TargetRegistry targets;
    private final ActuatorClient client;
    private final DumpStore dumps;
    private final int maxResponseTokens;
    private final HealthSummarizer health;
    private final ThreadDumpAnalyzer threadAnalyzer = new ThreadDumpAnalyzer();

    public BootscopeService(TargetRegistry targets, ActuatorClient client, DumpStore dumps, Masker masker,
                            int maxResponseTokens) {
        this.targets = targets;
        this.client = client;
        this.dumps = dumps;
        this.maxResponseTokens = maxResponseTokens;
        this.health = new HealthSummarizer(masker);
    }

    public String listTargets() {
        List<Target> all = targets.all();
        if (all.isEmpty()) {
            return "No targets are configured. Start Bootscope with --target <actuator-url>.";
        }
        List<CompletableFuture<String>> rows = new ArrayList<>();
        for (Target t : all) {
            rows.add(client.getAsync(t, "").handle((resp, err) -> {
                String head = "- " + t.name() + " (" + t.environment() + ") " + t.actuatorUrl() + ": ";
                if (err != null) {
                    return head + "UNREACHABLE (" + rootMessage(err) + ")";
                }
                if (!resp.found()) {
                    return head + "reachable, but " + t.actuatorUrl() + " returned 404 (check the Actuator base path)";
                }
                List<String> endpoints = new ArrayList<>();
                resp.body().path("_links").propertyNames().forEach(n -> {
                    if (!n.equals("self") && !n.contains("-")) {
                        endpoints.add(Text.inline(n, 40));
                    }
                });
                return head + "reachable; exposed endpoints: " + String.join(", ", endpoints.stream().distinct().sorted().toList());
            }));
        }
        StringBuilder sb = new StringBuilder("Targets:\n");
        rows.forEach(f -> sb.append(f.join()).append('\n'));
        sb.append("Tools need these endpoints: health -> health; metrics_snapshot -> metrics; thread_dump_summary -> threaddump.");
        return sb.toString();
    }

    public String health(String targetName) {
        return run(targetName, "health", t -> {
            ActuatorResponse r = client.get(t, "/health");
            requireFound(t, r, "health");
            return health.summarize(t.name(), r.body(), r.bytes());
        });
    }

    public String metricsSnapshot(String targetName) {
        return run(targetName, "metrics_snapshot", t -> {
            ActuatorResponse index = client.get(t, "/metrics");
            requireFound(t, index, "metrics");
            AtomicInteger bytes = new AtomicInteger(index.bytes());
            Map<String, JsonNode> values = new HashMap<>();
            for (MetricQuery q : MetricsSnapshot.IN_FLIGHT) {
                values.putAll(fetch(t, List.of(q), bytes));
            }
            values.putAll(fetch(t, MetricsSnapshot.PHASE_ONE, bytes));
            values.putAll(fetch(t, MetricsSnapshot.phaseTwo(new MetricValues(values)), bytes));
            return MetricsSnapshot.summarize(t.name(), new MetricValues(values), bytes.get());
        });
    }

    public String threadDumpSummary(String targetName) {
        return run(targetName, "thread_dump_summary", t -> {
            ActuatorResponse r = client.get(t, "/threaddump");
            requireFound(t, r, "threaddump");
            if (!r.body().has("threads")) {
                throw new ActuatorException("Target '" + t.name() + "' returned a thread dump that is not JSON");
            }
            Path saved = dumps.save(t.name(), "threaddump", "json", r.raw());
            return ThreadDumpSummarizer.summarize(t.name(), threadAnalyzer.analyze(r.body()), r.bytes())
                    .reference(saved.toString());
        });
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
                // One metric failing must not hide the others; it is reported as "not exposed".
            }
        });
        return out;
    }

    private interface ToolCall {
        ToolResult call(Target target);
    }

    private String run(String targetName, String tool, ToolCall call) {
        Target target;
        try {
            target = targets.resolve(targetName);
        } catch (TargetRegistry.UnknownTargetException e) {
            return tool + " failed: " + e.getMessage();
        }
        try {
            return call.call(target).render(maxResponseTokens);
        } catch (ActuatorException e) {
            return tool + " failed: " + e.getMessage()
                    + "\nThis says nothing about the app's health; only that Bootscope could not read the data.";
        }
    }

    private static void requireFound(Target t, ActuatorResponse r, String endpoint) {
        if (!r.found()) {
            throw new ActuatorException("Target '" + t.name() + "' does not expose /actuator/" + endpoint
                    + ". Add it to management.endpoints.web.exposure.include on the app.");
        }
    }

    private static String rootMessage(Throwable e) {
        Throwable cur = e;
        while (cur.getCause() != null && cur.getCause() != cur) {
            if (cur instanceof ActuatorException) {
                break;
            }
            cur = cur.getCause();
        }
        return Text.inline(cur.getMessage(), 160);
    }
}
