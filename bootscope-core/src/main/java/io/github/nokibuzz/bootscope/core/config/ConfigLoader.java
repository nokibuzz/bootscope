package io.github.nokibuzz.bootscope.core.config;

import io.github.nokibuzz.bootscope.core.config.BootscopeConfig.AuthConfig;
import io.github.nokibuzz.bootscope.core.config.BootscopeConfig.TargetConfig;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.target.Auth;
import io.github.nokibuzz.bootscope.core.target.Target;
import io.github.nokibuzz.bootscope.core.target.TargetRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Reads {@code bootscope.yml} and merges it with command-line targets and defaults. */
public final class ConfigLoader {

    static final Set<String> AUTH_KEYS = Set.of("type", "token-env", "username-env", "password-env", "header", "value-env");
    static final Set<String> KNOWN_TOOLS = Set.of("triage", "list_targets", "health", "metrics_snapshot", "metric",
            "thread_dump_summary", "recent_errors", "config_property", "loggers", "migrations", "http_mappings",
            "scheduled_tasks", "app_info");

    private final ObjectMapper yaml = YAMLMapper.builder()
            .propertyNamingStrategy(PropertyNamingStrategies.KEBAB_CASE)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    /**
     * @param configFile optional YAML file
     * @param cliTargets target specs from {@code --target} ({@code URL} or {@code name=URL})
     * @param home       the user's home directory, for default paths
     */
    public Settings load(Path configFile, List<String> cliTargets, Path home) {
        BootscopeConfig cfg = configFile == null ? null : read(configFile);
        List<Target> targets = new ArrayList<>();
        if (cfg != null && cfg.targets() != null) {
            for (Map.Entry<String, TargetConfig> e : cfg.targets().entrySet()) {
                targets.add(toTarget(e.getKey(), e.getValue()));
            }
        }
        targets.addAll(TargetRegistry.parse(cliTargets == null ? List.of() : cliTargets).all().stream()
                .map(t -> targets.isEmpty() ? t : new Target(uniqueName(t.name(), targets), t.actuatorUrl(), t.environment()))
                .toList());
        new TargetRegistry(targets); // fails on duplicate names

        var policy = cfg == null ? null : cfg.policy();
        Set<String> masks = new LinkedHashSet<>(Masker.DEFAULT_PATTERNS);
        if (policy != null && policy.mask() != null) {
            masks.addAll(policy.mask());
        }
        int maxTokens = policy != null && policy.maxResponseTokens() != null
                ? requireRange("policy.max-response-tokens", policy.maxResponseTokens(), 100, 20_000)
                : Settings.DEFAULT_MAX_RESPONSE_TOKENS;
        int rate = policy != null && policy.rateLimitPerMinute() != null
                ? requireRange("policy.rate-limit-per-minute", policy.rateLimitPerMinute(), 1, 10_000)
                : Settings.DEFAULT_RATE_LIMIT_PER_MINUTE;
        String actions = policy != null && policy.actions() != null ? policy.actions() : "disabled";
        if (!actions.equals("disabled") && !actions.equals("confirm")) {
            throw new ConfigException("policy.actions must be 'disabled' or 'confirm', not '" + actions + "'");
        }

        Set<String> disabled = new HashSet<>();
        if (cfg != null && cfg.tools() != null && cfg.tools().disabled() != null) {
            for (String tool : cfg.tools().disabled()) {
                if (!KNOWN_TOOLS.contains(tool)) {
                    throw new ConfigException("tools.disabled contains unknown tool '" + tool + "'. Known tools: "
                            + String.join(", ", KNOWN_TOOLS.stream().sorted().toList()));
                }
                disabled.add(tool);
            }
        }

        Path base = home.resolve(".bootscope");
        Path audit = base.resolve("audit.jsonl");
        if (cfg != null && cfg.audit() != null) {
            if (Boolean.FALSE.equals(cfg.audit().enabled())) {
                audit = null;
            } else if (cfg.audit().file() != null) {
                audit = expand(cfg.audit().file(), home);
            }
        }
        Path dumps = cfg != null && cfg.dumpDir() != null ? expand(cfg.dumpDir(), home) : base.resolve("dumps");

        return new Settings(List.copyOf(targets), List.copyOf(masks), maxTokens, rate, Set.copyOf(disabled),
                actions, audit, dumps);
    }

    private BootscopeConfig read(Path file) {
        String text;
        try {
            text = Files.readString(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read config file " + file, e);
        }
        JsonNode tree;
        try {
            tree = yaml.readTree(text);
        } catch (JacksonException e) {
            throw new ConfigException("Config file " + file + " is not valid YAML: " + e.getOriginalMessage());
        }
        rejectLiteralSecrets(tree);
        try {
            return yaml.treeToValue(tree, BootscopeConfig.class);
        } catch (JacksonException e) {
            throw new ConfigException("Config file " + file + " is invalid: " + e.getOriginalMessage());
        }
    }

    /** Auth blocks may hold variable names only. Any other key is most likely a pasted secret. */
    private static void rejectLiteralSecrets(JsonNode tree) {
        JsonNode targets = tree == null ? null : tree.path("targets");
        if (targets == null || !targets.isObject()) {
            return;
        }
        for (Map.Entry<String, JsonNode> t : targets.properties()) {
            JsonNode auth = t.getValue().path("auth");
            if (!auth.isObject()) {
                continue;
            }
            for (String key : auth.propertyNames()) {
                if (!AUTH_KEYS.contains(key)) {
                    throw new ConfigException("targets." + t.getKey() + ".auth." + key + " is not allowed. "
                            + "Secrets never go in the config file. Put the secret in an environment variable "
                            + "and give its name, for example token-env: ORDERS_ACTUATOR_TOKEN.");
                }
            }
        }
    }

    private static Target toTarget(String name, TargetConfig c) {
        if (c == null || c.actuator() == null || c.actuator().isBlank()) {
            throw new ConfigException("targets." + name + ".actuator is required");
        }
        URI uri = URI.create(c.actuator());
        if (uri.getScheme() == null || !uri.getScheme().startsWith("http")) {
            throw new ConfigException("targets." + name + ".actuator must be an http(s) URL");
        }
        return new Target(name, uri, c.environment(), toAuth(name, c.auth()));
    }

    private static Auth toAuth(String target, AuthConfig a) {
        if (a == null || a.type() == null || a.type().equals("none")) {
            return new Auth.None();
        }
        String prefix = "targets." + target + ".auth";
        return switch (a.type()) {
            case "bearer" -> new Auth.Bearer(required(prefix + ".token-env", a.tokenEnv()));
            case "basic" -> new Auth.Basic(required(prefix + ".username-env", a.usernameEnv()),
                    required(prefix + ".password-env", a.passwordEnv()));
            case "header" -> new Auth.Header(required(prefix + ".header", a.header()),
                    required(prefix + ".value-env", a.valueEnv()));
            default -> throw new ConfigException(prefix + ".type must be none, bearer, basic or header");
        };
    }

    private static String required(String key, String value) {
        if (value == null || value.isBlank()) {
            throw new ConfigException(key + " is required");
        }
        if (!value.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new ConfigException(key + " must be an environment variable name (letters, digits, _), not a value");
        }
        return value;
    }

    private static int requireRange(String key, int value, int min, int max) {
        if (value < min || value > max) {
            throw new ConfigException(key + " must be between " + min + " and " + max);
        }
        return value;
    }

    private static String uniqueName(String name, List<Target> existing) {
        String candidate = name;
        int i = 2;
        while (true) {
            String c = candidate;
            if (existing.stream().noneMatch(t -> t.name().equals(c))) {
                return candidate;
            }
            candidate = name + i++;
        }
    }

    private static Path expand(String path, Path home) {
        return path.startsWith("~/") ? home.resolve(path.substring(2)) : Path.of(path);
    }

    public static final class ConfigException extends RuntimeException {
        public ConfigException(String message) {
            super(message);
        }
    }
}
