package fixture.security.users;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;

/**
 * The users remember-me reads (AuthChainsConfig's web chain): RememberMeConfigurer refuses to build without a
 * UserDetailsService, and Boot backs off its own once the resource server's JwtDecoder is there. Without it the main
 * application's security wouldn't start.
 */
@Configuration
public class UsersConfig {
    @Bean
    UserDetailsService users() {
        return new InMemoryUserDetailsManager();
    }
}
