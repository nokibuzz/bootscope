package io.github.nokibuzz.faultyshop.shop;

import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ShopController {

    private static final Logger log = LoggerFactory.getLogger(ShopController.class);

    private final CheckoutService checkout;
    private final InventoryService inventory;

    public ShopController(CheckoutService checkout, InventoryService inventory) {
        this.checkout = checkout;
        this.inventory = inventory;
    }

    @PostMapping("/api/checkout")
    public ResponseEntity<Map<String, String>> checkout(@RequestParam(defaultValue = "1999") long cents)
            throws InterruptedException {
        try {
            String auth = checkout.checkout(cents);
            return ResponseEntity.ok(Map.of("status", "paid", "authorization", auth));
        } catch (RejectedExecutionException e) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("status", "busy"));
        } catch (TimeoutException e) {
            return ResponseEntity.status(HttpStatus.GATEWAY_TIMEOUT).body(Map.of("status", "payment timeout"));
        } catch (ExecutionException e) {
            log.error("Payment authorization failed", e.getCause());
            return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("status", "payment failed"));
        }
    }

    @GetMapping("/api/stock")
    public Map<String, Integer> stock() {
        return inventory.stockLevels();
    }
}
