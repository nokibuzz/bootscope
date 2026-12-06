package io.github.nokibuzz.bootscope.core.inspect;

import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tools.jackson.databind.JsonNode;

/** Request mappings that match a filter on path, HTTP method or controller name. */
public final class HttpMappings {

    private static final int MAX = 20;

    private HttpMappings() {
    }

    public static ToolResult summarize(String target, JsonNode body, String filter, int bytes) {
        String f = filter == null ? "" : filter.toLowerCase(Locale.ROOT).trim();
        List<String> matches = new ArrayList<>();
        int total = 0;
        for (JsonNode ctx : body.path("contexts")) {
            for (JsonNode servlet : ctx.path("mappings").path("dispatcherServlets")) {
                for (JsonNode m : servlet) {
                    JsonNode cond = m.path("details").path("requestMappingConditions");
                    JsonNode handler = m.path("details").path("handlerMethod");
                    if (cond.isMissingNode() || handler.isMissingNode()) {
                        continue; // resource handlers and other non-controller mappings
                    }
                    total++;
                    List<String> methods = new ArrayList<>();
                    cond.path("methods").forEach(x -> methods.add(x.asString()));
                    List<String> patterns = new ArrayList<>();
                    cond.path("patterns").forEach(x -> patterns.add(x.asString()));
                    String cls = handler.path("className").asString("");
                    String shortCls = cls.substring(cls.lastIndexOf('.') + 1);
                    String line = (methods.isEmpty() ? "ANY" : String.join("|", methods)) + " "
                            + String.join(", ", patterns) + " -> " + shortCls + "." + handler.path("name").asString("?");
                    if (f.isEmpty() || line.toLowerCase(Locale.ROOT).contains(f) || cls.toLowerCase(Locale.ROOT).contains(f)) {
                        matches.add(Text.inline(line, 200));
                    }
                }
            }
        }
        String verdict = f.isEmpty()
                ? total + " controller mapping(s)."
                : matches.size() + " of " + total + " controller mapping(s) match '" + Text.inline(filter, 60) + "'.";
        ToolResult r = ToolResult.of("http_mappings", target, verdict).sourceBytes(bytes);
        matches.stream().sorted().limit(MAX).forEach(r::line);
        if (matches.size() > MAX) {
            r.line("… " + (matches.size() - MAX) + " more. Use a narrower filter.");
        }
        return r;
    }
}
