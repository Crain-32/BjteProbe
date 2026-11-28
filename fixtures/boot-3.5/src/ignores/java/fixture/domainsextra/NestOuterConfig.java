package fixture.domainsextra;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/** Imported; its nested configuration's {@code @Bean} lambda ignores /domains-nest/**. */
@Configuration
public class NestOuterConfig {
    @Configuration
    public static class Inner {
        @Bean
        public WebSecurityCustomizer nest() {
            return web -> web.ignoring().requestMatchers("/domains-nest/**");
        }
    }
}
