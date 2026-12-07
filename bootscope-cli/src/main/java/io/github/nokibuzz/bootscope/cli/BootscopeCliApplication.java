package io.github.nokibuzz.bootscope.cli;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/**
 * Standalone Bootscope MCP server over stdio.
 *
 * <p>Usage: {@code java -jar bootscope.jar --target http://localhost:8080/actuator}, or
 * {@code --config bootscope.yml} for several apps, auth and policy. {@code --target} can be repeated
 * and combined with {@code --config}. With {@code --call <tool>}, Bootscope runs one tool, prints
 * the answer and exits (see {@link OneShot}).
 */
@SpringBootApplication
@EnableConfigurationProperties(BootscopeProperties.class)
public class BootscopeCliApplication {

    public static void main(String[] args) {
        if (OneShot.requested(args)) {
            System.exit(OneShot.run(args));
        }
        SpringApplication.run(BootscopeCliApplication.class, translateArgs(args));
    }

    /**
     * Turns the friendly {@code --target URL} / {@code --target=URL} form into Spring properties
     * ({@code --bootscope.targets[0]=URL}). Other arguments pass through unchanged.
     */
    static String[] translateArgs(String[] args) {
        List<String> out = new ArrayList<>();
        int index = 0;
        for (int i = 0; i < args.length; i++) {
            String a = args[i];
            String value = null;
            if (a.equals("--target") && i + 1 < args.length) {
                value = args[++i];
            } else if (a.startsWith("--target=")) {
                value = a.substring("--target=".length());
            }
            String config = null;
            if (a.equals("--config") && i + 1 < args.length) {
                config = args[++i];
            } else if (a.startsWith("--config=")) {
                config = a.substring("--config=".length());
            }
            if (value != null) {
                out.add("--bootscope.targets[" + index++ + "]=" + value);
            } else if (config != null) {
                out.add("--bootscope.config=" + config);
            } else {
                out.add(a);
            }
        }
        return out.toArray(String[]::new);
    }
}
