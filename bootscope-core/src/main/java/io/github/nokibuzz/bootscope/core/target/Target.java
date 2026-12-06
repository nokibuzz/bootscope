package io.github.nokibuzz.bootscope.core.target;

import java.net.URI;
import java.util.Objects;

/**
 * One application that Bootscope can inspect.
 *
 * @param name        short name the agent uses to pick the target
 * @param actuatorUrl base Actuator URL, for example {@code http://localhost:8080/actuator}
 * @param environment free-form environment label; {@code prod} will later force read-only policy
 */
public record Target(String name, URI actuatorUrl, String environment) {

    public Target {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(actuatorUrl, "actuatorUrl");
        String url = actuatorUrl.toString();
        if (url.endsWith("/")) {
            actuatorUrl = URI.create(url.substring(0, url.length() - 1));
        }
        environment = environment == null || environment.isBlank() ? "unknown" : environment;
    }

    public URI resolve(String path) {
        if (path == null || path.isEmpty()) {
            return actuatorUrl;
        }
        String p = path.startsWith("/") ? path : "/" + path;
        return URI.create(actuatorUrl + p);
    }
}
