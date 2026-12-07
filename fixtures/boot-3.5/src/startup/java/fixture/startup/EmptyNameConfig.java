package fixture.startup;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * {@code @Bean("")}: Framework 5.3 and 6.2 refuse the empty name when they register the bean (IllegalArgumentException:
 * Bean name must not be empty). Framework 7.0 on skips it and names the bean after its method.
 */
@Configuration(proxyBeanMethods = false)
public class EmptyNameConfig {
    @Bean("")
    String unnamed() {
        return "unnamed";
    }
}
