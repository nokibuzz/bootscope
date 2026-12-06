package io.github.nokibuzz.bootscope.core.output;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Masks values whose key looks secret. This is the minimal week-1 version; entropy-based detection
 * and user patterns come with the full safety model (see ADR-002).
 */
public final class Masker {

    public static final List<String> DEFAULT_PATTERNS = List.of(
            ".*password.*", ".*passwd.*", ".*secret.*", ".*token.*", ".*key.*", ".*credential.*",
            ".*auth.*");

    private final List<Pattern> patterns;

    public Masker(List<String> regexes) {
        this.patterns = regexes.stream()
                .map(r -> Pattern.compile(r, Pattern.CASE_INSENSITIVE))
                .toList();
    }

    public static Masker defaults() {
        return new Masker(DEFAULT_PATTERNS);
    }

    public boolean isSecretKey(String key) {
        return key != null && patterns.stream().anyMatch(p -> p.matcher(key).matches());
    }

    public String mask(String key, String value) {
        return isSecretKey(key) ? "******" : value;
    }
}
