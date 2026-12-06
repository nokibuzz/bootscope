package io.github.nokibuzz.bootscope.core.inspect;

import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/** Scheduled jobs, their triggers and, where Spring records it, the last run and its outcome. */
public final class ScheduledTasks {

    private ScheduledTasks() {
    }

    public static ToolResult summarize(String target, JsonNode body, Masker masker, int bytes) {
        List<String> lines = new ArrayList<>();
        int failing = 0;
        int total = 0;
        for (String kind : List.of("cron", "fixedDelay", "fixedRate", "custom")) {
            for (JsonNode t : body.path(kind)) {
                total++;
                String runnable = shortTarget(t.path("runnable").path("target").asString("?"));
                String trigger = switch (kind) {
                    case "cron" -> "cron " + t.path("expression").asString("?");
                    case "fixedDelay" -> "fixed delay " + t.path("interval").asString("?") + " ms";
                    case "fixedRate" -> "fixed rate " + t.path("interval").asString("?") + " ms";
                    default -> Text.inline(t.path("trigger").asString("custom trigger"), 80);
                };
                StringBuilder line = new StringBuilder(Text.inline(runnable, 100)).append(": ").append(trigger);
                JsonNode last = t.path("lastExecution");
                if (!last.isMissingNode() && !last.isNull()) {
                    String status = last.path("status").asString("?");
                    line.append(", last run ").append(status).append(" at ").append(last.path("time").asString("?"));
                    if (status.equals("ERROR")) {
                        failing++;
                        JsonNode ex = last.path("exception");
                        String msg = ex.path("type").asString("") + ": " + ex.path("message").asString("");
                        line.append(" (").append(Text.inline(masker.scrub(msg).text(), 160)).append(")");
                    }
                }
                JsonNode next = t.path("nextExecution");
                if (!next.isMissingNode() && !next.isNull()) {
                    line.append(", next ").append(next.path("time").asString("?"));
                }
                lines.add(line.toString());
            }
        }
        String verdict = total == 0 ? "No scheduled tasks."
                : failing > 0 ? failing + " of " + total + " scheduled task(s) failed on their last run."
                : total + " scheduled task(s). None failed on its last recorded run.";
        return ToolResult.of("scheduled_tasks", target, verdict).sourceBytes(bytes).lines(lines);
    }

    private static String shortTarget(String target) {
        int lastDot = target.lastIndexOf('.');
        int prevDot = lastDot > 0 ? target.lastIndexOf('.', lastDot - 1) : -1;
        return prevDot >= 0 ? target.substring(prevDot + 1) : target;
    }
}
