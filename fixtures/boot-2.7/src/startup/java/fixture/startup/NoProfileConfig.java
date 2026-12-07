package fixture.startup;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * {@code @Profile({})}: Spring requires at least one profile expression and refuses to start
 * ({@code IllegalArgumentException: Must specify at least one profile expression}), on every generation.
 */
@Configuration(proxyBeanMethods = false)
public class NoProfileConfig {
    @Bean
    @Profile({})
    String noProfile() {
        return "never";
    }
}
