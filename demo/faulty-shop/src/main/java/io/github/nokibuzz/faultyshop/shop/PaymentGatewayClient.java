package io.github.nokibuzz.faultyshop.shop;

import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

/**
 * Stand-in for a remote payment gateway. Normally it answers in about 20 ms. When {@link #hang} is
 * on, it blocks for 60 s, like a downstream call without a timeout (fault 3).
 */
@Component
public class PaymentGatewayClient {

    private final AtomicBoolean hang = new AtomicBoolean(false);

    public String authorize(String orderId, long cents) throws InterruptedException {
        Thread.sleep(hang.get() ? 60_000 : 20);
        return "auth-" + orderId;
    }

    public void setHang(boolean on) {
        hang.set(on);
    }
}
