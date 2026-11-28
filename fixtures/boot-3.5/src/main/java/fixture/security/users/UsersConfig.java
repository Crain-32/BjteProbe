package fixture.security.users;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.authentication.ott.OneTimeTokenGenerationSuccessHandler;
import org.springframework.security.web.authentication.ott.RedirectOneTimeTokenGenerationSuccessHandler;

/**
 * What AuthChainsConfig's web chain needs to build, so the main application's security starts: the users remember-me
 * reads (RememberMeConfigurer refuses to build without a UserDetailsService, and Boot backs off its own once the
 * resource server's JwtDecoder is there), and where one-time-token login sends the user once it has made a token
 * (OneTimeTokenLoginConfigurer requires a OneTimeTokenGenerationSuccessHandler bean).
 */
@Configuration
public class UsersConfig {
    @Bean
    UserDetailsService users() {
        return new InMemoryUserDetailsManager();
    }

    @Bean
    OneTimeTokenGenerationSuccessHandler oneTimeTokenSent() {
        return new RedirectOneTimeTokenGenerationSuccessHandler("/web/ott/sent");
    }
}
