package io.github.nokibuzz.faultyshop.orders;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class OrderController {

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    @PostMapping("/api/orders")
    public Map<String, Object> place(@RequestParam(defaultValue = "sku-1") String sku,
                                     @RequestParam(defaultValue = "1") int qty) {
        return orders.place(sku, qty);
    }

    @GetMapping("/api/orders/count")
    public Map<String, Object> count() {
        return Map.of("orders", orders.count());
    }
}
