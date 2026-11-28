package fixture.ignores.unread;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/**
 * IgnoreX's customize runs through the "dev"-only bean a(), and b() returns a field whose value isn't read, so b may be
 * another IgnoreX. Under profiles("prod"), whether ignoring() takes /unread-ignored/status is UNKNOWN: m.customizerBean
 * is [a], complete, so asking enabled(b) would give a wrong FALSE; ignoredAll and ignoredSome take the raw read
 * instead.
 */
@Configuration
public class UnreadIgnoreConfig {
    private final WebSecurityCustomizer held = new IgnoreX();

    @Bean
    @Profile("dev")
    WebSecurityCustomizer a() {
        return new IgnoreX();
    }

    @Bean
    WebSecurityCustomizer b() {
        return held;
    }
}
