package fixture.security.chained;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/** The no-argument configurers and and(): deprecated in Security 6.1, removed in 7.0. */
@Configuration
public class ChainedSecurityConfig {
    @Bean
    @SuppressWarnings("removal")
    SecurityFilterChain legacy(HttpSecurity http) throws Exception {
        http.securityMatcher("/legacy/**")
                .authorizeHttpRequests()
                    .requestMatchers("/legacy/public/**").permitAll()
                    .anyRequest().authenticated()
                    .and()
                .httpBasic();
        return http.build();
    }
}
