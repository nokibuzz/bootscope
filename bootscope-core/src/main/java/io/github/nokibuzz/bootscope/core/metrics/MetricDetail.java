package io.github.nokibuzz.bootscope.core.metrics;

import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/** One metric for drill-down: measurements, unit and the tags you can filter by. */
public final class MetricDetail {

    private static final int MAX_TAG_VALUES = 12;

    private MetricDetail() {
    }

    public static ToolResult summarize(String target, MetricQuery q, JsonNode m, int bytes) {
        List<String> stats = new ArrayList<>();
        for (JsonNode s : m.path("measurements")) {
            stats.add(s.path("statistic").asString("?") + "=" + Text.num(s.path("value").asDouble(Double.NaN)));
        }
        String unit = m.path("baseUnit").asString("");
        String verdict = q.key() + ": " + (stats.isEmpty() ? "no measurements" : String.join(", ", stats))
                + (unit.isEmpty() ? "" : " (" + unit + ")");
        ToolResult r = ToolResult.of("metric", target, Text.inline(verdict, 300)).sourceBytes(bytes);
        String description = m.path("description").asString("");
        if (!description.isEmpty()) {
            r.line("Description: " + Text.inline(description, 200));
        }
        for (JsonNode t : m.path("availableTags")) {
            List<String> values = new ArrayList<>();
            for (JsonNode v : t.path("values")) {
                values.add(Text.inline(v.asString(), 60));
            }
            String shown = String.join(", ", values.subList(0, Math.min(values.size(), MAX_TAG_VALUES)));
            r.line("Tag " + Text.inline(t.path("tag").asString(), 40) + ": " + shown
                    + (values.size() > MAX_TAG_VALUES ? " … (" + values.size() + " values)" : ""));
        }
        if (m.path("availableTags").isEmpty()) {
            r.line("No further tags to filter by.");
        } else {
            r.line("Filter with tags=[\"key:value\"] to drill down.");
        }
        return r;
    }

    /** Metric names similar to one that does not exist, closest first. */
    public static List<String> similar(JsonNode index, String name, int limit) {
        List<String> names = new ArrayList<>();
        index.path("names").forEach(n -> names.add(n.asString()));
        return io.github.nokibuzz.bootscope.core.output.Similar.rank(names, name, limit);
    }
}
