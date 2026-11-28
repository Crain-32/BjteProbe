package fixture.findings;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Chains with equal securityMatchers, and a rule after anyRequest(). Security 6.5 on refuses two adjacent chains whose
 * request matchers are equal (WebSecurityFilterChainValidator.checkForDuplicateMatchers compares each chain with the one
 * before it); 5.7 and 6.4 build them, and the later one never sees a request. Equal matchers with a chain between them
 * aren't refused in any version. AbstractRequestMatcherRegistry refuses a rule after anyRequest() in every version.
 * openChain and closedChain are adjacent and equal; reportsChain and reportsAgainChain have auditChain between them.
 */
@Configuration
public class DuplicateMatchersConfig {
    /** Its first rule is anyRequest().permitAll(); the rule after it can never match ("Can't configure requestMatchers after anyRequest"). */
    @Bean
    @Order(3)
    SecurityFilterChain openChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/open/**").authorizeHttpRequests(authz -> authz
                .anyRequest().permitAll()
                .requestMatchers("/open/admin/**").hasRole("ADMIN"));
        return http.build();
    }

    /** The same pattern as openChain's, right after it: Security 6.5 on refuses the pair. */
    @Bean
    @Order(4)
    SecurityFilterChain closedChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/open/**").authorizeHttpRequests(authz -> authz.anyRequest().denyAll());
        return http.build();
    }

    @Bean
    @Order(5)
    SecurityFilterChain reportsChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/reports/**").authorizeHttpRequests(authz -> authz.anyRequest().hasRole("ANALYST"));
        return http.build();
    }

    @Bean
    @Order(6)
    SecurityFilterChain auditChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/audit/**").authorizeHttpRequests(authz -> authz.anyRequest().hasRole("AUDITOR"));
        return http.build();
    }

    /**
     * reportsChain's pattern again, with auditChain between them: no version refuses it (the duplicate check compares
     * neighbours only), and no request reaches it.
     */
    @Bean
    @Order(7)
    SecurityFilterChain reportsAgainChain(HttpSecurity http) throws Exception {
        http.securityMatcher("/reports/**").authorizeHttpRequests(authz -> authz.anyRequest().permitAll());
        return http.build();
    }
}
