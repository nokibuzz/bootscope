package io.github.nokibuzz.bootscope.core.inspect;

import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Effective log levels. Without a filter it shows ROOT and every logger with an explicit level. */
public final class Loggers {

    private static final int MAX = 25;

    private Loggers() {
    }

    public static ToolResult summarize(String target, JsonNode body, List<String> prefixes, int bytes) {
        JsonNode loggers = body.path("loggers");
        List<String> lines = new ArrayList<>();
        int matched = 0;
        for (Map.Entry<String, JsonNode> e : loggers.properties()) {
            String name = e.getKey();
            JsonNode l = e.getValue();
            String configured = l.path("configuredLevel").isNull() ? null : l.path("configuredLevel").asString(null);
            String effective = l.path("effectiveLevel").asString("?");
            boolean include = prefixes.isEmpty()
                    ? name.equals("ROOT") || configured != null
                    : prefixes.stream().anyMatch(p -> name.equals(p) || name.startsWith(p + ".") || name.equals("ROOT"));
            if (!include) {
                continue;
            }
            matched++;
            if (lines.size() < MAX) {
                lines.add(Text.inline(name, 100) + ": " + effective
                        + (configured == null ? " (inherited)" : configured.equals(effective) ? " (set explicitly)" : " (configured " + configured + ")"));
            }
        }
        String verdict = prefixes.isEmpty()
                ? matched + " logger(s) with an explicit level, plus ROOT."
                : matched + " logger(s) match " + String.join(", ", prefixes) + " (ROOT included).";
        ToolResult r = ToolResult.of("loggers", target, verdict).sourceBytes(bytes).lines(lines);
        if (matched > MAX) {
            r.line("… " + (matched - MAX) + " more. Pass narrower packages.");
        }
        if (!prefixes.isEmpty() && matched <= 1) {
            r.line("No logger matched the packages exactly. A package without its own logger inherits from its parent.");
        }
        return r;
    }
}
