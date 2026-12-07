package io.github.nokibuzz.bootscope.core.env;

import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.Text;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * Finds configuration that differs from what is packaged with the app. "It works in the repo, but not in
 * production" often means that an environment variable, a command-line argument or an external file
 * replaced a value from application.properties. This class reads the whole {@code /actuator/env} once
 * and reports:
 * <ul>
 *   <li>values that win over a different value in packaged config (a classpath config resource),</li>
 *   <li>property sources from outside the app jar (external files, command line, config servers),</li>
 *   <li>the active profiles.</li>
 * </ul>
 * Keys are compared with Spring's relaxed binding in mind: {@code SHOP_CHECKOUT_TIMEOUTMS} matches
 * {@code shop.checkout.timeout-ms}.
 */
public final class ConfigOverrides {

    /** Property sources that every Spring Boot app has. They are not "outside the app jar" in a useful sense. */
    private static final Set<String> STANDARD = Set.of("server.ports", "servletContextInitParams",
            "servletConfigInitParams", "systemProperties", "systemEnvironment", "random", "applicationInfo",
            "Management Server", "springCloudClientHostInfo", "configurationProperties", "defaultProperties",
            "Inlined Test Properties");
    static final int MAX_LINES = 6;

    private ConfigOverrides() {
    }

    record Source(String name, Map<String, String> values) {
        boolean packaged() {
            return name.startsWith("Config resource 'class path resource") || name.startsWith("applicationConfig: [classpath:");
        }

        boolean standard() {
            return STANDARD.contains(name);
        }
    }

    public static ToolResult summarize(String target, JsonNode env, Masker masker, int bytes) {
        List<Source> sources = new ArrayList<>();
        for (JsonNode ps : env.path("propertySources")) {
            Map<String, String> values = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : ps.path("properties").properties()) {
                values.put(e.getKey(), e.getValue().path("value").asString(""));
            }
            sources.add(new Source(ps.path("name").asString("?"), values));
        }

        List<String> overrides = new ArrayList<>();
        // Sources come in precedence order: the first source that sets a key wins.
        Map<String, Integer> firstSeen = new LinkedHashMap<>();
        for (int i = 0; i < sources.size(); i++) {
            for (String key : sources.get(i).values().keySet()) {
                firstSeen.putIfAbsent(relaxed(key), i);
            }
        }
        for (int j = 0; j < sources.size(); j++) {
            Source packaged = sources.get(j);
            if (!packaged.packaged()) {
                continue;
            }
            for (Map.Entry<String, String> e : packaged.values().entrySet()) {
                int w = firstSeen.get(relaxed(e.getKey()));
                if (w >= j) {
                    continue; // the packaged value wins, or a higher packaged file was already compared
                }
                Source winner = sources.get(w);
                String winningKey = keyIn(winner, relaxed(e.getKey()));
                String winningValue = winner.values().get(winningKey);
                if (winningValue.equals(e.getValue())) {
                    continue;
                }
                overrides.add(Text.inline(e.getKey(), 100) + " = \"" + Text.inline(masker.mask(e.getKey(), winningValue), 80)
                        + "\" from '" + Text.inline(winner.name(), 120) + "'"
                        + (winningKey.equals(e.getKey()) ? "" : " (as " + Text.inline(winningKey, 80) + ")")
                        + ", packaged value \"" + Text.inline(masker.mask(e.getKey(), e.getValue()), 80)
                        + "\" in " + shortName(packaged.name()));
            }
        }

        List<String> external = new ArrayList<>();
        for (Source s : sources) {
            if (!s.packaged() && !s.standard() && !s.values().isEmpty()) {
                List<String> keys = s.values().keySet().stream().limit(5).map(k -> Text.inline(k, 80)).toList();
                external.add("'" + Text.inline(s.name(), 120) + "' sets " + s.values().size() + " propert"
                        + (s.values().size() == 1 ? "y" : "ies") + ": " + String.join(", ", keys)
                        + (s.values().size() > 5 ? ", …" : ""));
            }
        }

        List<String> profiles = new ArrayList<>();
        env.path("activeProfiles").forEach(p -> profiles.add(Text.inline(p.asString(), 40)));

        String verdict = overrides.isEmpty()
                ? "No packaged config value is overridden."
                : overrides.size() + " packaged config value(s) are overridden at runtime.";
        ToolResult r = ToolResult.of("config_overrides", target, verdict).sourceBytes(bytes);
        overrides.stream().limit(MAX_LINES).forEach(o -> r.line("OVERRIDE " + o));
        if (overrides.size() > MAX_LINES) {
            r.line("… " + (overrides.size() - MAX_LINES) + " more override(s).");
        }
        external.stream().limit(3).forEach(x -> r.line("Source outside the app jar: " + x));
        r.line("Active profiles: " + (profiles.isEmpty() ? "(none)" : String.join(", ", profiles)));
        return r;
    }

    /** Spring relaxed binding, simplified: case, dashes and underscores do not matter. */
    static String relaxed(String key) {
        return key.toLowerCase(Locale.ROOT).replace("-", "").replace('_', '.');
    }

    private static String keyIn(Source s, String relaxedKey) {
        for (String k : s.values().keySet()) {
            if (relaxed(k).equals(relaxedKey)) {
                return k;
            }
        }
        return relaxedKey;
    }

    private static String shortName(String sourceName) {
        int start = sourceName.indexOf('[');
        int end = sourceName.indexOf(']', start + 1);
        return start >= 0 && end > start ? sourceName.substring(start + 1, end) : Text.inline(sourceName, 80);
    }
}
