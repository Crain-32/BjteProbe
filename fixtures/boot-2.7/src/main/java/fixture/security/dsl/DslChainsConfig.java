package fixture.security.dsl;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A custom DSL applied with apply(dsl) (with(..) came in 6.2), and a configurer the grammar doesn't know in its
 * no-argument form: requiresChannel() returns a registry, which must not be read as HttpSecurity, so the trace stops
 * there and says so.
 */
@Configuration
public class DslChainsConfig {
    @Bean
    @Order(6)
    SecurityFilterChain dslChain(HttpSecurity http) throws Exception {
        http.antMatcher("/dsl/**")
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .apply(new AuditDsl()).level("high");
        return http.build();
    }

    @Bean
    @Order(7)
    SecurityFilterChain channelChain(HttpSecurity http) throws Exception {
        http.antMatcher("/secure/**")
                .requiresChannel().anyRequest().requiresSecure()
                .and()
                .httpBasic();
        return http.build();
    }
}
