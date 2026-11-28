package fixture.notify;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PagerConfig {
    /** Declared as the interface: the bean's class, as the bean model sees it, is Pager. */
    @Bean
    Pager vendorPager() {
        return new VendorPager();
    }
}
