package fixture.overrides;

import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.core.GrantedAuthorityDefaults;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * The {@code @Bean} methods {@link OverridingSecurityConfig} inherits and overrides. Not a configuration itself, so
 * none of this code runs: every bean is made by an override.
 */
public abstract class BaseSecurityConfig {
    @Bean
    public GrantedAuthorityDefaults authorityDefaults() {
        return new GrantedAuthorityDefaults("ROLE_");
    }

    /** A chain not built through HttpSecurity: its matcher, and no filter. */
    @Bean
    @Order(1)
    public SecurityFilterChain raw() {
        return new DefaultSecurityFilterChain(PathPatternRequestMatcher.withDefaults().matcher("/base/**"));
    }

    @Bean
    @Order(2)
    public SecurityFilterChain api(HttpSecurity http) {
        http.securityMatcher("/api/**").authorizeHttpRequests(rules -> rules.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @Order(4)
    public SecurityFilterChain rest(HttpSecurity http) {
        http.authorizeHttpRequests(rules -> rules.anyRequest().permitAll());
        return http.build();
    }

    /** Security 7 applies a Customizer<HttpSecurity> bean to every chain's HttpSecurity before the chain's own code. */
    @Bean
    public Customizer<HttpSecurity> denyCustom() {
        return http -> http.authorizeHttpRequests(rules -> rules.requestMatchers("/base/**").denyAll());
    }
}
