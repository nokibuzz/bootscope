package io.github.nokibuzz.bootscope.core.threads;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.Fixtures;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import io.github.nokibuzz.bootscope.core.threads.ThreadDumpAnalysis.Edge;
import org.junit.jupiter.api.Test;

class ThreadDumpAnalyzerTest {

    private final ThreadDumpAnalyzer analyzer = new ThreadDumpAnalyzer();

    @Test
    void findsDeadlockCycleWithLocksAndCodeLocations() {
        ThreadDumpAnalysis a = analyzer.analyze(Fixtures.json("deadlock", "threaddump.json"));

        assertThat(a.deadlocks()).hasSize(1);
        assertThat(a.deadlocks().get(0).edges())
                .extracting(Edge::thread)
                .containsExactlyInAnyOrder("order-reservation", "price-sync");
        assertThat(a.deadlocks().get(0).edges())
                .extracting(Edge::lock)
                .anySatisfy(l -> assertThat(l).contains("InventoryService$StockLock"))
                .anySatisfy(l -> assertThat(l).contains("InventoryService$PriceLock"));
        assertThat(a.deadlocks().get(0).edges())
                .extracting(Edge::at)
                .allSatisfy(at -> assertThat(at).contains("InventoryService."));
    }

    @Test
    void reportsRequestThreadsStuckBehindTheDeadlockAsContentionNotAsAnotherDeadlock() {
        ThreadDumpAnalysis a = analyzer.analyze(Fixtures.json("deadlock", "threaddump.json"));

        assertThat(a.contention()).isNotEmpty();
        assertThat(a.contention().get(0).lock()).contains("StockLock");
        assertThat(a.contention().get(0).owner()).isEqualTo("order-reservation");
        assertThat(a.contention().get(0).waiters()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void pointsAtThePoolDoingTheSlowWorkNotAtThePoolsWaitingOnIt() {
        ThreadDumpAnalysis a = analyzer.analyze(Fixtures.json("pool-exhaustion", "threaddump.json"));

        assertThat(a.hasDeadlock()).isFalse();
        assertThat(a.saturatedPools()).isNotEmpty();
        ThreadDumpAnalysis.Pool first = a.saturatedPools().get(0);
        assertThat(first.prefix()).isEqualTo("checkout-worker");
        assertThat(first.size()).isEqualTo(8);
        assertThat(first.dominantSignature()).contains("PaymentGatewayClient.authorize");
        assertThat(first.mostlyWaitingOnOthers()).isFalse();
    }

    @Test
    void healthyAppHasNoFindings() {
        ThreadDumpAnalysis a = analyzer.analyze(Fixtures.json("healthy", "threaddump.json"));

        assertThat(a.hasDeadlock()).isFalse();
        assertThat(a.saturatedPools()).isEmpty();
        assertThat(ThreadDumpSummarizer.verdict(a)).startsWith("No deadlock");
    }

    @Test
    void summaryOfALargeDumpStaysWithinBudget() {
        String raw = Fixtures.raw("pool-exhaustion", "threaddump.json");
        ThreadDumpAnalysis a = analyzer.analyze(Fixtures.json("pool-exhaustion", "threaddump.json"));
        String text = ThreadDumpSummarizer.summarize("shop", a, raw.length()).reference("/tmp/dump.json").render(800);

        assertThat(text.length()).isLessThanOrEqualTo(800 * 4);
        assertThat(raw.length()).isGreaterThan(text.length() * 50);
        assertThat(text).contains("POOL SATURATED", "checkout-worker", "Full data: /tmp/dump.json");
    }

    @Test
    void verdictOrderIsDeadlockThenPoolThenContention() {
        ToolResult deadlock = ThreadDumpSummarizer.summarize("shop",
                analyzer.analyze(Fixtures.json("deadlock", "threaddump.json")), 0);
        assertThat(deadlock.verdict()).startsWith("DEADLOCK: 2 threads");
    }
}
