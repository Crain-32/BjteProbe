package fixture.conditionaldefaults;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.core.GrantedAuthorityDefaults;
import org.springframework.security.web.SecurityFilterChain;

/** Off in application.properties: Boot's default chain is built, and hasRole("ADMIN") checks ROLE_ADMIN. */
@Configuration
public class ConditionalSecurityConfig {
    @Bean
    @ConditionalOnProperty("app.open")
    public SecurityFilterChain chain(HttpSecurity http) {
        http.authorizeHttpRequests(rules -> rules.anyRequest().permitAll());
        return http.build();
    }

    @Bean
    @ConditionalOnProperty("app.custom-prefix")
    public static GrantedAuthorityDefaults gad() {
        return new GrantedAuthorityDefaults("MY_");
    }
}
