package io.github.nokibuzz.faultyshop.orders;

import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

/** Places orders in PostgreSQL and publishes an event for the stats consumer. */
@Service
public class OrderService {

    public static final String TOPIC = "order-events";

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;

    public OrderService(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka) {
        this.jdbc = jdbc;
        this.kafka = kafka;
    }

    public Map<String, Object> place(String sku, int qty) {
        Long price = jdbc.queryForObject("SELECT price_cents FROM products WHERE sku = ?", Long.class, sku);
        long total = price * qty;
        // discount_cents arrives with migration V3.
        Long id = jdbc.queryForObject(
                "INSERT INTO orders (sku, qty, total_cents, discount_cents) VALUES (?, ?, ?, 0) RETURNING id",
                Long.class, sku, qty, total);
        kafka.send(TOPIC, sku, "{\"orderId\":" + id + ",\"sku\":\"" + sku + "\",\"qty\":" + qty + "}");
        return Map.of("orderId", id, "totalCents", total);
    }

    public long count() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM orders", Long.class);
        return n == null ? 0 : n;
    }
}
