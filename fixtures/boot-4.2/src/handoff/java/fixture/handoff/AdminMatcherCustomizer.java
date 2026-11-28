package fixture.handoff;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.stereotype.Component;

/** The one {@link ChainCustomizer}: it sets the chain's request matcher to {@code /b/**}, replacing the one before. */
@Component
public class AdminMatcherCustomizer implements ChainCustomizer {
    @Override
    public void customize(HttpSecurity http) throws Exception {
        http.securityMatcher("/b/**");
    }
}
