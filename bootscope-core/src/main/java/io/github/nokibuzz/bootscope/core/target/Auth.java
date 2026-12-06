package io.github.nokibuzz.bootscope.core.target;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;
import java.util.function.Function;

/**
 * How Bootscope authenticates to a target's Actuator. Only environment variable <em>names</em> are
 * stored. Values are read at request time and never logged, printed or sent to the model.
 */
public sealed interface Auth {

    /** Returns the HTTP headers to send, or throws when a required variable is not set. */
    Map<String, String> headers(String targetName, Function<String, String> env);

    /** Short description without any secret, for list_targets. */
    String describe();

    record None() implements Auth {
        @Override
        public Map<String, String> headers(String targetName, Function<String, String> env) {
            return Map.of();
        }

        @Override
        public String describe() {
            return "none";
        }
    }

    record Bearer(String tokenEnv) implements Auth {
        @Override
        public Map<String, String> headers(String targetName, Function<String, String> env) {
            return Map.of("Authorization", "Bearer " + require(targetName, tokenEnv, env));
        }

        @Override
        public String describe() {
            return "bearer token from $" + tokenEnv;
        }
    }

    record Basic(String usernameEnv, String passwordEnv) implements Auth {
        @Override
        public Map<String, String> headers(String targetName, Function<String, String> env) {
            String pair = require(targetName, usernameEnv, env) + ":" + require(targetName, passwordEnv, env);
            return Map.of("Authorization",
                    "Basic " + Base64.getEncoder().encodeToString(pair.getBytes(StandardCharsets.UTF_8)));
        }

        @Override
        public String describe() {
            return "basic auth from $" + usernameEnv + " and $" + passwordEnv;
        }
    }

    record Header(String name, String valueEnv) implements Auth {
        @Override
        public Map<String, String> headers(String targetName, Function<String, String> env) {
            return Map.of(name, require(targetName, valueEnv, env));
        }

        @Override
        public String describe() {
            return "header " + name + " from $" + valueEnv;
        }
    }

    private static String require(String targetName, String variable, Function<String, String> env) {
        String value = env.apply(variable);
        if (value == null || value.isBlank()) {
            throw new MissingCredentialException("Environment variable " + variable
                    + " is not set. Target '" + targetName + "' needs it for authentication.");
        }
        return value;
    }

    final class MissingCredentialException extends RuntimeException {
        public MissingCredentialException(String message) {
            super(message);
        }
    }
}
