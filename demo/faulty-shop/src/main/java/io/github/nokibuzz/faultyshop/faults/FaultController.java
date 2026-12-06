package io.github.nokibuzz.faultyshop.faults;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Switches faults on and off. This is the demo's "chaos" control. The agent under evaluation is not
 * told about it.
 */
@RestController
@RequestMapping("/faults")
public class FaultController {

    /** Fault number from the brief -> name. */
    static final Map<Integer, String> FAULTS = new LinkedHashMap<>();

    static {
        FAULTS.put(1, "memory-leak");
        FAULTS.put(2, "deadlock");
        FAULTS.put(3, "thread-pool-exhaustion");
        FAULTS.put(4, "slow-consumer");
        FAULTS.put(5, "pending-migration");
        FAULTS.put(6, "connection-leak");
        FAULTS.put(7, "downstream-down");
        FAULTS.put(8, "wrong-property");
        FAULTS.put(9, "error-storm");
        FAULTS.put(10, "gc-pressure");
    }

    private final Faults faults;
    private final Set<String> active = ConcurrentHashMap.newKeySet();

    public FaultController(Faults faults, Environment env) {
        this.faults = faults;
        if (env.matchesProfiles("pending-migration")) {
            active.add("pending-migration");
        }
    }

    @GetMapping
    public Map<String, Object> list() {
        return Map.of("available", FAULTS, "active", Set.copyOf(active),
                "note", "pending-migration is a profile: start the app with --spring.profiles.active=pending-migration");
    }

    @PostMapping("/{fault}")
    public ResponseEntity<Map<String, Object>> enable(@PathVariable String fault) {
        if (active.contains(fault)) {
            return ResponseEntity.ok(Map.of("enabled", fault, "note", "already active"));
        }
        switch (fault) {
            case "memory-leak" -> faults.memoryLeak();
            case "deadlock" -> faults.deadlock();
            case "thread-pool-exhaustion" -> faults.threadPoolExhaustion();
            case "slow-consumer" -> faults.slowConsumer();
            case "connection-leak" -> faults.connectionLeak();
            case "downstream-down" -> faults.downstreamDown();
            case "wrong-property" -> faults.wrongProperty();
            case "error-storm" -> faults.errorStorm();
            case "gc-pressure" -> faults.gcPressure();
            case "pending-migration" -> {
                return ResponseEntity.badRequest().body(Map.of("error",
                        "pending-migration is a profile: restart with --spring.profiles.active=pending-migration"));
            }
            default -> {
                return ResponseEntity.badRequest().body(Map.of("error", "unknown fault", "available", List.copyOf(FAULTS.values())));
            }
        }
        active.add(fault);
        return ResponseEntity.ok(Map.of("enabled", fault));
    }

    @DeleteMapping("/{fault}")
    public ResponseEntity<Map<String, Object>> disable(@PathVariable String fault) {
        try {
            faults.reset(fault);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(409).body(Map.of("error", e.getMessage()));
        } catch (Exception e) {
            return ResponseEntity.internalServerError().body(Map.of("error", e.toString()));
        }
        active.remove(fault);
        return ResponseEntity.ok(Map.of("disabled", fault));
    }
}
