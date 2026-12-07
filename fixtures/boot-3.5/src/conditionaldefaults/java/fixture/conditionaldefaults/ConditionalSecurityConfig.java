package fixture.conditionaldefaults;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.core.GrantedAuthorityDefaults;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;

/**
 * Off in application.properties: Boot's default chain is built, hasRole("ADMIN") checks ROLE_ADMIN, and
 * requestMatchers(String) builds Security 6.5's MVC matchers, not PathPattern ones.
 */
@Configuration
public class ConditionalSecurityConfig {
    @Bean
    @ConditionalOnProperty("app.open")
    public SecurityFilterChain chain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(rules -> rules.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @ConditionalOnProperty("app.custom-prefix")
    public static GrantedAuthorityDefaults gad() {
        return new GrantedAuthorityDefaults("MY_");
    }

    @Bean
    @ConditionalOnProperty("app.path-pattern")
    public PathPatternRequestMatcher.Builder pathPatterns() {
        return PathPatternRequestMatcher.withDefaults();
    }
}
