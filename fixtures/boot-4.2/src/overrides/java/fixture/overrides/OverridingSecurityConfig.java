package fixture.overrides;

import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.core.GrantedAuthorityDefaults;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * Overrides inherited {@code @Bean} methods without {@code @Bean}: the beans are still defined (from the inherited
 * methods' annotations), and Spring makes each by calling the method on this class's instance, so the override runs.
 */
@Configuration
public class OverridingSecurityConfig extends BaseSecurityConfig {
    /** The role prefix is PERM_, not the inherited ROLE_. */
    @Override
    public GrantedAuthorityDefaults authorityDefaults() {
        return new GrantedAuthorityDefaults("PERM_");
    }

    /** The chain matches /open/**, not the inherited /base/**. */
    @Override
    public SecurityFilterChain raw() {
        return new DefaultSecurityFilterChain(PathPatternRequestMatcher.withDefaults().matcher("/open/**"));
    }

    /** /api/** needs authentication, where the inherited method permits it. */
    @Override
    public SecurityFilterChain api(HttpSecurity http) {
        http.securityMatcher("/api/**").authorizeHttpRequests(rules -> rules.anyRequest().authenticated());
        return http.build();
    }

    /** Denies /custom/**, not the inherited /base/**. */
    @Override
    public Customizer<HttpSecurity> denyCustom() {
        return http -> http.authorizeHttpRequests(rules -> rules.requestMatchers("/custom/**").denyAll());
    }
}
