package fixture.findings;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A chain with no securityMatcher (its request matcher is an AnyRequestMatcher) before others: every later chain is
 * dead. Security 6.4 refuses it at startup (WebSecurity.performBuild, IllegalArgumentException), 6.5 on too
 * (WebSecurityFilterChainValidator, UnreachableFilterChainException); 5.7 builds it, and the later chains never run. Security 5.7 vocabulary: antMatcher and antMatchers.
 */
@Configuration
public class CatchAllFirstConfig {
    @Bean
    @Order(1)
    SecurityFilterChain catchAllChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(authz -> authz.anyRequest().authenticated())
                .formLogin(form -> form.permitAll());
        return http.build();
    }

    /** Ordered after the catch-all chain: no request reaches it. */
    @Bean
    @Order(2)
    SecurityFilterChain adminChain(HttpSecurity http) throws Exception {
        http.antMatcher("/admin/**").authorizeHttpRequests(authz -> authz.anyRequest().hasRole("ADMIN"));
        return http.build();
    }
}
