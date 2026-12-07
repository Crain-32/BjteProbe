package fixture.startup;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Chains the HttpSecurity configurers refuse while the bean method builds them, each under a securityMatcher of its
 * own so no chain is behind another.
 */
@Configuration(proxyBeanMethods = false)
public class RefusedChainsConfig {
    /** A rule after anyRequest(): "Can't configure ... after anyRequest" (IllegalStateException), on every generation. */
    @Bean
    SecurityFilterChain lateRuleChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/late/**")
                .authorizeHttpRequests(authz -> authz.anyRequest().authenticated().requestMatchers("/late/open").permitAll());
        return http.build();
    }

    /**
     * hasRole with the ROLE_ prefix in the DSL: "ROLE_ADMIN should not start with ROLE_" (IllegalArgumentException), on
     * every generation; SpEL's hasRole('ROLE_ADMIN') is accepted.
     */
    @Bean
    SecurityFilterChain prefixedRoleChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/prefixed/**").authorizeHttpRequests(authz -> authz.anyRequest().hasRole("ROLE_ADMIN"));
        return http.build();
    }

    /**
     * authorizeRequests and authorizeHttpRequests in one chain: "authorizeHttpRequests cannot be used in conjunction with
     * authorizeRequests" (IllegalStateException). Security 7 has no authorizeRequests. The matcher in the second block
     * isn't after the first block's anyRequest(): each API has a registry of its own.
     */
    @Bean
    SecurityFilterChain mixedApisChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/mixed/**")
                .authorizeRequests(authz -> authz.anyRequest().permitAll())
                .authorizeHttpRequests(authz -> authz.requestMatchers("/mixed/closed/**").denyAll().anyRequest().authenticated());
        return http.build();
    }
}
