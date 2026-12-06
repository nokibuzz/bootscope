package io.github.nokibuzz.bootscope.core.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.Fixtures;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.Map;
import org.junit.jupiter.api.Test;

class MetricsSnapshotTest {

    @Test
    void healthyAppHasNothingSuspicious() {
        ToolResult r = MetricsSnapshot.summarize("shop", Fixtures.metrics("healthy"), 0);

        assertThat(r.verdict()).isEqualTo("No vital sign looks suspicious.");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Heap: "));
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Executor 'checkout'"));
    }

    @Test
    void flagsFullExecutorWithQueue() {
        ToolResult r = MetricsSnapshot.summarize("shop", Fixtures.metrics("pool-exhaustion"), 0);

        assertThat(r.verdict()).contains("executor checkout");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l)
                .contains("Executor 'checkout': 8 active of max 8").contains("SUSPICIOUS"));
    }

    @Test
    void flagsBlockedThreadsAndSuggestsThreadDump() {
        ToolResult r = MetricsSnapshot.summarize("shop", Fixtures.metrics("deadlock"), 0);

        assertThat(r.verdict()).contains("threads");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).contains("BLOCKED").contains("thread_dump_summary"));
    }

    @Test
    void saysWhichMetricsAreNotExposedInsteadOfGuessing() {
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(Map.of()), 0);

        assertThat(r.verdict()).isEqualTo("No vital sign looks suspicious.");
        assertThat(r.lines()).last().asString()
                .startsWith("Not exposed by this app:")
                .contains("jvm.memory.*", "hikaricp.*", "kafka consumer metrics");
    }

    @Test
    void phaseTwoAsksForEveryExecutor() {
        assertThat(MetricsSnapshot.phaseTwo(Fixtures.metrics("healthy")))
                .extracting(MetricQuery::key)
                .contains("executor.active?name:checkout", "executor.pool.max?name:checkout",
                        "executor.queued?name:checkout");
    }

    @Test
    void queryPathEncodesTags() {
        assertThat(MetricQuery.of("jvm.memory.used", "area:heap").path())
                .isEqualTo("/metrics/jvm.memory.used?tag=area%3Aheap");
    }
}
