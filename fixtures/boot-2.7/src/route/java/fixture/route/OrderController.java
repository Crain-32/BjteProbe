package fixture.route;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The endpoints: cached, uncached, self-call, two routes to the same cache, and recursion. */
@RestController
public class OrderController {
    private final OrderService service;

    public OrderController(OrderService service) {
        this.service = service;
    }

    /** Reads through the cache. */
    @GetMapping("/orders/{id}")
    public Order cached(@PathVariable("id") Long id) {
        return service.cached(id);
    }

    /** Reads without a cache. */
    @GetMapping("/orders/{id}/fresh")
    public Order fresh(@PathVariable("id") Long id) {
        return service.uncached(id);
    }

    /** Reaches the cached method by a self-call the proxy doesn't advise. */
    @GetMapping("/orders/{id}/self")
    public Order self(@PathVariable("id") Long id) {
        return service.viaSelf(id);
    }

    /** Two routes between the same ends, both through a cached call. */
    @GetMapping("/orders/{id}/either")
    public Order either(@PathVariable("id") Long id, @RequestParam("code") String code) {
        if (code.isEmpty()) {
            return service.cached(id);
        }
        return service.cachedByCode(code);
    }

    /** Reads under direct recursion. */
    @GetMapping("/orders/{id}/walk")
    public Order walk(@PathVariable("id") Long id) {
        return service.walk(id, 3);
    }

    /** Reads under mutual recursion. */
    @GetMapping("/orders/{id}/ping")
    public Order ping(@PathVariable("id") Long id) {
        return service.ping(id, 2);
    }

    /** Reads a total under recursion through three methods. */
    @GetMapping("/orders/{id}/cycle")
    public long cycle(@PathVariable("id") Long id) {
        return service.cycle1(id, 3);
    }
}
