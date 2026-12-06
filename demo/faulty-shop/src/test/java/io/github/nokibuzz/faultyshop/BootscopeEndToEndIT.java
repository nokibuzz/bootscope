package io.github.nokibuzz.faultyshop;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.BootscopeService;
import io.github.nokibuzz.bootscope.core.actuator.ActuatorClient;
import io.github.nokibuzz.bootscope.core.config.ConfigLoader;
import io.github.nokibuzz.bootscope.core.config.Settings;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * End to end: faulty-shop runs against real PostgreSQL and Kafka (Testcontainers), faults are
 * switched on, and Bootscope reads the live app over HTTP exactly as an agent would.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Testcontainers
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class BootscopeEndToEndIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");

    @Container
    @ServiceConnection
    static KafkaContainer kafka = new KafkaContainer("apache/kafka:4.4.0");

    static Path work;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) throws IOException {
        work = Files.createTempDirectory("bootscope-it");
        registry.add("logging.file.name", () -> work.resolve("faulty-shop.log").toString());
    }

    @Value("${local.server.port}")
    int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private BootscopeService bootscope;

    @BeforeAll
    void bootscope() {
        Settings settings = new ConfigLoader().load(null, List.of("shop=http://localhost:" + port + "/actuator"), work);
        bootscope = new BootscopeService(settings, new ActuatorClient(), Clock.systemUTC());
    }

    private void fault(String method, String name) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/faults/" + name))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
        assertThat(http.send(req, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);
    }

    private void placeOrders(int n) throws Exception {
        for (int i = 0; i < n; i++) {
            http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/orders?sku=sku-2&qty=1"))
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.discarding());
        }
    }

    /** Polls a tool until its answer contains the text, for faults that need a few seconds to show. */
    private String eventually(Supplier<String> call, String expected, int seconds) throws InterruptedException {
        String last = "";
        for (int i = 0; i < seconds; i++) {
            last = call.get();
            if (last.contains(expected)) {
                return last;
            }
            Thread.sleep(1000);
        }
        return last;
    }

    @Test
    @Order(1)
    void healthyBaseline() throws Exception {
        placeOrders(5);

        assertThat(bootscope.listTargets()).contains("shop [unknown]").contains("reachable").contains("flyway");
        assertThat(bootscope.health(null)).contains("Status UP: all").contains("paymentGateway");
        assertThat(bootscope.migrations(null)).contains("All 3 Flyway migrations are applied.");
        assertThat(bootscope.httpMappings(null, "/api/orders")).contains("POST /api/orders -> OrderController.place");
        assertThat(bootscope.appInfo(null)).contains("faulty-shop").contains("spring-boot 4.2.0");
        assertThat(bootscope.metricsSnapshot(null)).contains("Verdict: No vital sign looks suspicious.");
    }

    @Test
    @Order(2)
    void downstreamDownIsVisibleInHealthWithTheCredentialMasked() throws Exception {
        fault("POST", "downstream-down");
        String out = bootscope.health(null);
        fault("DELETE", "downstream-down");

        assertThat(out).contains("paymentGateway DOWN").contains("Connection refused");
        assertThat(out).contains("shop-svc:******@payments.internal").doesNotContain("Demo-Pa55word-123");
    }

    @Test
    @Order(3)
    void wrongPropertyShowsTheOverridingSource() throws Exception {
        fault("POST", "wrong-property");
        String out = bootscope.configProperty(null, "shop.checkout.timeout-ms");
        fault("DELETE", "wrong-property");

        assertThat(out).contains("= \"5\" from 'file:/etc/faulty-shop/overrides.properties'")
                .contains("shadowed").contains("\"2000\"");
    }

    @Test
    @Order(4)
    void errorStormBecomesOneGroup() throws Exception {
        fault("POST", "error-storm");
        String out = eventually(() -> bootscope.recentErrors(null, 10, 5), "InventorySyncException", 10);
        fault("DELETE", "error-storm");

        assertThat(out).contains("InventorySyncException").contains("root cause: SKU sku-");
    }

    @Test
    @Order(5)
    void connectionLeakShowsThreadsWaitingForTheDbPool() throws Exception {
        fault("POST", "connection-leak");
        Thread loader = Thread.ofVirtual().start(() -> {
            try {
                for (int i = 0; i < 40 && !Thread.currentThread().isInterrupted(); i++) {
                    Thread.ofVirtual().start(() -> {
                        try {
                            placeOrders(1);
                        } catch (Exception ignored) {
                            // requests time out while the pool is exhausted; that is the point
                        }
                    });
                    Thread.sleep(500);
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        });
        String out = eventually(() -> bootscope.metricsSnapshot(null), "threads are waiting for DB connections", 30);
        loader.interrupt();
        fault("DELETE", "connection-leak");

        assertThat(out).contains("DB pool (Hikari): 10 active of 10").contains("SUSPICIOUS");
    }

    @Test
    @Order(6)
    void secretPropertiesStayMaskedAndEveryCallIsAudited() throws Exception {
        String out = bootscope.configProperty(null, "spring.datasource.password");

        assertThat(out).contains("\"******\"").doesNotContain("= \"" + postgres.getPassword() + "\"");
        List<String> audit = Files.readAllLines(work.resolve(".bootscope/audit.jsonl"));
        assertThat(audit).hasSizeGreaterThan(10);
        assertThat(audit).allSatisfy(line -> assertThat(line).contains("\"target\""));
    }
}
