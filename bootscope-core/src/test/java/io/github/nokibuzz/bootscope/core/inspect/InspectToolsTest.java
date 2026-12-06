package io.github.nokibuzz.bootscope.core.inspect;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nokibuzz.bootscope.core.Fixtures;
import io.github.nokibuzz.bootscope.core.output.Masker;
import io.github.nokibuzz.bootscope.core.output.ToolResult;
import java.util.List;
import org.junit.jupiter.api.Test;

class InspectToolsTest {

    @Test
    void migrationsAllApplied() {
        ToolResult r = Migrations.flyway("shop", Fixtures.json("healthy", "flyway.json"), 0);

        assertThat(r.verdict()).isEqualTo("All 3 Flyway migrations are applied.");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Latest applied: V3"));
    }

    @Test
    void migrationsPendingAboveTarget() {
        ToolResult r = Migrations.flyway("shop", Fixtures.json("pending-migration", "flyway.json"), 0);

        assertThat(r.verdict()).isEqualTo("1 of 3 Flyway migrations are not applied: ABOVE_TARGET.");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).contains("V3 add order discount"));
    }

    @Test
    void liquibaseSaysItCannotSeePendingChangeSets() {
        ToolResult r = Migrations.liquibase("shop", Fixtures.json("""
                {"contexts":{"app":{"liquibaseBeans":{"liquibase":{"changeSets":[
                  {"id":"1","author":"dev","changeLog":"db/changelog.yaml","execType":"EXECUTED","dateExecuted":"2026-12-01T10:00:00Z"},
                  {"id":"2","author":"dev","changeLog":"db/changelog.yaml","execType":"FAILED"}]}}}}}
                """), 0);

        assertThat(r.verdict()).isEqualTo("1 of 2 Liquibase migrations are not applied: FAILED.");
        assertThat(r.lines()).last().asString().contains("cannot show pending");
    }

    @Test
    void mappingsFilterByPathOrController() {
        ToolResult r = HttpMappings.summarize("shop", Fixtures.json("healthy", "mappings.json"), "/api/orders", 0);

        assertThat(r.verdict()).startsWith("2 of ");
        assertThat(r.lines()).containsExactly("GET /api/orders/count -> OrderController.count",
                "POST /api/orders -> OrderController.place");
    }

    @Test
    void loggersShowRootAndExplicitLevelsOrAFilteredView() {
        ToolResult all = Loggers.summarize("shop", Fixtures.json("healthy", "loggers.json"), List.of(), 0);
        ToolResult filtered = Loggers.summarize("shop", Fixtures.json("healthy", "loggers.json"),
                List.of("io.github.nokibuzz.faultyshop.shop"), 0);

        assertThat(all.lines()).anySatisfy(l -> assertThat(l).startsWith("ROOT: INFO"));
        assertThat(filtered.lines()).anySatisfy(l -> assertThat(l).startsWith("io.github.nokibuzz.faultyshop.shop"));
    }

    @Test
    void scheduledTasksWithLastRun() {
        ToolResult r = ScheduledTasks.summarize("shop", Fixtures.json("healthy", "scheduledtasks.json"), Masker.defaults(), 0);

        assertThat(r.verdict()).contains("2 scheduled task(s)");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("BackgroundJobs.reportOrderStats: fixed rate 30000 ms"));
    }

    @Test
    void scheduledTaskFailureIsReportedWithAScrubbedMessage() {
        ToolResult r = ScheduledTasks.summarize("shop", Fixtures.json("""
                {"cron":[{"runnable":{"target":"com.example.Jobs.sync"},"expression":"0 * * * * *",
                  "lastExecution":{"status":"ERROR","time":"2026-12-06T10:00:00Z",
                    "exception":{"type":"java.lang.IllegalStateException","message":"login failed password=hunter2"}}}]}
                """), Masker.defaults(), 0);

        assertThat(r.verdict()).isEqualTo("1 of 1 scheduled task(s) failed on their last run.");
        assertThat(r.lines().get(0)).contains("IllegalStateException").doesNotContain("hunter2");
    }

    @Test
    void appInfoWithBuildAndSbom() {
        ToolResult r = AppInfo.summarize("shop", Fixtures.json("healthy", "info.json"),
                Fixtures.json("healthy", "sbom_application.json"), Masker.defaults(), 0);

        assertThat(r.verdict()).startsWith("faulty-shop (demo) 0.1.0-SNAPSHOT");
        assertThat(r.lines()).anySatisfy(l -> assertThat(l).startsWith("Key dependencies (SBOM): ")
                .contains("spring-boot 4.2.0").contains("kafka-clients"));
    }
}
