package fixture.security.negated;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Negated rules: not() negates the access rule after it, so a signed-in user can't reach sign-up and a trial user can't
 * reach billing. In Security 5.7 only the expression-based AuthorizedUrl (authorizeRequests) has not();
 * authorizeHttpRequests gained it in 6.3. servletPath, on the AuthorizedUrl that mvcMatchers returns, modifies that
 * matcher: its patterns are matched within the servlet path, so /app/reports/**; the rule pairs past it.
 */
@Configuration
public class NegatedSecurityConfig {
    @Bean
    SecurityFilterChain accounts(HttpSecurity http) throws Exception {
        http.antMatcher("/app/**")
                .authorizeRequests(auth -> auth
                        .antMatchers("/app/signup/**").not().authenticated()
                        .mvcMatchers("/reports/**").servletPath("/app").hasRole("ANALYST")
                        .antMatchers("/app/billing/**").not().hasRole("TRIAL")
                        .anyRequest().authenticated());
        return http.build();
    }
}
