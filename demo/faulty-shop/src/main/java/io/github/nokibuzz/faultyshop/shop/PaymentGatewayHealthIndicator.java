package io.github.nokibuzz.faultyshop.shop;

import java.time.Instant;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;

/** Reports the payment gateway as a health component. DOWN while fault 7 is on. */
@Component("paymentGateway")
public class PaymentGatewayHealthIndicator implements HealthIndicator {

    private final PaymentGatewayClient gateway;
    private final Instant started = Instant.now();

    public PaymentGatewayHealthIndicator(PaymentGatewayClient gateway) {
        this.gateway = gateway;
    }

    @Override
    public Health health() {
        if (gateway.isDown()) {
            return Health.down()
                    .withDetail("endpoint", PaymentGatewayClient.ENDPOINT)
                    .withDetail("error", "java.net.ConnectException: Connection refused: payments.internal:8443")
                    .withDetail("lastSuccess", started.toString())
                    .build();
        }
        return Health.up().withDetail("endpoint", PaymentGatewayClient.ENDPOINT).build();
    }
}
