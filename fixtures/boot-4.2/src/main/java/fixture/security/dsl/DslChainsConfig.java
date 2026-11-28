package fixture.security.dsl;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A custom DSL applied with with(dsl, customizer) (Security 6.2 on). Security 7 has no no-argument configurers, so
 * the second chain configures HTTPS redirects with a customizer.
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
    SecurityFilterChain channelChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/secure/**")
                .redirectToHttps(Customizer.withDefaults())
                .httpBasic(Customizer.withDefaults());
        return http.build();
    }
}
