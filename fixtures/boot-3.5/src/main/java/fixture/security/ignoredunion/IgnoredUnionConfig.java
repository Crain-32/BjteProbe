package fixture.security.ignoredunion;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/**
 * ignoring() is one union across every WebSecurityCustomizer. GET /ignored-union/status is ignored by one customizer
 * and HEAD by another, so together they take every request IgnoredUnionController#status answers, and no chain sees it.
 * Read one ignore at a time, neither covers it, and a chain would wrongly be said to handle some of it.
 */
@Configuration
public class IgnoredUnionConfig {
    @Bean
    WebSecurityCustomizer ignoreUnionGet() {
        return web -> web.ignoring().requestMatchers(HttpMethod.GET, "/ignored-union/status");
    }

    @Bean
    WebSecurityCustomizer ignoreUnionHead() {
        return web -> web.ignoring().requestMatchers(HttpMethod.HEAD, "/ignored-union/status");
    }
}
