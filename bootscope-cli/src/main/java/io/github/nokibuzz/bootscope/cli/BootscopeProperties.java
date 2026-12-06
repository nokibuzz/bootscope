package io.github.nokibuzz.bootscope.cli;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Command-line settings. Everything else (auth, policy, tools, audit) lives in the YAML file given
 * with {@code --config}.
 *
 * @param targets target specs from {@code --target}: {@code URL} or {@code name=URL}
 * @param config  optional path to {@code bootscope.yml}
 */
@ConfigurationProperties("bootscope")
public record BootscopeProperties(@DefaultValue List<String> targets, String config) {
}
