package fixture.methodsecurity.global;

import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;

/** The older annotation: prePostEnabled defaults to false here, unlike @EnableMethodSecurity. */
@Configuration
@EnableGlobalMethodSecurity(securedEnabled = true)
public class GlobalMethodSecurityConfig {
}
