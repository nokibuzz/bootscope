package io.github.nokibuzz.bootscope.core.inspect;

import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;

/** Flyway or Liquibase state: counts by state, latest applied, and every migration that is not applied. */
public final class Migrations {

    private Migrations() {
    }

    public static ToolResult flyway(String target, JsonNode body, int bytes) {
        Map<String, Integer> byState = new TreeMap<>();
        List<String> problems = new ArrayList<>();
        String latest = null;
        int beans = 0;
        for (JsonNode ctx : body.path("contexts")) {
            for (Map.Entry<String, JsonNode> bean : ctx.path("flywayBeans").properties()) {
                beans++;
                for (JsonNode m : bean.getValue().path("migrations")) {
                    String state = m.path("state").asString("UNKNOWN");
                    byState.merge(state, 1, Integer::sum);
                    String label = "V" + m.path("version").asString("?") + " " + Text.inline(m.path("description").asString(""), 60)
                            + " (" + Text.inline(m.path("script").asString(""), 80) + ")";
                    if (state.equals("SUCCESS") || state.equals("BASELINE")) {
                        latest = label + ", installed " + m.path("installedOn").asString("?");
                    } else {
                        problems.add(state + ": " + label);
                    }
                }
            }
        }
        return render(target, "Flyway", beans, byState, problems, latest, bytes);
    }

    public static ToolResult liquibase(String target, JsonNode body, int bytes) {
        Map<String, Integer> byState = new TreeMap<>();
        List<String> problems = new ArrayList<>();
        String latest = null;
        int beans = 0;
        for (JsonNode ctx : body.path("contexts")) {
            for (Map.Entry<String, JsonNode> bean : ctx.path("liquibaseBeans").properties()) {
                beans++;
                for (JsonNode c : bean.getValue().path("changeSets")) {
                    String state = c.path("execType").asString("UNKNOWN");
                    byState.merge(state, 1, Integer::sum);
                    String label = Text.inline(c.path("id").asString("?"), 60) + " by " + Text.inline(c.path("author").asString("?"), 40)
                            + " (" + Text.inline(c.path("changeLog").asString(""), 80) + ")";
                    if (state.equals("EXECUTED") || state.equals("RERAN") || state.equals("MARK_RAN")) {
                        latest = label + ", executed " + c.path("dateExecuted").asString("?");
                    } else {
                        problems.add(state + ": " + label);
                    }
                }
            }
        }
        // Liquibase lists only executed change sets. Pending ones are not visible through Actuator.
        ToolResult r = render(target, "Liquibase", beans, byState, problems, latest, bytes);
        r.line("Note: the Liquibase endpoint lists executed change sets only. It cannot show pending ones.");
        return r;
    }

    private static ToolResult render(String target, String tool, int beans, Map<String, Integer> byState,
                                     List<String> problems, String latest, int bytes) {
        int total = byState.values().stream().mapToInt(Integer::intValue).sum();
        String verdict;
        if (beans == 0) {
            verdict = tool + " endpoint answered, but it lists no " + tool + " beans.";
        } else if (problems.isEmpty()) {
            verdict = "All " + total + " " + tool + " migrations are applied.";
        } else {
            verdict = problems.size() + " of " + total + " " + tool + " migrations are not applied: "
                    + String.join(", ", problems.stream().map(p -> p.substring(0, p.indexOf(':'))).distinct().toList()) + ".";
        }
        ToolResult r = ToolResult.of("migrations", target, verdict).sourceBytes(bytes);
        if (!byState.isEmpty()) {
            r.line("By state: " + byState.entrySet().stream().map(e -> e.getKey() + " " + e.getValue()).toList());
        }
        problems.forEach(r::line);
        if (latest != null) {
            r.line("Latest applied: " + latest);
        }
        return r;
    }
}
