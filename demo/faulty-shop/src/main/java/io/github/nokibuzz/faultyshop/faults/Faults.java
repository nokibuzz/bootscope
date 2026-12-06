package io.github.nokibuzz.faultyshop.faults;

import io.github.nokibuzz.faultyshop.orders.OrderStatsConsumer;
import io.github.nokibuzz.faultyshop.shop.InventoryService;
import io.github.nokibuzz.faultyshop.shop.PaymentGatewayClient;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.stereotype.Component;

/**
 * The fault implementations. Each fault imitates a real production problem. Thread and class names
 * are ordinary business names, so the agent under evaluation gets no hint from them.
 */
@Component
public class Faults {

    private static final Logger log = LoggerFactory.getLogger(Faults.class);
    static final String OVERRIDE_SOURCE = "file:/etc/faulty-shop/overrides.properties";

    private final InventoryService inventory;
    private final PaymentGatewayClient gateway;
    private final OrderStatsConsumer consumer;
    private final DataSource dataSource;
    private final ConfigurableEnvironment env;
    private final List<Thread> threads = new ArrayList<>();

    /** Fault 1: the "catalog cache" that never evicts. */
    static final List<byte[]> CATALOG_CACHE = new ArrayList<>();
    /** Fault 6: connections that the "report export" never closes. */
    static final List<Connection> LEAKED = new ArrayList<>();

    public Faults(InventoryService inventory, PaymentGatewayClient gateway, OrderStatsConsumer consumer,
                  DataSource dataSource, ConfigurableEnvironment env) {
        this.inventory = inventory;
        this.gateway = gateway;
        this.consumer = consumer;
        this.dataSource = dataSource;
        this.env = env;
    }

    /** Fault 1: an unbounded cache. Growth stops at 92% of max heap so the demo JVM does not crash. */
    void memoryLeak() {
        loop("catalog-refresh", 100, () -> {
            MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
            if (heap.getMax() > 0 && (double) heap.getUsed() / heap.getMax() < 0.92) {
                synchronized (CATALOG_CACHE) {
                    CATALOG_CACHE.add(new byte[1024 * 1024]);
                }
            }
        });
    }

    /** Fault 2: two business threads take the same two monitors in opposite order. */
    void deadlock() {
        start("order-reservation", () -> inventory.reserve("sku-1", 1, 200));
        start("price-sync", () -> inventory.reprice("sku-1", 1899, 200));
    }

    /** Fault 3: the payment gateway hangs. With traffic, the checkout pool fills up. */
    void threadPoolExhaustion() {
        gateway.setHang(true);
    }

    /** Fault 4: the stats consumer becomes slow, so lag grows while orders keep coming. */
    void slowConsumer() {
        consumer.setSlow(true);
    }

    /** Fault 6: a background export borrows a connection every second and never returns it. */
    void connectionLeak() {
        loop("report-export", 1000, () -> {
            Connection c = dataSource.getConnection();
            c.createStatement().execute("SELECT count(*) FROM orders");
            synchronized (LEAKED) {
                LEAKED.add(c);
            }
        });
    }

    /** Fault 7: the payment gateway refuses connections. Health turns DOWN. */
    void downstreamDown() {
        gateway.setDown(true);
    }

    /**
     * Fault 8: an override file that nobody remembers sets the checkout timeout to 5 ms. It wins over
     * application.properties, so checkouts time out.
     */
    void wrongProperty() {
        env.getPropertySources().addFirst(new MapPropertySource(OVERRIDE_SOURCE,
                Map.of("shop.checkout.timeout-ms", "5", "shop.region", "eu-west")));
    }

    /** Fault 9: a sync job fails for every SKU it does not know, about 100 times per second. */
    void errorStorm() {
        loop("inventory-sync", 10, () -> {
            int sku = ThreadLocalRandom.current().nextInt(400, 499);
            int warehouse = ThreadLocalRandom.current().nextInt(1, 4);
            log.error("Inventory sync failed for sku-" + sku,
                    new InventorySyncException("SKU sku-" + sku + " not found in warehouse WH-" + warehouse));
        });
    }

    /**
     * Fault 10: image resizing keeps a rolling window of buffers for about a second. The buffers live
     * long enough to survive young collections, so the old generation churns too. Nothing leaks, but
     * GC runs constantly.
     */
    void gcPressure() {
        for (int i = 1; i <= 2; i++) {
            java.util.ArrayDeque<byte[]> window = new java.util.ArrayDeque<>();
            loop("image-resizer-" + i, 0, () -> {
                window.addLast(new byte[256 * 1024]);
                if (window.size() > 40) {
                    window.pollFirst();
                }
            });
        }
    }

    /** Undoes the faults that can be undone at runtime. Deadlock and pending migration need a restart. */
    void reset(String fault) throws Exception {
        switch (fault) {
            case "memory-leak" -> {
                stopThreads("catalog-refresh");
                synchronized (CATALOG_CACHE) {
                    CATALOG_CACHE.clear();
                }
            }
            case "thread-pool-exhaustion" -> gateway.setHang(false);
            case "slow-consumer" -> consumer.setSlow(false);
            case "connection-leak" -> {
                stopThreads("report-export");
                synchronized (LEAKED) {
                    for (Connection c : LEAKED) {
                        c.close();
                    }
                    LEAKED.clear();
                }
            }
            case "downstream-down" -> gateway.setDown(false);
            case "wrong-property" -> env.getPropertySources().remove(OVERRIDE_SOURCE);
            case "error-storm" -> stopThreads("inventory-sync");
            case "gc-pressure" -> stopThreads("image-resizer");
            default -> throw new IllegalArgumentException(fault + " cannot be undone at runtime; restart the app");
        }
    }

    private interface Step {
        void run() throws Exception;
    }

    private void loop(String name, long sleepMillis, Step step) {
        start(name, () -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    step.run();
                } catch (InterruptedException e) {
                    return;
                } catch (Exception e) {
                    log.warn("{} step failed: {}", name, e.toString());
                }
                if (sleepMillis > 0) {
                    Thread.sleep(sleepMillis);
                }
            }
        });
    }

    private void start(String name, Step body) {
        Thread t = Thread.ofPlatform().daemon().name(name).start(() -> {
            try {
                body.run();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                log.warn("{} stopped: {}", name, e.toString());
            }
        });
        synchronized (threads) {
            threads.add(t);
        }
    }

    private void stopThreads(String prefix) {
        synchronized (threads) {
            threads.removeIf(t -> {
                if (t.getName().startsWith(prefix)) {
                    t.interrupt();
                    return true;
                }
                return false;
            });
        }
    }

    /** Domain exception of the inventory sync job. */
    static final class InventorySyncException extends RuntimeException {
        InventorySyncException(String message) {
            super(message);
        }
    }
}
