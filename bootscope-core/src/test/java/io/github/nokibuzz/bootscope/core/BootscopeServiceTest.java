package io.github.nokibuzz.bootscope.core;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorClient;
import io.github.nokibuzz.bootscope.core.config.Settings;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.target.Auth;
import io.github.nokibuzz.bootscope.core.target.Target;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The shared pipeline against a stub Actuator: auth, policy, masking, audit. */
class BootscopeServiceTest {

    @TempDir
    Path dir;

    private HttpServer server;
    private final Map<String, String> lastAuthHeader = new ConcurrentHashMap<>();
    private final AtomicInteger requests = new AtomicInteger();
    private static final String HEALTH_WITH_SECRET = """
            {"status":"DOWN","components":{"payments":{"status":"DOWN",
             "details":{"endpoint":"https://svc:Demo-Pa55word-123@payments.internal/v2","note":"retry with token=abc123def"}}}}
            """;

    @BeforeEach
    void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/actuator/health", ex -> {
            requests.incrementAndGet();
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            lastAuthHeader.put("health", auth == null ? "" : auth);
            byte[] body = HEALTH_WITH_SECRET.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(503, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        server.createContext("/actuator/metrics", ex -> {
            requests.incrementAndGet();
            ex.sendResponseHeaders(401, -1);
            ex.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private URI base() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/actuator");
    }

    private BootscopeService service(Auth auth, Map<String, String> env, Set<String> disabled, int ratePerMinute) {
        Settings settings = new Settings(List.of(new Target("shop", base(), "dev", auth)), Masker.DEFAULT_PATTERNS, 800,
                ratePerMinute, disabled, "disabled", dir.resolve("audit.jsonl"), dir.resolve("dumps"));
        ActuatorClient client = new ActuatorClient(Duration.ofSeconds(1), Duration.ofSeconds(2), env::get);
        return new BootscopeService(settings, client, Clock.systemUTC());
    }

    @Test
    void sendsTheBearerTokenFromTheEnvironmentAndMasksSecretsInTheAnswer() {
        BootscopeService s = service(new Auth.Bearer("SHOP_TOKEN"), Map.of("SHOP_TOKEN", "tkn-123"), Set.of(), 30);

        String out = s.health(null);

        assertThat(lastAuthHeader.get("health")).isEqualTo("Bearer tkn-123");
        assertThat(out).contains("Status DOWN").contains("https://svc:******@payments.internal");
        assertThat(out).doesNotContain("Demo-Pa55word-123").doesNotContain("abc123def").doesNotContain("tkn-123");
    }

    @Test
    void aMissingVariableIsNamedButNoRequestIsSent() {
        BootscopeService s = service(new Auth.Bearer("SHOP_TOKEN"), Map.of(), Set.of(), 30);

        String out = s.health(null);

        assertThat(out).contains("health failed: Environment variable SHOP_TOKEN is not set");
        assertThat(requests.get()).isZero();
    }

    @Test
    void rejectedCredentialsAreExplainedWithoutTheSecret() {
        BootscopeService s = service(new Auth.Bearer("SHOP_TOKEN"), Map.of("SHOP_TOKEN", "tkn-123"), Set.of(), 30);

        String out = s.metricsSnapshot(null);

        assertThat(out).contains("HTTP 401").contains("bearer token from $SHOP_TOKEN").doesNotContain("tkn-123");
        assertThat(out).contains("says nothing about the health of the app");
    }

    @Test
    void disabledToolsAndRateLimitsRefuseWithoutCallingTheTarget() {
        BootscopeService s = service(new Auth.None(), Map.of(), Set.of("config_property"), 2);

        assertThat(s.configProperty(null, "server.port")).contains("disabled by the Bootscope configuration");
        s.health(null);
        s.health(null);
        assertThat(s.health(null)).contains("refused: more than 2 calls per minute");
        assertThat(requests.get()).isEqualTo(2);
    }

    @Test
    void invalidArgumentsNeverReachTheTarget() {
        BootscopeService s = service(new Auth.None(), Map.of(), Set.of(), 30);

        assertThat(s.metric(null, "../../env", List.of())).contains("metric failed: name must be a metric name");
        assertThat(s.metric(null, "jvm.memory.used", List.of("area heap"))).contains("each tag must look like key:value");
        assertThat(requests.get()).isZero();
    }

    @Test
    void everyCallIsAuditedWithoutItsContent() throws Exception {
        BootscopeService s = service(new Auth.Bearer("SHOP_TOKEN"), Map.of("SHOP_TOKEN", "tkn-123"), Set.of("loggers"), 30);
        s.health(null);
        s.loggers(null, List.of("com.example"));
        s.health("nope");

        List<String> lines = Files.readAllLines(dir.resolve("audit.jsonl"));
        assertThat(lines).hasSize(3);
        assertThat(lines.get(0)).contains("\"tool\":\"health\"", "\"target\":\"shop\"", "\"outcome\":\"ok\"");
        assertThat(lines.get(1)).contains("\"outcome\":\"disabled\"", "com.example");
        assertThat(lines.get(2)).contains("\"outcome\":\"unknown-target\"");
        assertThat(String.join("\n", lines)).doesNotContain("payments.internal").doesNotContain("tkn-123");
    }
}
