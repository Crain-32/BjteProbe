package fixture.route;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

/** The repository reads, behind a cache, around it, through a self-call, and under recursion. */
@Service
public class OrderService {
    private final OrderRepository orders;

    public OrderService(OrderRepository orders) {
        this.orders = orders;
    }

    /** A cached read: a caller through the proxy reads the repository only on a miss. */
    @Cacheable("orders")
    public Order cached(Long id) {
        return orders.findById(id);
    }

    /** A second cached read, by code. */
    @Cacheable("codes")
    public Order cachedByCode(String code) {
        return orders.findByCode(code);
    }

    /** An uncached read: no cache on the path. */
    public Order uncached(Long id) {
        return orders.findById(id);
    }

    /** A self-call to a cached method: the Spring proxy doesn't advise it, so the cache is bypassed. */
    public Order viaSelf(Long id) {
        return cached(id);
    }

    /** Direct recursion ending in a repository read. */
    public Order walk(Long id, int depth) {
        if (depth == 0) {
            return orders.findById(id);
        }
        return walk(id, depth - 1);
    }

    /** Mutual recursion (with pong) ending in a repository read. */
    public Order ping(Long id, int n) {
        if (n == 0) {
            return orders.findById(id);
        }
        return pong(id, n - 1);
    }

    /** The other half of the mutual recursion. */
    public Order pong(Long id, int n) {
        return ping(id, n);
    }

    /** Recursion through three methods, reading an order's total inside it. */
    public long cycle1(Long id, int n) {
        if (n == 0) {
            return orders.findById(id).getTotal();
        }
        return cycle2(id, n - 1);
    }

    /** The second of the three. */
    public long cycle2(Long id, int n) {
        return cycle3(id, n);
    }

    /** The third, back to the first. */
    public long cycle3(Long id, int n) {
        return cycle1(id, n);
    }
}
