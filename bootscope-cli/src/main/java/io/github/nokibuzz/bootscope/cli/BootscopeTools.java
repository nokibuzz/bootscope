package io.github.nokibuzz.bootscope.cli;

import io.github.nokibuzz.bootscope.core.BootscopeService;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpTool.McpAnnotations;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

/**
 * MCP tool definitions. Descriptions are written for the model: what the tool shows, when to use it
 * and what it does not show. All tools are read-only.
 */
@Component
public class BootscopeTools {

    private static final String TARGET_DESC =
            "Target name from list_targets. May be omitted when exactly one target is configured.";

    private final BootscopeService service;

    public BootscopeTools(BootscopeService service) {
        this.service = service;
    }

    @McpTool(name = "list_targets",
            description = "List the Spring Boot apps Bootscope can inspect, whether each is reachable, "
                    + "and which Actuator endpoints it exposes. Call this first if you do not know the target name.",
            annotations = @McpAnnotations(title = "List targets", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String listTargets() {
        return service.listTargets();
    }

    @McpTool(name = "health",
            description = "Summarize /actuator/health: overall status, the components that are not UP with "
                    + "their details (secrets masked), and a one-line verdict. Use it as the first diagnostic step.",
            annotations = @McpAnnotations(title = "Health", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String health(@McpToolParam(description = TARGET_DESC, required = false) String target) {
        return service.health(target);
    }

    @McpTool(name = "metrics_snapshot",
            description = "Vital signs from /actuator/metrics, each marked ok or SUSPICIOUS: heap, GC, CPU, "
                    + "thread states, HTTP latency and 5xx rate, in-flight requests, executor pools, Hikari DB pool "
                    + "and Kafka consumer lag. Lists the metrics the app does not expose.",
            annotations = @McpAnnotations(title = "Metrics snapshot", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = true, openWorldHint = false))
    public String metricsSnapshot(@McpToolParam(description = TARGET_DESC, required = false) String target) {
        return service.metricsSnapshot(target);
    }

    @McpTool(name = "thread_dump_summary",
            description = "Take a thread dump via /actuator/threaddump and summarize it: thread counts by state, "
                    + "deadlock cycles with the locks and code locations, saturated thread pools, lock contention "
                    + "and repeated stacks of busy threads. The full dump is saved to a local file whose path is returned. "
                    + "Use it when requests hang, latency spikes or threads look BLOCKED.",
            annotations = @McpAnnotations(title = "Thread dump summary", readOnlyHint = true, destructiveHint = false,
                    idempotentHint = false, openWorldHint = false))
    public String threadDumpSummary(@McpToolParam(description = TARGET_DESC, required = false) String target) {
        return service.threadDumpSummary(target);
    }
}
