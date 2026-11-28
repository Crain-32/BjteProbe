package fixture.security.ignoring;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/** Requests no filter chain sees: WebSecurity.ignoring(), through a WebSecurityCustomizer bean. */
@Configuration
public class IgnoringConfig {
    @Bean
    WebSecurityCustomizer ignoreStatic() {
        return web -> web.ignoring()
                .requestMatchers("/static/**", "/favicon.ico")
                .requestMatchers(HttpMethod.GET, "/status");
    }
}
