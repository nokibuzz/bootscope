package io.github.nokibuzz.bootscope.core.health;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.Fixtures;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import org.junit.jupiter.api.Test;

class HealthSummarizerTest {

    private final HealthSummarizer summarizer = new HealthSummarizer(Masker.defaults());

    @Test
    void allUp() {
        ToolResult r = summarizer.summarize("shop", Fixtures.json("healthy", "health.json"), 0);

        assertThat(r.verdict()).startsWith("Status UP: all").endsWith("components are UP.");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("UP: ").contains("diskSpace"));
    }

    @Test
    void reportsNestedFailingComponentsWithDetailsAndMasksSecrets() {
        String json = """
                {"status":"DOWN","components":{
                  "db":{"status":"UP","details":{"database":"PostgreSQL"}},
                  "payments":{"status":"DOWN","components":{
                     "gateway":{"status":"DOWN","details":{"error":"java.net.ConnectException: Connection refused",
                                                           "apiKey":"sk_live_abc123"}},
                     "ledger":{"status":"UP"}}}}}
                """;
        ToolResult r = summarizer.summarize("shop", Fixtures.json(json), json.length());
        String text = r.render(800);

        assertThat(r.verdict()).isEqualTo("Status DOWN: 1 component(s) not UP: payments/gateway DOWN.");
        assertThat(text).contains("payments/gateway: DOWN | error=java.net.ConnectException: Connection refused");
        assertThat(text).contains("apiKey=******").doesNotContain("sk_live_abc123");
        assertThat(text).contains("UP: db, payments/ledger");
    }

    @Test
    void explainsHiddenDetails() {
        ToolResult r = summarizer.summarize("shop", Fixtures.json("{\"status\":\"UP\"}"), 0);

        assertThat(r.verdict()).contains("Component details are hidden").contains("show-details");
    }
}
