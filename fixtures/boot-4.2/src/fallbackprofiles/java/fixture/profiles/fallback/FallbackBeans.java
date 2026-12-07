package fixture.profiles.fallback;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/** One bean per profile that may apply when none is active. */
@Configuration(proxyBeanMethods = false)
public class FallbackBeans {
    @Bean
    @Profile("default")
    public String defaultBean() {
        return "default";
    }

    @Bean
    @Profile("dev")
    public String devBean() {
        return "dev";
    }
}
