package io.github.nokibuzz.faultyshop.faults;

import io.github.nokibuzz.faultyshop.shop.InventoryService;
import io.github.nokibuzz.faultyshop.shop.PaymentGatewayClient;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Switches faults on. This endpoint is the demo's "chaos" control; the agent under evaluation is not
 * told about it.
 */
@RestController
@RequestMapping("/faults")
public class FaultController {

    static final List<String> FAULTS = List.of("deadlock", "thread-pool-exhaustion");

    private final InventoryService inventory;
    private final PaymentGatewayClient gateway;
    private final Set<String> active = ConcurrentHashMap.newKeySet();

    public FaultController(InventoryService inventory, PaymentGatewayClient gateway) {
        this.inventory = inventory;
        this.gateway = gateway;
    }

    @GetMapping
    public Map<String, Object> list() {
        return Map.of("available", FAULTS, "active", Set.copyOf(active));
    }

    @PostMapping("/{fault}")
    public ResponseEntity<Map<String, Object>> enable(@PathVariable String fault) {
        switch (fault) {
            case "deadlock" -> startDeadlock();
            case "thread-pool-exhaustion" -> startPoolExhaustion();
            default -> {
                return ResponseEntity.badRequest().body(Map.of("error", "unknown fault", "available", FAULTS));
            }
        }
        active.add(fault);
        return ResponseEntity.ok(Map.of("enabled", fault));
    }

    @DeleteMapping("/{fault}")
    public ResponseEntity<Map<String, Object>> disable(@PathVariable String fault) {
        if (fault.equals("deadlock")) {
            return ResponseEntity.status(409).body(Map.of("error", "a deadlock cannot be undone; restart the app"));
        }
        if (fault.equals("thread-pool-exhaustion")) {
            gateway.setHang(false);
        }
        active.remove(fault);
        return ResponseEntity.ok(Map.of("disabled", fault));
    }

    /** Fault 2: two business threads take the same two monitors in opposite order. */
    private void startDeadlock() {
        Thread a = new Thread(() -> {
            try {
                inventory.reserve("sku-1", 1, 200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "order-reservation");
        Thread b = new Thread(() -> {
            try {
                inventory.reprice("sku-1", 1899, 200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }, "price-sync");
        a.setDaemon(true);
        b.setDaemon(true);
        a.start();
        b.start();
        // Later stock requests also block behind the deadlocked stock lock.
    }

    /**
     * Fault 3: the payment gateway hangs, like a downstream call without a timeout. With traffic
     * running ({@code traffic.sh}), the 8 checkout workers fill up, then the queue, then request
     * threads wait and finally requests get 503.
     */
    private void startPoolExhaustion() {
        gateway.setHang(true);
    }
}
