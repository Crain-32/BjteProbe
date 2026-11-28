package fixture.security.dsl;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/** A custom DSL: a chain applies it with with(..) (or apply(..) before 7.0); what it configures is its own. */
public class AuditDsl extends AbstractHttpConfigurer<AuditDsl, HttpSecurity> {
    private String level = "low";

    public AuditDsl level(String level) {
        this.level = level;
        return this;
    }

    @Override
    public void configure(HttpSecurity http) {
        http.addFilterAfter(new ShallowEtagHeaderFilter(), AnonymousAuthenticationFilter.class);
    }
}
