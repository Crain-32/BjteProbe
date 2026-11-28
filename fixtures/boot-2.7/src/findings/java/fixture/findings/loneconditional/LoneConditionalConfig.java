package fixture.findings.loneconditional;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A customizer and a chain Spring registers only under the "dev" profile, each the only one that takes its endpoint's
 * requests. Whether ignoring() takes /lone-ignored/status, and whether loneChain covers /lone-chain/status, rest on the
 * profile: UNKNOWN, never TRUE (a read that ignores the enabled(b) condition would answer TRUE).
 * Alone in a scan of this package (LoneConditionalTest), the customizer is the only one; in the findings application it
 * joins ignoredmaybe's. Security 5.7 vocabulary: antMatchers and antMatcher.
 */
@Configuration
public class LoneConditionalConfig {
    @Bean
    @Profile("dev")
    WebSecurityCustomizer loneIgnore() {
        return web -> web.ignoring().antMatchers("/lone-ignored/**");
    }

    @Bean
    @Profile("dev")
    SecurityFilterChain loneChain(HttpSecurity http) throws Exception {
        http.antMatcher("/lone-chain/**").authorizeHttpRequests(authz -> authz.anyRequest().authenticated());
        return http.build();
    }
}
