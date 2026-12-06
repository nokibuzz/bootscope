package io.github.nokibuzz.faultyshop.orders;

import java.util.concurrent.atomic.AtomicBoolean;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.stereotype.Component;

/** Counts orders per SKU. With fault 4 on, each record takes 300 ms, so consumer lag grows. */
@Component
public class OrderStatsConsumer {

    private final JdbcTemplate jdbc;
    private final AtomicBoolean slow = new AtomicBoolean(false);

    public OrderStatsConsumer(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Bean
    static NewTopic orderEventsTopic() {
        return TopicBuilder.name(OrderService.TOPIC).partitions(3).replicas(1).build();
    }

    @KafkaListener(id = "order-stats", topics = OrderService.TOPIC)
    public void onEvent(ConsumerRecord<String, String> record) throws InterruptedException {
        if (slow.get()) {
            Thread.sleep(300); // simulated enrichment call that became slow
        }
        jdbc.update("INSERT INTO order_stats (sku, orders) VALUES (?, 1) "
                + "ON CONFLICT (sku) DO UPDATE SET orders = order_stats.orders + 1", record.key());
    }

    public void setSlow(boolean on) {
        slow.set(on);
    }
}
