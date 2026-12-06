package io.github.nokibuzz.bootscope.core.config;

import java.util.List;
import java.util.Map;

/** The YAML configuration file, as written by the user. Keys are kebab-case. */
public record BootscopeConfig(
        Map<String, TargetConfig> targets,
        PolicyConfig policy,
        ToolsConfig tools,
        AuditConfig audit,
        String dumpDir) {

    public record TargetConfig(String actuator, String environment, AuthConfig auth) {
    }

    /** Only environment variable names. A literal secret in this file is a configuration error. */
    public record AuthConfig(String type, String tokenEnv, String usernameEnv, String passwordEnv,
                             String header, String valueEnv) {
    }

    public record PolicyConfig(String actions, List<String> mask, Integer maxResponseTokens,
                               Integer rateLimitPerMinute) {
    }

    public record ToolsConfig(List<String> disabled) {
    }

    public record AuditConfig(Boolean enabled, String file) {
    }
}
