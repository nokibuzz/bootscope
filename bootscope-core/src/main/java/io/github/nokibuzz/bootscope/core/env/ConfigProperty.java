package io.github.nokibuzz.bootscope.core.env;

import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * Explains where a property's value comes from: the winning property source and every lower source
 * that it shadows. That answers "why is this value not what is in application.properties?".
 */
public final class ConfigProperty {

    private final Masker masker;

    public ConfigProperty(Masker masker) {
        this.masker = masker;
    }

    public ToolResult summarize(String target, String name, JsonNode env, int bytes) {
        boolean secretName = masker.isSecretKey(name);
        JsonNode winner = env.path("property");
        List<String> sources = new ArrayList<>();
        List<String> lines = new ArrayList<>();
        boolean hidden = false;
        for (JsonNode ps : env.path("propertySources")) {
            JsonNode p = ps.path("property");
            if (p.isMissingNode() || p.isNull()) {
                continue;
            }
            String value = value(name, p.path("value"));
            hidden |= Masker.MASK.equals(p.path("value").asString(""));
            String origin = p.path("origin").asString("");
            sources.add(Text.inline(ps.path("name").asString("?"), 100));
            lines.add((sources.size() == 1 ? "WINS   " : "shadowed ") + Text.inline(ps.path("name").asString("?"), 180)
                    + " = " + value + (origin.isEmpty() ? "" : " (origin: " + Text.inline(origin, 120) + ")"));
        }
        String verdict;
        if (winner.isMissingNode() || winner.isNull() || sources.isEmpty()) {
            verdict = "Property '" + Text.inline(name, 100) + "' is not set in any property source.";
        } else {
            String value = value(name, winner.path("value"));
            verdict = Text.inline(name, 100) + " = " + value + " from '" + Text.inline(winner.path("source").asString("?"), 180)
                    + "'" + (sources.size() > 1 ? ". It shadows " + (sources.size() - 1) + " other source(s)." : ".");
        }
        ToolResult r = ToolResult.of("config_property", target, verdict).sourceBytes(bytes).lines(lines);
        JsonNode profiles = env.path("activeProfiles");
        if (profiles.isArray()) {
            List<String> names = new ArrayList<>();
            profiles.forEach(p -> names.add(Text.inline(p.asString(), 40)));
            r.line("Active profiles: " + (names.isEmpty() ? "(none)" : String.join(", ", names)));
        }
        if (secretName) {
            r.line("The name looks secret, so Bootscope masked every value.");
        } else if (hidden) {
            r.line("The app hides values (management.endpoint.env.show-values). Sources and order are still accurate.");
        }
        return r;
    }

    private String value(String name, JsonNode v) {
        if (v.isMissingNode() || v.isNull()) {
            return "(null)";
        }
        return "\"" + Text.inline(masker.mask(name, v.asString()), 160) + "\"";
    }
}
