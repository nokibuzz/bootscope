package io.github.nokibuzz.bootscope.core.target;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Known targets, in configuration order. */
public final class TargetRegistry {

    private final Map<String, Target> targets = new LinkedHashMap<>();

    public TargetRegistry(List<Target> targets) {
        for (Target t : targets) {
            if (this.targets.putIfAbsent(t.name(), t) != null) {
                throw new IllegalArgumentException("Duplicate target name: " + t.name());
            }
        }
    }

    /**
     * Parses target specs of the form {@code URL} or {@code name=URL}. A bare URL gets the name
     * {@code default} (or {@code target2}, {@code target3}, ... when there are several).
     */
    public static TargetRegistry parse(List<String> specs) {
        List<Target> list = new ArrayList<>();
        int i = 1;
        for (String raw : specs) {
            String spec = raw.trim();
            if (spec.isEmpty()) {
                continue;
            }
            String name;
            String url;
            int eq = spec.indexOf('=');
            if (eq > 0 && !spec.substring(0, eq).contains(":")) {
                name = spec.substring(0, eq).trim();
                url = spec.substring(eq + 1).trim();
            } else {
                name = i == 1 ? "default" : "target" + i;
                url = spec;
            }
            URI uri = URI.create(url);
            if (uri.getScheme() == null || !uri.getScheme().startsWith("http")) {
                throw new IllegalArgumentException("Target URL must be http(s): " + url);
            }
            list.add(new Target(name, uri, null));
            i++;
        }
        return new TargetRegistry(list);
    }

    public List<Target> all() {
        return List.copyOf(targets.values());
    }

    /**
     * Finds a target by name. A null or blank name selects the only target when there is exactly
     * one.
     */
    public Target resolve(String name) {
        if (name == null || name.isBlank()) {
            if (targets.size() == 1) {
                return targets.values().iterator().next();
            }
            throw new UnknownTargetException(targets.isEmpty()
                    ? "No targets are configured. Start Bootscope with --target <actuator-url>."
                    : "Several targets are configured; pass one of: " + String.join(", ", targets.keySet()));
        }
        Target t = targets.get(name);
        if (t == null) {
            throw new UnknownTargetException("Unknown target '" + name + "'. Known targets: "
                    + String.join(", ", targets.keySet()));
        }
        return t;
    }

    public static final class UnknownTargetException extends RuntimeException {
        public UnknownTargetException(String message) {
            super(message);
        }
    }
}
