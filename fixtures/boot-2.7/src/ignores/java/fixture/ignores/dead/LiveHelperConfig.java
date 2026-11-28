package fixture.ignores.dead;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/** An unconditional customizer whose lambda calls IgnoreHelpers.live, and never IgnoreHelpers.dead. */
@Configuration
public class LiveHelperConfig {
    @Bean
    WebSecurityCustomizer liveHelper() {
        return web -> IgnoreHelpers.live(web);
    }
}
