package fixture.grammarreads.roles;

import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.hierarchicalroles.RoleHierarchy;
import org.springframework.security.access.hierarchicalroles.RoleHierarchyImpl;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

/**
 * A role hierarchy, {@code setHierarchy("ROLE_ADMIN > ROLE_USER")} (Security 5.7), whose {@code authority} chain is
 * handed to {@code List#add}, so what it implies can't be read; and a chain that checks {@code hasRole}.
 * {@code role("ADMIN") > role("USER")} is UNKNOWN, and its reason is the hierarchy chain's {@code TRACE_HANDED}, which
 * a statement over {@code httpSecurity} alone must show.
 */
@Configuration
public class HandedHierarchyConfig {
    static final List<Object> SINK = new ArrayList<>();

    @Bean
    static RoleHierarchy roleHierarchy() {
        RoleHierarchyImpl hierarchy = new RoleHierarchyImpl();
        hierarchy.setHierarchy("ROLE_ADMIN > ROLE_USER");
        SINK.add(hierarchy);
        return hierarchy;
    }

    @Bean
    SecurityFilterChain roles(HttpSecurity http) throws Exception {
        http.authorizeHttpRequests(a -> a.antMatchers("/admin/**").hasRole("ADMIN").anyRequest().hasRole("USER"));
        return http.build();
    }
}
