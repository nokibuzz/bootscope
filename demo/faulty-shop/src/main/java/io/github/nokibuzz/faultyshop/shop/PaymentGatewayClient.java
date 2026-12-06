package io.github.nokibuzz.faultyshop.shop;

import java.net.ConnectException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.stereotype.Component;

/**
 * Stand-in for a remote payment gateway. Normally it answers in about 20 ms.
 * <ul>
 *   <li>{@link #setHang}: blocks for 60 s, like a call without a timeout (fault 3).</li>
 *   <li>{@link #setDown}: refuses connections (fault 7).</li>
 * </ul>
 */
@Component
public class PaymentGatewayClient {

    /** Synthetic demo endpoint. The embedded password exists to show that Bootscope masks it. */
    public static final String ENDPOINT = "https://shop-svc:Demo-Pa55word-123@payments.internal:8443/v2/authorize";

    private final AtomicBoolean hang = new AtomicBoolean(false);
    private final AtomicBoolean down = new AtomicBoolean(false);

    public String authorize(String orderId, long cents) throws Exception {
        if (down.get()) {
            throw new ConnectException("Connection refused: payments.internal:8443");
        }
        Thread.sleep(hang.get() ? 60_000 : 20);
        return "auth-" + orderId;
    }

    public void setHang(boolean on) {
        hang.set(on);
    }

    public void setDown(boolean on) {
        down.set(on);
    }

    public boolean isDown() {
        return down.get();
    }
}
