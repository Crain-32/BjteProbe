package fixture.findings.ignoredmaybe;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/**
 * An ignore Spring may not register doesn't surely join the union. GET /maybe-ignored/status is ignored by an
 * unconditional customizer, HEAD only under the "dev" profile, so whether the two together take every request of
 * MaybeIgnoredController#status isn't known: UNKNOWN, never TRUE.
 */
@Configuration
public class MaybeIgnoredConfig {
    @Bean
    WebSecurityCustomizer ignoreMaybeGet() {
        return web -> web.ignoring().requestMatchers(HttpMethod.GET, "/maybe-ignored/status");
    }

    @Bean
    @Profile("dev")
    WebSecurityCustomizer ignoreMaybeHead() {
        return web -> web.ignoring().requestMatchers(HttpMethod.HEAD, "/maybe-ignored/status");
    }
}
