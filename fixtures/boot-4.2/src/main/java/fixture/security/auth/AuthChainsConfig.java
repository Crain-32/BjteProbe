package fixture.security.auth;

import fixture.web.AuditFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.core.GrantedAuthorityDefaults;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.web.filter.ForwardedHeaderFilter;

/**
 * Authentication mechanisms on two chains: a JWT resource server with a custom converter, basic and custom filters on
 * the API chain (matched by securityMatchers), form login, remember-me and one-time-token login on the web chain. The
 * filters are a library filter the chain creates and a filter bean (fixture.web.AuditFilter). The web chain matches
 * /web/** only. The converter, role prefix and role hierarchy are beans the authority source reads.
 */
@Configuration
public class AuthChainsConfig {
    @Bean
    @Order(3)
    SecurityFilterChain apiChain(HttpSecurity http, AuditFilter auditFilter) throws Exception {
        http.securityMatchers(matchers -> matchers.requestMatchers("/api/**").requestMatchers(HttpMethod.GET, "/v2/**"))
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .oauth2ResourceServer(server -> server.jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter())))
                .httpBasic(basic -> basic.realmName("api"))
                .addFilterBefore(new ForwardedHeaderFilter(), BasicAuthenticationFilter.class)
                .addFilterAfter(auditFilter, BearerTokenAuthenticationFilter.class)
                .redirectToHttps(Customizer.withDefaults());
        return http.build();
    }

    @Bean
    @Order(5)
    SecurityFilterChain webChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/web/**").authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .formLogin(form -> form.loginPage("/web/login").permitAll())
                .rememberMe(remember -> remember.key("remember-key").tokenValiditySeconds(3600))
                .oneTimeTokenLogin(Customizer.withDefaults());
        return http.build();
    }

    @Bean
    JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName("roles");
        authorities.setAuthorityPrefix("ROLE_");
        // No setAuthoritiesClaimDelimiter: the converter keeps Security's default, " ".
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        converter.setPrincipalClaimName("preferred_username");
        return converter;
    }

    /** Replaces the ROLE_ prefix: hasRole("ADMIN") then checks the authority ADMIN. */
    @Bean
    static GrantedAuthorityDefaults grantedAuthorityDefaults() {
        return new GrantedAuthorityDefaults("");
    }

    /** A role hierarchy, with fromHierarchy (7 has no setHierarchy), as a text block. */
    @Bean
    static RoleHierarchy roleHierarchy() {
        return RoleHierarchyImpl.fromHierarchy("""
                ROLE_ADMIN > ROLE_STAFF
                ROLE_STAFF > ROLE_USER > ROLE_GUEST
                """);
    }
}
