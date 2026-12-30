package fixture.overrides;

import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.core.GrantedAuthorityDefaults;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;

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
        return new DefaultSecurityFilterChain(new AntPathRequestMatcher("/base/**"));
    }

    @Bean
    @Order(2)
    public SecurityFilterChain api(HttpSecurity http) throws Exception {
        http.antMatcher("/api/**").authorizeHttpRequests(rules -> rules.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @Order(4)
    public SecurityFilterChain rest(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(rules -> rules.anyRequest().permitAll());
        return http.build();
    }
}
