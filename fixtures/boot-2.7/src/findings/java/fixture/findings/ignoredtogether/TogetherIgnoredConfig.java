package fixture.findings.ignoredtogether;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/**
 * Two customizers Spring registers only under the "dev" profile, which only together take every request of
 * TogetherIgnoredController#status (GET and HEAD). An Ignore step's request reads the statement's assumptions, so
 * ignoring() takes it: UNKNOWN with no assumption, TRUE under profiles("dev") (both run), FALSE under profiles("prod")
 * (neither does). Read under its own customizer's condition instead, each step's lower reading would hold only that
 * customizer's ignore, and the answer under profiles("dev") would stay UNKNOWN. Security 5.7 vocabulary: mvcMatchers.
 */
@Configuration
public class TogetherIgnoredConfig {
    @Bean
    @Profile("dev")
    WebSecurityCustomizer ignoreTogetherGet() {
        return web -> web.ignoring().mvcMatchers(HttpMethod.GET, "/together-ignored/status");
    }

    @Bean
    @Profile("dev")
    WebSecurityCustomizer ignoreTogetherHead() {
        return web -> web.ignoring().mvcMatchers(HttpMethod.HEAD, "/together-ignored/status");
    }
}
