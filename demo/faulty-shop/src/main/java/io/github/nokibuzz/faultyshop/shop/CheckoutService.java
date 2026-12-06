package io.github.nokibuzz.faultyshop.shop;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.jvm.ExecutorServiceMetrics;
import jakarta.annotation.PreDestroy;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Service;

/**
 * Checkout runs payment authorization on a bounded pool of 8 threads with a queue of 50. It waits at
 * most {@code shop.checkout.timeout-ms} for the result. The value is read on every call, so a new
 * property source takes effect at once (fault 8).
 */
@Service
public class CheckoutService {

    private static final Logger log = LoggerFactory.getLogger(CheckoutService.class);

    private final PaymentGatewayClient gateway;
    private final Environment env;
    private final ThreadPoolExecutor pool;

    public CheckoutService(PaymentGatewayClient gateway, Environment env, MeterRegistry registry) {
        this.gateway = gateway;
        this.env = env;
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

    public String checkout(long cents) throws InterruptedException, ExecutionException, TimeoutException {
        String orderId = UUID.randomUUID().toString().substring(0, 8);
        Future<String> f = pool.submit(() -> gateway.authorize(orderId, cents));
        long timeout = env.getProperty("shop.checkout.timeout-ms", Long.class, 2000L);
        try {
            return f.get(timeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            f.cancel(true);
            log.warn("Checkout {} timed out after {} ms waiting for payment authorization", orderId, timeout);
            throw e;
        }
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
    }
}
