package fixture.security.matchers;

import static org.springframework.security.authorization.AuthorityAuthorizationManager.hasRole;

import org.springframework.boot.autoconfigure.security.servlet.PathRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.MvcRequestMatcher;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;
import org.springframework.web.servlet.handler.HandlerMappingIntrospector;

/**
 * RequestMatchers the application builds, each of a kind the trace reads from how it was built, and an
 * AuthorizationManager rule (5.7 has no AuthorizationManagers.allOf); an opaque-token resource server and x509.
 */
@Configuration
public class MatcherObjectsConfig {
    @Bean
    @Order(4)
    SecurityFilterChain matcherChain(HttpSecurity http, HandlerMappingIntrospector introspector) throws Exception {
        http.requestMatcher(new AntPathRequestMatcher("/legacy-api/**"))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(new MvcRequestMatcher(introspector, "/legacy-api/items/**")).hasRole("ADMIN")
                        .requestMatchers(new RegexRequestMatcher("/legacy-api/v[0-9]+/.*", null)).authenticated()
                        .requestMatchers(new AntPathRequestMatcher("/legacy-api/health", "GET")).permitAll()
                        .requestMatchers(PathRequest.toStaticResources().atCommonLocations()).permitAll()
                        .antMatchers("/legacy-api/ops/**").access(hasRole("OPS"))
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.opaqueToken(token -> token.introspectionUri("https://idp.example.com/introspect").introspectionClientCredentials("fixture", "secret")))
                .x509(x509 -> x509.subjectPrincipalRegex("CN=(.*?)(?:,|$)"));
        return http.build();
    }
}
