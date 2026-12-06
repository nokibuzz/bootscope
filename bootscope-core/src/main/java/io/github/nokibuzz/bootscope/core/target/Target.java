package io.github.nokibuzz.bootscope.core.target;

import java.net.URI;
import java.util.Objects;

/**
 * One application that Bootscope can inspect.
 *
 * @param name        short name the agent uses to pick the target
 * @param actuatorUrl base Actuator URL, for example {@code http://localhost:8080/actuator}
 * @param environment free-form environment label. {@code prod} (or {@code production}) always
 *                    disables actions, whatever the policy says
 * @param auth        how to authenticate. Secrets come from environment variables only
 */
public record Target(String name, URI actuatorUrl, String environment, Auth auth) {

    public Target {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(actuatorUrl, "actuatorUrl");
        String url = actuatorUrl.toString();
        if (url.endsWith("/")) {
            actuatorUrl = URI.create(url.substring(0, url.length() - 1));
        }
        environment = environment == null || environment.isBlank() ? "unknown" : environment;
        auth = auth == null ? new Auth.None() : auth;
    }

    public Target(String name, URI actuatorUrl, String environment) {
        this(name, actuatorUrl, environment, null);
    }

    public boolean isProduction() {
        return environment.equalsIgnoreCase("prod") || environment.equalsIgnoreCase("production");
    }

    /** True when credentials would travel over plain HTTP to a host other than this machine. */
    public boolean sendsCredentialsInClear() {
        if (auth instanceof Auth.None || !"http".equalsIgnoreCase(actuatorUrl.getScheme())) {
            return false;
        }
        String host = actuatorUrl.getHost();
        return !(host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1") || host.equals("[::1]"));
    }

    public URI resolve(String path) {
        if (path == null || path.isEmpty()) {
            return actuatorUrl;
        }
        String p = path.startsWith("/") ? path : "/" + path;
        return URI.create(actuatorUrl + p);
    }
}
