package fixture.ignores.live;

import org.springframework.security.config.annotation.web.builders.WebSecurity;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

public class SelectedCustomizer implements WebSecurityCustomizer {
    @Override
    public void customize(WebSecurity web) {
        web.ignoring().requestMatchers("/live-selected/**");
    }
}
