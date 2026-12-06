package io.github.nokibuzz.faultyshop.shop;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.jvm.ExecutorServiceMetrics;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.stereotype.Service;

/** Checkout runs payment authorization on a bounded pool of 8 threads with a queue of 50. */
@Service
public class CheckoutService {

    private final PaymentGatewayClient gateway;
    private final ThreadPoolExecutor pool;

    public CheckoutService(PaymentGatewayClient gateway, MeterRegistry registry) {
        this.gateway = gateway;
        AtomicInteger n = new AtomicInteger();
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "checkout-worker-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        };
        this.pool = new ThreadPoolExecutor(8, 8, 60, TimeUnit.SECONDS, new ArrayBlockingQueue<>(50), factory,
                new ThreadPoolExecutor.AbortPolicy());
        new ExecutorServiceMetrics(pool, "checkout", List.of()).bindTo(registry);
    }

    public Future<String> checkout(long cents) {
        String orderId = UUID.randomUUID().toString().substring(0, 8);
        return pool.submit(() -> gateway.authorize(orderId, cents));
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
    }
}
