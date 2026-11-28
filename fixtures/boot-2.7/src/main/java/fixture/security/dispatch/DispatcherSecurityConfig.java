package fixture.security.dispatch;

import javax.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Dispatcher-type rules before path rules. dispatcherTypeMatchers is on the request matcher registry in Security 5.7,
 * 6.5 and 7.2. withObjectPostProcessor, a registry setting, is the grammar's test for calls it doesn't recognise: the
 * rules after it must still be traced. In the
 * 5.7 vocabulary: antMatcher and antMatchers, since securityMatcher and requestMatchers(String) came later.
 */
@Configuration
public class DispatcherSecurityConfig {
    @Bean
    SecurityFilterChain dispatch(HttpSecurity http) throws Exception {
        http.antMatcher("/dispatch/**")
                .authorizeHttpRequests(auth -> auth
                        .withObjectPostProcessor(NoPostProcessing.NONE)
                        .dispatcherTypeMatchers(DispatcherType.FORWARD, DispatcherType.ERROR).permitAll()
                        .antMatchers("/dispatch/admin/**").hasRole("ADMIN")
                        .anyRequest().authenticated());
        return http.build();
    }
}
