package io.github.nokibuzz.bootscope.core.triage;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.output.ToolResult;
import io.github.nokibuzz.bootscope.core.triage.Triage.Section;
import java.util.List;
import org.junit.jupiter.api.Test;

class TriageTest {

    private static Section metrics(String... lines) {
        return Section.of("metrics", ToolResult.of("metrics_snapshot", "shop", "x").lines(List.of(lines)));
    }

    private static Section healthUp() {
        return Section.of("health", ToolResult.of("health", "shop", "Status UP: all 3 components are UP."));
    }

    private static Section threads(String verdict) {
        return Section.of("threads", ToolResult.of("thread_dump_summary", "shop", verdict));
    }

    private static Section errors(String verdict, String sample) {
        return Section.of("errors", ToolResult.of("recent_errors", "shop", verdict).line("120x WARN X").line("   sample: " + sample));
    }

    @Test
    void aCauseRanksAboveTheSymptomAndNormalAreasAreListed() {
        ToolResult r = Triage.combine("shop", List.of(healthUp(),
                metrics("HTTP server: 5xx 20% -> SUSPICIOUS: 5xx rate above 5%", "Heap: 10% -> ok"),
                threads("DEADLOCK: 2 threads in 1 cycle(s), e.g. \"a\" <-> \"b\".")));

        assertThat(r.verdict()).startsWith("2 finding(s). Most likely cause first: [threads] DEADLOCK");
        assertThat(r.lines()).contains("2. [metrics] HTTP server: 5xx 20% -> SUSPICIOUS: 5xx rate above 5%");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Looks normal: health UP").contains("heap"));
    }

    @Test
    void nothingReadableIsNeverReportedAsHealthy() {
        ToolResult r = Triage.combine("shop", List.of(Section.unavailable("health", "timed out"),
                Section.unavailable("metrics", "timed out")));

        assertThat(r.verdict()).startsWith("Bootscope could not read any area").doesNotContain("Nothing looks wrong");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Could not check: health (timed out)"));
    }

    @Test
    void anOverrideWhoseValueAppearsInTheErrorsBecomesTheTopFinding() {
        ToolResult r = Triage.combine("shop", List.of(healthUp(),
                errors("0 ERROR and 120 WARN events in the last 15 min, 1 distinct signature(s).", "Checkout 1a timed out after 5 ms"),
                Section.of("config", ToolResult.of("config_overrides", "shop", "1 packaged config value(s) are overridden at runtime.")
                        .line("OVERRIDE shop.checkout.timeout-ms = \"5\" from 'file:/etc/o.properties', packaged value \"2000\" in application.properties"))));

        assertThat(r.verdict()).contains("[config] Runtime override: shop.checkout.timeout-ms = \"5\"")
                .contains("The overridden value appears in this error: 120x WARN X | sample: Checkout 1a timed out after 5 ms");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).contains("config_property shop.checkout.timeout-ms"));
    }

    @Test
    void anOverrideValueMustMatchAWholeToken() {
        assertThat(Triage.sampleWithValue("x = \"5\" from 'f'", List.of("sample: sku-5 failed after 15 ms"))).isEmpty();
        assertThat(Triage.sampleWithValue("x = \"5\" from 'f'", List.of("sample: failed after 5 ms"))).contains("sample: failed after 5 ms");
    }

    @Test
    void blockedThreadsWithACleanDumpAreDemotedBelowAnErrorFlood() {
        ToolResult r = Triage.combine("shop", List.of(healthUp(),
                metrics("Threads: 48 live, 10 BLOCKED -> SUSPICIOUS: 2+ threads stay BLOCKED on monitors"),
                threads("No deadlock. No saturated pool."),
                errors("828 ERROR and 0 WARN events in the last 15 min, 1 distinct signature(s).", "Inventory sync failed")));

        assertThat(r.verdict()).contains("[errors] 828 ERROR");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("2. [metrics] Threads").contains("the thread dump shows no deadlock"));
    }

    @Test
    void aDatabaseHealthFailureIsASymptomOfAFullDbPool() {
        ToolResult r = Triage.combine("shop", List.of(
                Section.of("health", ToolResult.of("health", "shop", "Status DOWN: 1 component(s) not UP: db DOWN.")
                        .line("db: DOWN | error=CannotGetJdbcConnectionException")),
                metrics("DB pool (Hikari): 10 active of 10, 14 threads waiting -> SUSPICIOUS: threads are waiting for DB connections")));

        assertThat(r.verdict()).contains("[metrics] DB pool (Hikari)");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("1. [metrics] DB pool").contains("thread_dump_summary shows"));
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("2. [health]").contains("likely a symptom of the full DB pool"));
    }

    @Test
    void aFullDbPoolWithACleanDumpPointsToConnectionsHeldWhileIdle() {
        ToolResult r = Triage.combine("shop", List.of(healthUp(),
                metrics("DB pool (Hikari): 10 active of 10, 5 threads waiting -> SUSPICIOUS: threads are waiting for DB connections"),
                Section.of("threads", ToolResult.of("thread_dump_summary", "shop", "No deadlock, saturated pool or lock contention found.")
                        .line("Other pools (busy/existing threads, at the moment of the dump): http-nio-8080-exec 1/17"))));

        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("1. [metrics] DB pool")
                .contains("held while idle").contains("leak-detection-threshold").doesNotContain("thread_dump_summary shows"));
    }

    @Test
    void aFullDbPoolWithThreadsInDbCallsKeepsTheDumpHint() {
        ToolResult r = Triage.combine("shop", List.of(healthUp(),
                metrics("DB pool (Hikari): 10 active of 10, 5 threads waiting -> SUSPICIOUS: threads are waiting for DB connections"),
                Section.of("threads", ToolResult.of("thread_dump_summary", "shop", "No deadlock, saturated pool or lock contention found.")
                        .line("  12x RUNNABLE PgStatement.executeQuery via org.postgresql.jdbc"))));

        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("1. [metrics] DB pool").contains("thread_dump_summary shows"));
    }

    @Test
    void aDeadlockFindingCarriesTheCycleWithShortClassNames() {
        ToolResult r = Triage.combine("shop", List.of(healthUp(),
                Section.of("threads", ToolResult.of("thread_dump_summary", "shop", "DEADLOCK: 2 threads in 1 cycle(s), e.g. \"a\" <-> \"b\".")
                        .line("States (66 threads): BLOCKED 32")
                        .line("Deadlock 1:")
                        .line("  \"a\" BLOCKED waiting for com.acme.shop.Stock$Lock@1 held by \"b\" at com.acme.shop.Stock.reserve(Stock.java:31)")
                        .line("  \"b\" BLOCKED waiting for com.acme.shop.Stock$Price@2 held by \"a\" at com.acme.shop.Stock.reprice(Stock.java:41)"))));

        assertThat(r.lines()).containsSubsequence("1. [threads] DEADLOCK: 2 threads in 1 cycle(s), e.g. \"a\" <-> \"b\".",
                "   Deadlock 1:",
                "   \"a\" BLOCKED waiting for Stock$Lock@1 held by \"b\" at Stock.reserve(Stock.java:31)");
        assertThat(r.lines()).noneMatch(l -> l.contains("States ("));
    }

    @Test
    void anOverrideMatchedInTheSecondErrorGroupQuotesThatGroup() {
        Section errors = Section.of("errors", ToolResult.of("recent_errors", "shop", "744 ERROR and 267 WARN events in the last 15 min, 2 distinct signature(s).")
                .line("744x ERROR Faults: InventorySyncException")
                .line("   first 14:19:56Z (8s ago), last 14:20:05Z (0s ago)")
                .line("   sample: Inventory sync failed for sku-494")
                .line("262x WARN CheckoutService: Checkout <x> timed out after <x> ms")
                .line("   sample: Checkout cf55 timed out after 5 ms waiting for payment authorization"));
        ToolResult r = Triage.combine("shop", List.of(healthUp(), errors,
                Section.of("config", ToolResult.of("config_overrides", "shop", "1 packaged config value(s) are overridden at runtime.")
                        .line("OVERRIDE shop.checkout.timeout-ms = \"5\" from 'file:/etc/o.properties', packaged value \"2000\" in application.properties"))));

        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("1. [config]")
                .contains("appears in this error: 262x WARN CheckoutService").contains("timed out after 5 ms")
                .doesNotContain("top error"));
    }
}
