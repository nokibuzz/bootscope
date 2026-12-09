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
    void blockedThreadsThatClearWithinTheSampleAreNotSuspicious() {
        Map<String, tools.jackson.databind.JsonNode> map = new java.util.HashMap<>();
        map.put("jvm.threads.live", m("VALUE", "56"));
        map.put(MetricsSnapshot.THREADS_BLOCKED.key(), m("VALUE", "2"));
        map.put(MetricsSnapshot.secondSampleKey(MetricsSnapshot.THREADS_BLOCKED), m("VALUE", "0"));
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(map), 0);

        assertThat(r.verdict()).isEqualTo("No vital sign looks suspicious.");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l)
                .contains("2 BLOCKED").contains("(0 BLOCKED 2 s later)").endsWith("-> ok"));
    }

    @Test
    void blockedThreadsThatStayAreSuspicious() {
        Map<String, tools.jackson.databind.JsonNode> map = new java.util.HashMap<>();
        map.put("jvm.threads.live", m("VALUE", "56"));
        map.put(MetricsSnapshot.THREADS_BLOCKED.key(), m("VALUE", "3"));
        map.put(MetricsSnapshot.secondSampleKey(MetricsSnapshot.THREADS_BLOCKED), m("VALUE", "4"));
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(map), 0);

        assertThat(r.verdict()).contains("threads");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).contains("(4 BLOCKED 2 s later)").contains("stay BLOCKED"));
    }

    @Test
    void aCpuSpikeThatEndsWithinTheSampleIsNotSuspicious() {
        Map<String, tools.jackson.databind.JsonNode> map = new java.util.HashMap<>();
        map.put("process.cpu.usage", m("VALUE", "1.0"));
        map.put(MetricsSnapshot.secondSampleKey(MetricsSnapshot.CPU), m("VALUE", "0.2"));
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(map), 0);

        assertThat(r.verdict()).isEqualTo("No vital sign looks suspicious.");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Process CPU: 100% (20% 2 s later)").endsWith("-> ok"));
    }

    @Test
    void cpuThatStaysHighIsSuspicious() {
        Map<String, tools.jackson.databind.JsonNode> map = new java.util.HashMap<>();
        map.put("process.cpu.usage", m("VALUE", "0.97"));
        map.put(MetricsSnapshot.secondSampleKey(MetricsSnapshot.CPU), m("VALUE", "0.95"));
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(map), 0);

        assertThat(r.verdict()).contains("cpu");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).contains("CPU stays above 90%"));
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

    @Test
    void connectionLeakShowsThreadsWaitingForTheDbPool() {
        ToolResult r = MetricsSnapshot.summarize("shop", Fixtures.metrics("connection-leak"), 0);

        assertThat(r.verdict()).contains("db pool");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("DB pool (Hikari): 10 active of 10").contains("SUSPICIOUS"));
    }

    @Test
    void memoryLeakShowsHighHeap() {
        ToolResult r = MetricsSnapshot.summarize("shop", Fixtures.metrics("memory-leak"), 0);

        assertThat(r.verdict()).contains("heap");
    }

    private static tools.jackson.databind.JsonNode m(String... statValue) {
        StringBuilder sb = new StringBuilder("{\"measurements\":[");
        for (int i = 0; i < statValue.length; i += 2) {
            sb.append(i == 0 ? "" : ",").append("{\"statistic\":\"").append(statValue[i]).append("\",\"value\":")
                    .append(statValue[i + 1]).append("}");
        }
        return Fixtures.json(sb.append("]}").toString());
    }

    @Test
    void memoryThatStaysAfterGcIsFlaggedEvenWhenHeapUseLooksFine() {
        Map<String, tools.jackson.databind.JsonNode> map = new java.util.HashMap<>();
        map.put("jvm.memory.used?area:heap", m("VALUE", String.valueOf(300L * 1024 * 1024)));
        map.put("jvm.memory.max?area:heap", m("VALUE", String.valueOf(400L * 1024 * 1024)));
        map.put("jvm.gc.live.data.size", m("VALUE", String.valueOf(320L * 1024 * 1024)));
        map.put("jvm.gc.max.data.size", m("VALUE", String.valueOf(400L * 1024 * 1024)));
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(map), 0);

        assertThat(r.verdict()).contains("memory retained after GC").doesNotContain("heap,");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l)
                .startsWith("Live data after GC: 320 MiB of 400 MiB (80%) -> SUSPICIOUS"));
    }

    @Test
    void noOldGenerationCollectionYetIsNotALeak() {
        Map<String, tools.jackson.databind.JsonNode> map = new java.util.HashMap<>();
        map.put("jvm.gc.live.data.size", m("VALUE", "0"));
        map.put("jvm.gc.max.data.size", m("VALUE", String.valueOf(400L * 1024 * 1024)));
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(map), 0);

        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Live data after GC: not measured yet"));
        assertThat(r.verdict()).doesNotContain("memory retained");
    }

    @Test
    void recentGcRateComesFromTwoSamples() {
        Map<String, tools.jackson.databind.JsonNode> map = new java.util.HashMap<>();
        map.put("jvm.gc.pause", m("COUNT", "1000", "TOTAL_TIME", "5.0", "MAX", "0.065"));
        map.put("jvm.gc.pause#2", m("COUNT", "1109", "TOTAL_TIME", "5.4", "MAX", "0.065"));
        map.put("jvm.gc.memory.allocated", m("COUNT", "0"));
        map.put("jvm.gc.memory.allocated#2", m("COUNT", String.valueOf(2L * 1024 * 1024 * 1024)));
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(map), 0);

        assertThat(r.verdict()).contains("gc");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l)
                .startsWith("GC (last 2 s): 54.50 pauses/s, 20% of wall time in pauses, allocating 1024 MiB/s"));
    }

    @Test
    void aStuckKafkaConsumerIsVisibleThroughThePollGapEvenWhenLagLooksFine() {
        Map<String, tools.jackson.databind.JsonNode> map = new java.util.HashMap<>();
        map.put("kafka.consumer.fetch.manager.records.lag.max", Fixtures.json(
                "{\"measurements\":[{\"statistic\":\"VALUE\",\"value\":\"NaN\"}],"
                        + "\"availableTags\":[{\"tag\":\"topic\",\"values\":[\"orders\"]},{\"tag\":\"partition\",\"values\":[\"0\",\"1\"]}]}"));
        map.put("kafka.consumer.fetch.manager.records.lag.max?topic:orders&partition:0", m("VALUE", "0"));
        map.put("kafka.consumer.fetch.manager.records.lag.max?topic:orders&partition:1", m("VALUE", "12"));
        map.put("kafka.consumer.last.poll.seconds.ago", m("VALUE", "20"));
        ToolResult r = MetricsSnapshot.summarize("shop", new MetricValues(map), 0);

        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Kafka consumer lag (max records): 12 on orders/1 -> ok"));
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Kafka consumer polling: last poll 20 s ago").contains("SUSPICIOUS"));
        assertThat(r.verdict()).contains("kafka polling");
    }

    @Test
    void phaseTwoReadsEachKafkaPartition() {
        Map<String, tools.jackson.databind.JsonNode> map = Map.of("kafka.consumer.fetch.manager.records.lag.max", Fixtures.json(
                "{\"measurements\":[],\"availableTags\":[{\"tag\":\"topic\",\"values\":[\"orders\"]},"
                        + "{\"tag\":\"partition\",\"values\":[\"0\",\"1\"]}]}"));

        assertThat(MetricsSnapshot.phaseTwo(new MetricValues(map))).extracting(MetricQuery::key).containsExactly(
                "kafka.consumer.fetch.manager.records.lag.max?topic:orders&partition:0",
                "kafka.consumer.fetch.manager.records.lag.max?topic:orders&partition:1");
    }
}
