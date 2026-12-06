package io.github.nokibuzz.bootscope.core.metrics;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import tools.jackson.databind.JsonNode;

/** Read access to the fetched metric responses, keyed by {@link MetricQuery#key()}. */
public final class MetricValues {

    private final Map<String, JsonNode> byKey;

    public MetricValues(Map<String, JsonNode> byKey) {
        this.byKey = byKey;
    }

    public boolean has(MetricQuery q) {
        return byKey.containsKey(q.key());
    }

    public OptionalDouble stat(MetricQuery q, String statistic) {
        JsonNode node = byKey.get(q.key());
        if (node == null) {
            return OptionalDouble.empty();
        }
        for (JsonNode m : node.path("measurements")) {
            if (statistic.equals(m.path("statistic").asString())) {
                double v = m.path("value").asDouble(Double.NaN);
                return Double.isNaN(v) ? OptionalDouble.empty() : OptionalDouble.of(v);
            }
        }
        return OptionalDouble.empty();
    }

    public OptionalDouble value(MetricQuery q) {
        return stat(q, "VALUE");
    }

    /** Values of an available tag, for example the {@code name} tag of {@code executor.active}. */
    public List<String> tagValues(MetricQuery q, String tag) {
        JsonNode node = byKey.get(q.key());
        List<String> out = new ArrayList<>();
        if (node == null) {
            return out;
        }
        for (JsonNode t : node.path("availableTags")) {
            if (tag.equals(t.path("tag").asString())) {
                for (JsonNode v : t.path("values")) {
                    out.add(v.asString());
                }
            }
        }
        return out;
    }
}
