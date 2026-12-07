package fixture.webflux.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.util.matcher.ServerWebExchangeMatchers;

/**
 * WebFlux security for the reactive application's endpoints: which chain and which rule decide each one. The greetings
 * chain comes first and handles /rx/greetings/**; the application chain, with no securityMatcher, handles every other
 * request. Reading a greeting is public for GET only: the mapping also answers HEAD, which goes on to the next rule.
 * The static routes and the ping are only permitted; no endpoint is under /rx-reports/**; and the GET rule for
 * /rx-api/stock comes after /rx-api/**, which covers it, so it never decides.
 */
@Configuration
@EnableWebFluxSecurity
public class ReactiveChainsConfig {
    @Bean
    @Order(1)
    SecurityWebFilterChain greetingsChain(ServerHttpSecurity http) {
        http.securityMatcher(ServerWebExchangeMatchers.pathMatchers("/rx/greetings/**"))
                .authorizeExchange(exchanges -> exchanges
                        .pathMatchers(HttpMethod.GET, "/rx/greetings/{name}").permitAll()
                        .pathMatchers("/rx/greetings/trace").hasRole("ADMIN")
                        .pathMatchers(HttpMethod.DELETE, "/rx/greetings/**").hasRole("ADMIN")
                        .anyExchange().authenticated());
        return http.build();
    }

    @Bean
    @Order(2)
    SecurityWebFilterChain applicationChain(ServerHttpSecurity http) {
        http.authorizeExchange(exchanges -> exchanges
                .pathMatchers("/rx-api/**").hasRole("API")
                .pathMatchers(HttpMethod.GET, "/rx-api/stock").permitAll()
                .pathMatchers("/rx-static/**", "/rx-ping").permitAll()
                .pathMatchers("/rx-reports/**").hasRole("ANALYST")
                .anyExchange().authenticated());
        return http.build();
    }

    /**
     * A Customizer<ServerHttpSecurity> bean: Security 7 applies it to every chain's ServerHttpSecurity before the chain's
     * own code, so /rx-ping is denied there; Security 5 and 6 don't apply it.
     */
    @Bean
    Customizer<ServerHttpSecurity> pingDenied() {
        return http -> http.authorizeExchange(exchanges -> exchanges.pathMatchers("/rx-ping").denyAll());
    }
}
