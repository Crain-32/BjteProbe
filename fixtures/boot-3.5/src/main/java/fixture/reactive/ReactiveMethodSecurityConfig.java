package fixture.reactive;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableReactiveMethodSecurity;

/**
 * Reactive method security with every attribute left at its default. Only in a reactive application: its interceptor
 * beans have the names the servlet method security configuration's have, so in this (servlet) fixture it would clash.
 */
@Configuration
@EnableReactiveMethodSecurity
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.REACTIVE)
public class ReactiveMethodSecurityConfig {
}
