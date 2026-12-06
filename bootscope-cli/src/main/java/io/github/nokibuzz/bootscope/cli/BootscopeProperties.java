package io.github.nokibuzz.bootscope.cli;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * CLI settings. Week 1 supports targets from the command line only; the YAML config file arrives in
 * week 2.
 *
 * @param targets           target specs: {@code URL} or {@code name=URL}
 * @param dumpDir           where full thread dumps are saved
 * @param maxResponseTokens response budget per tool call (estimated at 4 characters per token)
 */
@ConfigurationProperties("bootscope")
public record BootscopeProperties(
        @DefaultValue List<String> targets,
        @DefaultValue("${user.home}/.bootscope/dumps") String dumpDir,
        @DefaultValue("800") int maxResponseTokens) {
}
