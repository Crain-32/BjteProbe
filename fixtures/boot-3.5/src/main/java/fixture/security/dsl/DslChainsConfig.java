package fixture.security.dsl;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A custom DSL applied with with(dsl, customizer) (Security 6.2 on), and a configurer the grammar doesn't know in its
 * no-argument form: requiresChannel() returns a registry, which must not be read as HttpSecurity, so the trace stops
 * there and says so.
 */
@Configuration
public class DslChainsConfig {
    @Bean
    @Order(6)
    SecurityFilterChain dslChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/dsl/**")
                .with(new AuditDsl(), dsl -> dsl.level("high"))
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    @Bean
    @Order(7)
    @SuppressWarnings("removal")
    SecurityFilterChain channelChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/secure/**")
                .requiresChannel().anyRequest().requiresSecure()
                .and()
                .httpBasic();
        return http.build();
    }
}
