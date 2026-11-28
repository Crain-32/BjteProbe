package fixture.reactive;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorityReactiveAuthorizationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.SecurityWebFiltersOrder;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.util.matcher.PathPatternParserServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;

/**
 * WebFlux security: two SecurityWebFilterChain beans, each for its own paths, the API chain first. The fixture app is a
 * servlet application (Spring MVC beside WebFlux, so Boot deduces SERVLET), and this configuration is only for a reactive
 * one: its beans are disabled there, and their names (apiChain, webChain) are the servlet chains' too. The web chain
 * uses Security 5's and() chain.
 */
@Configuration
@EnableWebFluxSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class ReactiveSecurityConfig {
    /**
     * The API: a JWT resource server, rules by path and method, a custom matcher and manager, a custom filter, and a
     * setting the grammar keeps ServerHttpSecurity through (it returns ServerHttpSecurity).
     */
    @Bean
    @Order(1)
    SecurityWebFilterChain apiChain(ServerHttpSecurity http) {
        http.securityMatcher(ServerWebExchangeMatchers.pathMatchers("/api/**"))
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.GET, "/api/public/**").permitAll()
                        .pathMatchers("/api/admin/**", "/api/ops/**").hasRole("ADMIN")
                        .pathMatchers(HttpMethod.DELETE, "/api/**").hasAnyAuthority("SCOPE_delete", "SCOPE_admin")
                        .matchers(new InternalNetworkMatcher()).hasIpAddress("10.0.0.0/8")
                        .pathMatchers("/api/audit/**").access(AuthorityReactiveAuthorizationManager.hasRole("AUDITOR"))
                        .anyExchange().authenticated())
                .oauth2ResourceServer(resourceServer -> resourceServer.jwt(Customizer.withDefaults()))
                .csrf(csrf -> csrf.disable())
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .addFilterAt(new AuditWebFilter(), SecurityWebFiltersOrder.AUTHENTICATION);
        return http.build();
    }

    /**
     * The web pages: form login and basic, in Security 5's and() form. headers' hsts() and frameOptions() are nested specs
     * the grammar doesn't know: each is an opaque value in a scope of its own, which its and() or disable() closes, so
     * the headers spec's and() still returns to ServerHttpSecurity.
     */
    @Bean
    @Order(2)
    SecurityWebFilterChain webChain(ServerHttpSecurity http) {
        return http.securityMatcher(new PathPatternParserServerWebExchangeMatcher("/web/**"))
                .authorizeExchange()
                        .pathMatchers("/web/login", "/web/public/**").permitAll()
                        .anyExchange().authenticated()
                        .and()
                .httpBasic().and()
                .formLogin().loginPage("/web/login").and()
                .headers().hsts().includeSubdomains(true).and().frameOptions().disable().and()
                .build();
    }
}
