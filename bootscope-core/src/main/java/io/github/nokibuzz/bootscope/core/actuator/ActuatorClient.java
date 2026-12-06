package io.github.nokibuzz.bootscope.core.actuator;

import io.github.nokibuzz.bootscope.core.target.Target;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.MissingNode;

/**
 * Minimal read-only HTTP client for Actuator endpoints. Only GET is supported on purpose.
 *
 * <p>Status 503 is treated as a valid answer, because {@code /actuator/health} returns 503 with a
 * normal JSON body when the application is DOWN. Status 404 means "endpoint or metric not exposed"
 * and is returned to the caller instead of being thrown.
 */
public class ActuatorClient {

    private static final Set<Integer> ACCEPTED = Set.of(200, 404, 503);
    private static final String ACCEPT =
            "application/vnd.spring-boot.actuator.v3+json, application/json;q=0.9";

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final Duration requestTimeout;

    public ActuatorClient(Duration connectTimeout, Duration requestTimeout) {
        this.http = HttpClient.newBuilder()
                .connectTimeout(connectTimeout)
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        this.mapper = JsonMapper.builder().build();
        this.requestTimeout = requestTimeout;
    }

    public ActuatorClient() {
        this(Duration.ofSeconds(2), Duration.ofSeconds(10));
    }

    public ObjectMapper mapper() {
        return mapper;
    }

    public ActuatorResponse get(Target target, String path) {
        try {
            return getAsync(target, path).join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof ActuatorException ae) {
                throw ae;
            }
            throw new ActuatorException(describe(target, path, e.getCause()), e.getCause());
        }
    }

    public CompletableFuture<ActuatorResponse> getAsync(Target target, String path) {
        URI uri = target.resolve(path);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(requestTimeout)
                .header("Accept", ACCEPT)
                .GET()
                .build();
        return http.sendAsync(request, HttpResponse.BodyHandlers.ofString())
                .handle((response, error) -> {
                    if (error != null) {
                        Throwable cause = error instanceof CompletionException ce ? ce.getCause() : error;
                        throw new ActuatorException(describe(target, path, cause), cause);
                    }
                    return toResponse(target, path, response);
                });
    }

    private ActuatorResponse toResponse(Target target, String path, HttpResponse<String> response) {
        int status = response.statusCode();
        if (!ACCEPTED.contains(status)) {
            String hint = status == 401 || status == 403
                    ? " (Actuator needs authentication; auth support arrives in a later version)"
                    : "";
            throw new ActuatorException("Target '" + target.name() + "' answered HTTP " + status
                    + " for " + path + hint);
        }
        String raw = response.body() == null ? "" : response.body();
        JsonNode body;
        try {
            body = raw.isBlank() ? MissingNode.getInstance() : mapper.readTree(raw);
        } catch (JacksonException e) {
            body = MissingNode.getInstance();
        }
        return new ActuatorResponse(status, body, raw.length(), raw);
    }

    private static String describe(Target target, String path, Throwable cause) {
        String reason;
        if (cause instanceof ConnectException) {
            reason = "connection refused (is the app running and is Actuator exposed?)";
        } else if (cause instanceof HttpTimeoutException) {
            reason = "timed out";
        } else if (cause instanceof IOException) {
            reason = "I/O error: " + cause.getMessage();
        } else {
            reason = String.valueOf(cause);
        }
        return "Cannot reach target '" + target.name() + "' at " + target.resolve(path) + ": " + reason;
    }
}
