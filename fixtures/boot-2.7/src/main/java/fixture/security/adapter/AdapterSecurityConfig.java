package fixture.security.adapter;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter;

/**
 * Security 5.x adapter style: removed in 6.0. Same matcher and rules as FilterChainSecurityConfig. Off unless
 * fixture.security.adapters=true: Security 5.x refuses to start with adapters beside the SecurityFilterChain beans
 * ("Found WebSecurityConfigurerAdapter as well as SecurityFilterChain. Please select just one.").
 */
@Configuration
@ConditionalOnProperty(name = "fixture.security.adapters", havingValue = "true")
@EnableWebSecurity
@SuppressWarnings("deprecation")
public class AdapterSecurityConfig extends WebSecurityConfigurerAdapter {
    @Override
    protected void configure(HttpSecurity http) throws Exception {
        http.antMatcher("/public/**").authorizeRequests()
                .antMatchers("/public/**").permitAll()
                .antMatchers(HttpMethod.POST, "/admin/**").hasRole("ADMIN")
                .anyRequest().authenticated()
                .and()
            .httpBasic()
                .and()
            .csrf().disable();
    }
}
