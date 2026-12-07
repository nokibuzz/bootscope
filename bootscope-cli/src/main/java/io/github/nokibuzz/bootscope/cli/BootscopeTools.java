package io.github.nokibuzz.bootscope.cli;

import io.github.nokibuzz.bootscope.core.BootscopeService;
import java.util.List;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * MCP tool definitions. The model reads these descriptions without a human to resolve ambiguity, so
 * they follow Simplified Technical English rules: short sentences, active voice, one meaning per word.
 * Every tool is read-only.
 */
@Component
public class BootscopeTools {

    private static final String TARGET =
            "Name of the target from list_targets. You can omit it when only one target exists.";

    private final BootscopeService service;

    public BootscopeTools(BootscopeService service) {
        this.service = service;
    }

    @McpTool(name = "triage",
            description = "Start every diagnosis with this tool. In one call, it reads health, vital signs, threads, "
                    + "recent errors, database migrations and config overrides, and ranks the findings cause before symptom. "
                    + "It also lists what looks normal and what it could not check. "
                    + "Use the other tools only to confirm a finding or to get more detail.",
            annotations = @McpAnnotations(title = "Triage", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public String triage(@McpToolParam(description = TARGET, required = false) String target) {
        return service.triage(target);
    }

    @McpTool(name = "list_targets",
            description = "Show the Spring Boot apps that Bootscope can read. For each app, show if it is reachable "
                    + "and which Actuator endpoints it exposes. You need this tool only when several targets exist.",
            annotations = @McpAnnotations(title = "List targets", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String listTargets() {
        return service.listTargets();
    }

    @McpTool(name = "health",
            description = "Show the health status of the app. List each component that is not UP, with its details. "
                    + "Bootscope masks secret values.",
            annotations = @McpAnnotations(title = "Health", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String health(@McpToolParam(description = TARGET, required = false) String target) {
        return service.health(target);
    }

    @McpTool(name = "metrics_snapshot",
            description = "Show the vital signs of the app. Bootscope marks each line ok or SUSPICIOUS. "
                    + "The signs are heap, GC, CPU, thread states, HTTP latency and 5xx rate, in-flight requests, "
                    + "executor pools, the Hikari database pool and Kafka consumer lag. "
                    + "The last line names the metrics that the app does not expose.",
            annotations = @McpAnnotations(title = "Metrics snapshot", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String metricsSnapshot(@McpToolParam(description = TARGET, required = false) String target) {
        return service.metricsSnapshot(target);
    }

    @McpTool(name = "metric",
            description = "Show one metric with its measurements and the tags you can filter by. "
                    + "Use this tool to examine a value from metrics_snapshot in more detail. "
                    + "If the metric does not exist, the tool shows similar metric names.",
            annotations = @McpAnnotations(title = "Metric", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String metric(
            @McpToolParam(description = TARGET, required = false) String target,
            @McpToolParam(description = "Metric name, for example jvm.memory.used or http.server.requests.") String name,
            @McpToolParam(description = "Tag filters in the form key:value, for example [\"area:heap\"] or [\"uri:/api/checkout\"].",
                    required = false) List<String> tags) {
        return service.metric(target, name, tags);
    }

    @McpTool(name = "thread_dump_summary",
            description = "Take a thread dump and summarize it. The summary shows thread counts by state, deadlocks with "
                    + "their locks and code lines, full thread pools, lock contention and repeated stacks. "
                    + "Bootscope saves the full dump to a local file and returns the path. "
                    + "Use this tool when requests hang, latency is high or threads are BLOCKED.",
            annotations = @McpAnnotations(title = "Thread dump summary", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public String threadDumpSummary(@McpToolParam(description = TARGET, required = false) String target) {
        return service.threadDumpSummary(target);
    }

    @McpTool(name = "recent_errors",
            description = "Read the end of the app log file and group the ERROR and WARN events by signature. "
                    + "For each group, show the count, the first and last time, one sample and the root cause. "
                    + "Bootscope masks secret values in the samples. The app must expose the logfile endpoint.",
            annotations = @McpAnnotations(title = "Recent errors", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public String recentErrors(
            @McpToolParam(description = TARGET, required = false) String target,
            @McpToolParam(description = "Time window in minutes. The default is 60.", required = false) Integer minutes,
            @McpToolParam(description = "Maximum number of groups to show, from 1 to 20. The default is 5.",
                    required = false) Integer limit) {
        return service.recentErrors(target, minutes, limit);
    }

    @McpTool(name = "config_property",
            description = "Show the value of one configuration property and the property source that sets it. "
                    + "Also show the other sources that set the same property but lose. "
                    + "Use this tool when a value is different from the value you expect. "
                    + "Bootscope masks values of secret properties.",
            annotations = @McpAnnotations(title = "Config property", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String configProperty(
            @McpToolParam(description = TARGET, required = false) String target,
            @McpToolParam(description = "Property name, for example server.port or spring.datasource.hikari.maximum-pool-size.")
            String name) {
        return service.configProperty(target, name);
    }

    @McpTool(name = "loggers",
            description = "Show the log levels of the app. Without packages, show ROOT and each logger that has an explicit level. "
                    + "With packages, show the loggers in these packages.",
            annotations = @McpAnnotations(title = "Loggers", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String loggers(
            @McpToolParam(description = TARGET, required = false) String target,
            @McpToolParam(description = "Package or logger names, for example [\"com.example.orders\", \"org.hibernate.SQL\"].",
                    required = false) List<String> packages) {
        return service.loggers(target, packages);
    }

    @McpTool(name = "migrations",
            description = "Show the state of the database migrations from Flyway or Liquibase. "
                    + "List each migration that is pending, failed or out of order, and the latest applied migration.",
            annotations = @McpAnnotations(title = "Migrations", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String migrations(@McpToolParam(description = TARGET, required = false) String target) {
        return service.migrations(target);
    }

    @McpTool(name = "http_mappings",
            description = "List the HTTP endpoints of the app with their methods and controller methods. "
                    + "The filter selects endpoints by path, HTTP method or controller name.",
            annotations = @McpAnnotations(title = "HTTP mappings", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String httpMappings(
            @McpToolParam(description = TARGET, required = false) String target,
            @McpToolParam(description = "Text to find in the path, method or controller, for example /api/orders or OrderController.",
                    required = false) String filter) {
        return service.httpMappings(target, filter);
    }

    @McpTool(name = "scheduled_tasks",
            description = "List the scheduled jobs of the app with their triggers. "
                    + "When Spring records it, show the time and the result of the last run.",
            annotations = @McpAnnotations(title = "Scheduled tasks", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String scheduledTasks(@McpToolParam(description = TARGET, required = false) String target) {
        return service.scheduledTasks(target);
    }

    @McpTool(name = "app_info",
            description = "Show the version, build time, git commit, Java runtime and the versions of key dependencies. "
                    + "Use this tool to find out which code and libraries the running app uses.",
            annotations = @McpAnnotations(title = "App info", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String appInfo(@McpToolParam(description = TARGET, required = false) String target) {
        return service.appInfo(target);
    }
}
