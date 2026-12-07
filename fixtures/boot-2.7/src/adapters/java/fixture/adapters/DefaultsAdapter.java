package fixture.adapters;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.WebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter;

/**
 * Overrides only configure(WebSecurity): its chain is the adapter's own configure(HttpSecurity)'s, every request
 * authenticated, with form login and HTTP basic, and it comes first.
 */
@Configuration
@Order(1)
@SuppressWarnings("deprecation")
public class DefaultsAdapter extends WebSecurityConfigurerAdapter {
    @Override
    public void configure(WebSecurity web) {
        web.ignoring().antMatchers("/static/**");
    }
}
