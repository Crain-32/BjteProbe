package fixture.handoff.fielded;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AuthorizeHttpRequestsConfigurer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A chain's rules in a customizer held in a static field: the trace follows a lambda or method reference written in
 * the call, not a field's value, so the chain is handed to the customizer, and TRACE_HANDED names the customizer.
 */
@Configuration
public class FieldedRulesConfig {
    static final Customizer<AuthorizeHttpRequestsConfigurer<HttpSecurity>.AuthorizationManagerRequestMatcherRegistry> RULES =
            rules -> rules.requestMatchers("/fielded/x").denyAll().anyRequest().permitAll();

    @Bean
    public SecurityFilterChain fieldedChain(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(RULES);
        return http.build();
    }
}
