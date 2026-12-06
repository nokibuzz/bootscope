package io.github.nokibuzz.bootscope.core.health;

import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/** Turns {@code /actuator/health} into a verdict plus the failing components and their details. */
public final class HealthSummarizer {

    private static final int MAX_DETAIL_CHARS = 160;

    private final Masker masker;

    public HealthSummarizer(Masker masker) {
        this.masker = masker;
    }

    public ToolResult summarize(String target, JsonNode health, int sourceBytes) {
        String status = health.path("status").asString("UNKNOWN");
        List<Component> all = new ArrayList<>();
        flatten("", health.path("components"), all);

        List<Component> failing = all.stream().filter(c -> !"UP".equals(c.status)).toList();
        List<String> upNames = all.stream()
                .filter(c -> "UP".equals(c.status) && !c.hasChildren)
                .map(c -> c.path)
                .toList();

        String verdict;
        if (all.isEmpty()) {
            verdict = "Status " + status + ". Component details are hidden"
                    + " (set management.endpoint.health.show-components=always or show-details=always on the app).";
        } else if (failing.isEmpty()) {
            verdict = "Status " + status + ": all " + upNames.size() + " components are UP.";
        } else {
            List<String> leafFailing = failing.stream().filter(c -> !c.hasChildren).map(c -> c.path + " " + c.status).toList();
            verdict = "Status " + status + ": " + leafFailing.size() + " component(s) not UP: "
                    + String.join(", ", leafFailing) + ".";
        }

        ToolResult result = ToolResult.of("health", target, verdict).sourceBytes(sourceBytes);
        for (Component c : failing) {
            if (c.hasChildren) {
                continue;
            }
            result.line(c.path + ": " + c.status + (c.details.isEmpty() ? "" : " | " + c.details));
        }
        if (!upNames.isEmpty()) {
            result.line("UP: " + String.join(", ", upNames));
        }
        return result;
    }

    private void flatten(String prefix, JsonNode components, List<Component> out) {
        if (components == null || !components.isObject()) {
            return;
        }
        for (Map.Entry<String, JsonNode> e : components.properties()) {
            String path = prefix.isEmpty() ? e.getKey() : prefix + "/" + e.getKey();
            JsonNode node = e.getValue();
            boolean hasChildren = node.has("components");
            out.add(new Component(Text.inline(path, 60), node.path("status").asString("UNKNOWN"),
                    details(node.path("details")), hasChildren));
            flatten(path, node.path("components"), out);
        }
    }

    private String details(JsonNode details) {
        if (details == null || !details.isObject() || details.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : details.properties()) {
            JsonNode v = e.getValue();
            String value = v.isValueNode() ? v.asString() : v.toString();
            parts.add(e.getKey() + "=" + masker.mask(e.getKey(), value));
        }
        return Text.inline(String.join(", ", parts), MAX_DETAIL_CHARS);
    }

    private record Component(String path, String status, String details, boolean hasChildren) {
    }
}
