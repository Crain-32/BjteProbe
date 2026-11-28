package fixture.security.ordered;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** Two SecurityFilterChain beans, ordered by @Order on their @Bean methods: Spring tries the admin chain first. */
@Configuration
public class OrderedChainsConfig {
    @Bean
    @Order(2)
    SecurityFilterChain reportsChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/reports/**").authorizeHttpRequests(authz -> authz.anyRequest().authenticated());
        return http.build();
    }

    @Bean
    @Order(1)
    SecurityFilterChain adminChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/admin/**").authorizeHttpRequests(authz -> authz.anyRequest().hasRole("ADMIN"));
        return http.build();
    }
}
