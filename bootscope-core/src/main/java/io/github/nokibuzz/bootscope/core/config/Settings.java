package io.github.nokibuzz.bootscope.core.config;

import io.github.nokibuzz.bootscope.core.target.Target;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/**
 * Resolved settings, after merging the config file, command-line targets and defaults.
 *
 * @param targets            all targets, config file first
 * @param maskPatterns       key patterns to mask, defaults plus the user's patterns
 * @param maxResponseTokens  response budget per tool call
 * @param rateLimitPerMinute calls allowed per tool and target in any 60-second window
 * @param disabledTools      tool names switched off by the user
 * @param actions            {@code disabled} or {@code confirm}. v0.1 has no action tools yet
 * @param auditFile          JSON-lines audit log, or null when the audit log is off
 * @param dumpDir            where full thread dumps are saved
 */
public record Settings(
        List<Target> targets,
        List<String> maskPatterns,
        int maxResponseTokens,
        int rateLimitPerMinute,
        Set<String> disabledTools,
        String actions,
        Path auditFile,
        Path dumpDir) {

    public static final int DEFAULT_MAX_RESPONSE_TOKENS = 800;
    public static final int DEFAULT_RATE_LIMIT_PER_MINUTE = 30;
}
