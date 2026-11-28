package fixture.reactive.findings;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;

/**
 * Positive examples for security-findings.query: a chain whose first rule is anyExchange().permitAll(). For the
 * findings written over matcher links: a rule after it, which AuthorizeExchangeSpec refuses at startup ("...
 * unreachable because anyExchange() has already been registered"), and the same securityMatcher pattern as
 * ReactiveSecurityConfig's web chain, ordered after it, so it never sees a request. Only for a reactive application, as
 * ReactiveSecurityConfig is: in the servlet fixture app its bean is disabled. Compiled, never run.
 */
@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class ReactiveOpenChainConfig {
    @Bean
    @Order(3)
    SecurityWebFilterChain reactiveOpenChain(ServerHttpSecurity http) {
        return http.securityMatcher(ServerWebExchangeMatchers.pathMatchers("/web/**"))
                .authorizeExchange(exchanges -> exchanges
                        .anyExchange().permitAll()
                        .pathMatchers("/web/admin/**").hasRole("ADMIN"))
                .build();
    }
}
