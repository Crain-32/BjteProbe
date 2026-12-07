package fixture.startup;

import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

/** Method security, so that FinalReport's @PreAuthorize makes Spring proxy it. */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class FinalMethodSecurityConfig {
}
