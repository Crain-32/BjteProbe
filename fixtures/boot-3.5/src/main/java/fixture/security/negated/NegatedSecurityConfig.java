package fixture.security.negated;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Negated rules: not() negates the access rule after it, so a signed-in user can't reach sign-up; not() also negates
 * hasVariable(..).equalTo(..) (6.3), one rule: a user can't administer their own account. Billing's rule is shadowed:
 * /accounts/{username}/** comes first and covers /accounts/billing/**, so not().hasRole("TRIAL") never decides.
 */
@Configuration
public class NegatedSecurityConfig {
    @Bean
    SecurityFilterChain accounts(HttpSecurity http) throws Exception {
        http.securityMatcher("/accounts/**")
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers("/accounts/signup/**").not().authenticated()
                        .requestMatchers("/accounts/{username}/admin/**").not().hasVariable("username").equalTo(Authentication::getName)
                        .requestMatchers("/accounts/{username}/**").hasVariable("username").equalTo(Authentication::getName)
                        .requestMatchers("/accounts/billing/**").not().hasRole("TRIAL")
                        .anyRequest().authenticated());
        return http.build();
    }
}
