package fixture.security.findings;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Positive examples for security-findings.query: chains that permit or deny everything they see, and a permitAll
 * fallback. Each is one Spring starts: the cases it refuses (a rule after anyRequest(), two chains with the same
 * securityMatcher, an any-request chain before others) are in the findings source set (fixture.findings). Security 5.7
 * has neither securityMatcher(String...) nor requestMatchers(String...): antMatcher and antMatchers.
 */
@Configuration
public class OpenChainsConfig {
    /**
     * Its only rule is anyRequest().permitAll(), so the chain permits everything it sees. (A rule after it, which
     * AbstractRequestMatcherRegistry refuses at startup in every version, "Can't configure antMatchers after
     * anyRequest", is in the findings source set.)
     */
    @Bean
    @Order(8)
    SecurityFilterChain openChain(HttpSecurity http) throws Exception {
        http.antMatcher("/open/**")
                .authorizeHttpRequests(authz -> authz
                        .anyRequest().permitAll());
        return http.build();
    }

    /** Not openChain's pattern: Security 6.5 on refuses adjacent chains with equal matchers. It denies everything. */
    @Bean
    @Order(9)
    SecurityFilterChain closedChain(HttpSecurity http) throws Exception {
        http.antMatcher("/closed/**").authorizeHttpRequests(authz -> authz.anyRequest().denyAll());
        return http.build();
    }

    /** A rule, then a permitAll fallback: whatever the rule doesn't match is let through. */
    @Bean
    @Order(10)
    SecurityFilterChain fallbackChain(HttpSecurity http) throws Exception {
        http.antMatcher("/kiosk/**").authorizeHttpRequests(authz -> authz
                .antMatchers("/kiosk/admin/**").hasRole("ADMIN")
                .anyRequest().permitAll());
        return http.build();
    }
}
