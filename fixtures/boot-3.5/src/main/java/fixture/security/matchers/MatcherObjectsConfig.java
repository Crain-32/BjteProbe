package fixture.security.matchers;

import static org.springframework.security.authorization.AuthorityAuthorizationManager.hasRole;
import static org.springframework.security.authorization.AuthorizationManagers.allOf;
import static org.springframework.security.authorization.AuthorizationManagers.not;

import org.springframework.boot.autoconfigure.security.servlet.PathRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.IpAddressAuthorizationManager;
import org.springframework.security.web.access.expression.WebExpressionAuthorizationManager;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AntPathRequestMatcher;
import org.springframework.security.web.util.matcher.RegexRequestMatcher;

/**
 * RequestMatchers the application builds, each of a kind the trace reads from how it was built, and
 * AuthorizationManagers composed with allOf and not; an opaque-token resource server and x509.
 */
@Configuration
public class MatcherObjectsConfig {
    @Bean
    @Order(4)
    @SuppressWarnings("removal")
    SecurityFilterChain matcherChain(HttpSecurity http) throws Exception {
        http.securityMatcher(AntPathRequestMatcher.antMatcher("/legacy-api/**"))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.DELETE, "/legacy-api/items/**")).hasRole("ADMIN")
                        .requestMatchers(RegexRequestMatcher.regexMatcher("/legacy-api/v[0-9]+/.*")).authenticated()
                        .requestMatchers(new AntPathRequestMatcher("/legacy-api/health", "GET")).permitAll()
                        .requestMatchers(PathRequest.toStaticResources().atCommonLocations()).permitAll()
                        .requestMatchers("/legacy-api/ops/**")
                        .access(allOf(hasRole("OPS"), not(IpAddressAuthorizationManager.hasIpAddress("10.0.0.0/8"))))
                        .requestMatchers("/legacy-api/expr/**").access(new WebExpressionAuthorizationManager("hasRole('ADMIN')"))
                        .anyRequest().denyAll())
                .oauth2ResourceServer(server -> server.opaqueToken(token -> token.introspectionUri("https://idp.example.com/introspect").introspectionClientCredentials("fixture", "secret")))
                .x509(x509 -> x509.subjectPrincipalRegex("CN=(.*?)(?:,|$)"));
        return http.build();
    }
}
