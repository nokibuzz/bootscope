package io.github.nokibuzz.faultyshop.jobs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Normal scheduled jobs, so scheduled_tasks has something to show. */
@Component
public class BackgroundJobs {

    private static final Logger log = LoggerFactory.getLogger(BackgroundJobs.class);

    private final JdbcTemplate jdbc;

    public BackgroundJobs(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(fixedRate = 30_000, initialDelay = 5_000)
    public void reportOrderStats() {
        Long n = jdbc.queryForObject("SELECT coalesce(sum(orders), 0) FROM order_stats", Long.class);
        log.info("Order stats: {} orders counted", n);
    }

    @Scheduled(cron = "0 */5 * * * *")
    public void purgeAbandonedCarts() {
        log.info("Purged abandoned carts");
    }
}
