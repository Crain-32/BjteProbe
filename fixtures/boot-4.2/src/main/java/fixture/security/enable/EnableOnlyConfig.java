package fixture.security.enable;

import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;

/**
 * Only @EnableWebSecurity, no @Configuration: Security 5.x meta-annotates it with @Configuration, so this is a
 * configuration class there; from 6.0 it isn't, and its @Bean methods are not processed in full configuration mode.
 */
@EnableWebSecurity
public class EnableOnlyConfig {
    @Bean
    public String securityMarker() {
        return "marker";
    }
}
