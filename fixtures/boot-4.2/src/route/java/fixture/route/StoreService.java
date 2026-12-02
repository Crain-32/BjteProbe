package fixture.route;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;

/** A cached read through an inherited repository method. */
@Service
public class StoreService {
    private final OrderStore store;

    public StoreService(OrderStore store) {
        this.store = store;
    }

    @Cacheable("stored")
    public Order stored(Long id) {
        return store.findById(id).orElseThrow();
    }
}
