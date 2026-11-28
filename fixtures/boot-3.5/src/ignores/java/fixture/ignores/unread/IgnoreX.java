package fixture.ignores.unread;

import org.springframework.security.config.annotation.web.builders.WebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/** The customizer a() makes, and b() may hold. */
public class IgnoreX implements WebSecurityCustomizer {
    @Override
    public void customize(WebSecurity web) {
        web.ignoring().requestMatchers("/unread-ignored/**");
    }
}
