package io.github.nokibuzz.bootscope.core.logs;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.Fixtures;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class RecentErrorsTest {

    private final RecentErrors recent = new RecentErrors(Masker.defaults());

    /** Fixture logs are old, so the window is wide. */
    private ToolResult run(String scenario) {
        String log = Fixtures.raw(scenario, "logfile.txt");
        return recent.summarize("shop", log, true, Instant.parse("2030-01-01T00:00:00Z"), Duration.ofDays(3650), 5,
                log.length(), log.length());
    }

    @Test
    void anErrorStormBecomesOneGroup() {
        ToolResult r = run("error-storm");

        assertThat(r.verdict()).contains("1 distinct signature(s)").contains("InventorySyncException");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).contains("root cause: SKU sku-"));
    }

    @Test
    void groupsCarryTheRootCauseOfAWrappedException() {
        ToolResult r = run("downstream-down");

        assertThat(r.lines()).anySatisfy(l -> assertThat(l).contains("ShopController: java.net.ConnectException"));
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).contains("root cause: Connection refused: payments.internal:8443"));
    }

    @Test
    void pendingMigrationShowsTheMissingColumn() {
        ToolResult r = run("pending-migration");

        assertThat(String.join("\n", r.lines())).contains("column \"discount_cents\" of relation \"orders\" does not exist");
    }

    @Test
    void messagesThatDifferOnlyInIdsGroupTogether() {
        ToolResult r = run("wrong-property");

        assertThat(r.lines()).anySatisfy(l -> assertThat(l)
                .contains("CheckoutService: Checkout <x> timed out after <x> ms waiting for payment authorization"));
        assertThat(RecentErrors.normalize("Checkout 74280c55 timed out after 5 ms"))
                .isEqualTo(RecentErrors.normalize("Checkout 17006951 timed out after 2000 ms"));
    }

    @Test
    void respectsTheTimeWindowAndMasksSecretsInSamples() {
        String log = """
                2026-12-06T10:00:00.000+01:00 ERROR 1 --- [app] [main] c.e.Old : old problem
                2026-12-06T10:59:00.000+01:00 ERROR 1 --- [app] [main] c.e.Db  : connect failed jdbc:postgresql://shop:hunter2@db/shop
                java.sql.SQLException: auth failed for password=hunter2
                \tat com.example.Db.connect(Db.java:10)
                """;
        ToolResult r = recent.summarize("shop", log, false, Instant.parse("2026-12-06T10:00:00Z"), Duration.ofMinutes(5), 5,
                log.length(), log.length());
        String text = r.render(800);

        assertThat(r.verdict()).startsWith("1 ERROR and 0 WARN");
        assertThat(text).doesNotContain("old problem").doesNotContain("hunter2");
        assertThat(text).contains("at com.example.Db.connect(Db.java:10)");
    }

    @Test
    void saysSoWhenNothingCanBeParsed() {
        ToolResult r = recent.summarize("shop", "custom format line\nanother", false, Instant.now(), Duration.ofHours(1), 5, 30, 30);

        assertThat(r.verdict()).contains("custom pattern");
    }
}
