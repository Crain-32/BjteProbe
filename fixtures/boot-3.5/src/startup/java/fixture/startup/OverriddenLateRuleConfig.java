package fixture.startup;

import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A rule after anyRequest() in an override of a {@code @Bean} method, without {@code @Bean}: Spring would refuse the
 * chain the override builds, but application.properties sets startup.overridden-chain=off, so the inherited method's
 * condition is off and Spring builds no such chain. This class, a bean itself, has no condition.
 */
@Configuration(proxyBeanMethods = false)
public class OverriddenLateRuleConfig extends BaseLateRuleConfig {
    @Override
    SecurityFilterChain overriddenChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/overridden/**")
                .authorizeHttpRequests(authz -> authz.anyRequest().authenticated().requestMatchers("/overridden/open").permitAll());
        return http.build();
    }
}
