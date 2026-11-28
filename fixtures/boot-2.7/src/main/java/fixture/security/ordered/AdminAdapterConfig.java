package fixture.security.ordered;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter;

/**
 * Security 5.x adapter with @Order(1), ahead of AdapterSecurityConfig, which inherits @Order(100) from
 * WebSecurityConfigurerAdapter. Off unless fixture.security.adapters=true, as AdapterSecurityConfig is.
 */
@Configuration
@ConditionalOnProperty(name = "fixture.security.adapters", havingValue = "true")
@Order(1)
@SuppressWarnings("deprecation")
public class AdminAdapterConfig extends WebSecurityConfigurerAdapter {
    @Override
    protected void configure(HttpSecurity http) throws Exception {
        http.antMatcher("/admin/**").authorizeRequests().anyRequest().hasRole("ADMIN");
    }
}
