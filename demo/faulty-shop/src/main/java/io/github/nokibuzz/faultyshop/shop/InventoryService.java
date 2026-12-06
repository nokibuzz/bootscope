package io.github.nokibuzz.faultyshop.shop;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Service;

/**
 * Stock and prices, guarded by two monitors. {@link #reserve} takes stock then price;
 * {@link #reprice} takes price then stock. Run both at the same time and they can deadlock (fault 2).
 */
@Service
public class InventoryService {

    /** Named lock classes so a thread dump shows what each monitor protects. */
    static final class StockLock {
    }

    static final class PriceLock {
    }

    private final StockLock stockLock = new StockLock();
    private final PriceLock priceLock = new PriceLock();
    private final Map<String, Integer> stock = new ConcurrentHashMap<>(Map.of("sku-1", 100, "sku-2", 40));
    private final Map<String, Long> pricesCents = new ConcurrentHashMap<>(Map.of("sku-1", 1999L, "sku-2", 4999L));

    public long reserve(String sku, int qty, long holdMillis) throws InterruptedException {
        synchronized (stockLock) {
            stock.merge(sku, -qty, Integer::sum);
            Thread.sleep(holdMillis); // simulated audit write while holding the stock lock
            synchronized (priceLock) {
                return pricesCents.getOrDefault(sku, 0L) * qty;
            }
        }
    }

    public void reprice(String sku, long newCents, long holdMillis) throws InterruptedException {
        synchronized (priceLock) {
            pricesCents.put(sku, newCents);
            Thread.sleep(holdMillis); // simulated cache refresh while holding the price lock
            synchronized (stockLock) {
                stock.putIfAbsent(sku, 0);
            }
        }
    }

    /** Reads stock under the stock lock, so stock requests hang behind a deadlocked reservation. */
    public Map<String, Integer> stockLevels() {
        synchronized (stockLock) {
            return Map.copyOf(stock);
        }
    }
}
