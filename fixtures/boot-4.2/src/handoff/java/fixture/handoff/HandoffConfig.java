package fixture.handoff;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Handoff: chains whose matcher is set by code handed the chain or captured in a lambda. Each chain starts with
 * {@code /a/**} (except the authorization server's); where something it doesn't read sets {@code /b/**}, the chain must
 * not read as {@code /a/**} alone and complete.
 */
@Configuration
public class HandoffConfig {
    /**
     * (a) Handed through an interface: the customizer sets the matcher to {@code /b/**}. Read as {@code /a/**} alone,
     * complete, "no matcher for {@code /b/**}" would be a wrong TRUE (FALSE for its existence).
     */
    @Bean
    @Order(1)
    SecurityFilterChain interfaceChain(HttpSecurity http, ChainCustomizer customizer) throws Exception {
        http.securityMatcher("/a/**");
        customizer.customize(http);
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /**
     * (b, c) Security 7's authorization server: {@code oauth2AuthorizationServer(..)}, which the grammar keeps, is given a
     * lambda that sets the chain's matcher to the server's endpoints, through the {@code http} it captured. The lambda
     * is searched and the matcher is read (its requests unknown: the endpoints' matcher is the library's); without it,
     * the chain would read as having no matcher step and taking every request.
     */
    @Bean
    @Order(2)
    SecurityFilterChain authorizationServerChain(HttpSecurity http) throws Exception {
        http.oauth2AuthorizationServer(server -> http.securityMatcher(server.getEndpointsMatcher()));
        http.formLogin(Customizer.withDefaults());
        return http.build();
    }

    /**
     * (b, c) A kept call's lambda that captured the chain's HttpSecurity and sets its matcher: not {@code /a/**} alone,
     * complete.
     */
    @Bean
    @Order(4)
    SecurityFilterChain capturedChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/a/**").requiresChannel(channel -> http.securityMatcher("/b/**"));
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /** A kept call's lambda that can't reach the chain's matcher (as the main fixture's apiChain): still complete, {@code /a/**}. */
    @Bean
    @Order(5)
    SecurityFilterChain channelOnlyChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/a/**").requiresChannel(channel -> channel.anyRequest().requiresSecure());
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }

    /**
     * {@code anyRequest()} among the chain's own matchers is a matcher of every request: the chain is {@code /a/**} and
     * every request, complete (not partial, {@code TRACE_UNREAD_MATCHER}).
     */
    @Bean
    @Order(6)
    SecurityFilterChain anyRequestChain(HttpSecurity http) throws Exception {
        http.securityMatchers(m -> m.requestMatchers("/a/**").anyRequest());
        http.authorizeHttpRequests(auth -> auth.anyRequest().authenticated());
        return http.build();
    }
}
