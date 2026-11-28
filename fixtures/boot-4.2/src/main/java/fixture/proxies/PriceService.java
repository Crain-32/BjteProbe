package fixture.proxies;

import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Caching, enabled by ProxyConfig's @EnableCaching; quote is both cached and transactional. */
@Service
public class PriceService {
    @Cacheable("prices")
    public long price(String sku) {
        return sku.length();
    }

    @CacheEvict(value = "prices", allEntries = true)
    public void reset() {
        System.out.println("reset");
    }

    @Transactional(readOnly = true)
    @Cacheable("quotes")
    public long quote(String sku) {
        return sku.length() * 2L;
    }
}
