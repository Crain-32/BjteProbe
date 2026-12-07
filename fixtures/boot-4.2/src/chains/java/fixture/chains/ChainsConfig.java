package fixture.chains;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.DefaultSecurityFilterChain;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

@Configuration
public class ChainsConfig {
    /** A chain not built through HttpSecurity: its matcher, and no filter, so nothing checks its requests. */
    @Bean
    @Order(1)
    public SecurityFilterChain raw() {
        return new DefaultSecurityFilterChain(PathPatternRequestMatcher.withDefaults().matcher("/open/**"));
    }

    /** No rule matches GET /api/b or POST /api/a: Security 6 on, authorizeHttpRequests denies them. */
    @Bean
    @Order(2)
    public SecurityFilterChain api(HttpSecurity http) {
        http.securityMatcher("/api/**").authorizeHttpRequests(rules -> rules.requestMatchers(HttpMethod.GET, "/api/a").permitAll());
        return http.build();
    }

    @Bean
    @Order(4)
    public SecurityFilterChain rest(HttpSecurity http) {
        http.authorizeHttpRequests(rules -> rules.anyRequest().permitAll());
        return http.build();
    }

    /** A Customizer<HttpSecurity> bean: Security 7 applies it to every chain's HttpSecurity before the chain's own code. */
    @Bean
    public Customizer<HttpSecurity> denyCustom() {
        return http -> http.authorizeHttpRequests(rules -> rules.requestMatchers("/custom/**").denyAll());
    }
}
