package fixture.security.chain;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * SecurityFilterChain bean with lambda customizers, in the 5.7 vocabulary (requestMatchers). It has a securityMatcher,
 * so it isn't an any-request chain among chains of equal order, and @Order(0): its matcher meets no other chain's, so
 * its place changes nothing at runtime, and no chain whose trace the scan reads only in part comes before it.
 */
@Configuration
public class FilterChainSecurityConfig {
    @Bean
    @Order(0)
    SecurityFilterChain api(HttpSecurity http) throws Exception {
        http.securityMatcher("/public/**").authorizeHttpRequests(authz -> authz
                        .requestMatchers("/public/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated())
                .httpBasic(Customizer.withDefaults())
                .csrf(csrf -> csrf.disable());
        return http.build();
    }
}
