package fixture.startup;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** The {@code @Bean} method {@link OverriddenLateRuleConfig} overrides; its condition is the bean's. */
public abstract class BaseLateRuleConfig {
    @Bean
    @ConditionalOnProperty(name = "startup.overridden-chain", havingValue = "on")
    SecurityFilterChain overriddenChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/overridden/**").authorizeHttpRequests(authz -> authz.anyRequest().authenticated());
        return http.build();
    }
}
