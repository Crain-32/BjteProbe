package fixture.globalsecurity;

import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;

/**
 * One interceptor, which asks pre/post, then @Secured, then JSR-250 for a method's attributes and applies the first that
 * finds an annotation, on the method or its class.
 */
@Configuration
@EnableGlobalMethodSecurity(prePostEnabled = true, securedEnabled = true, jsr250Enabled = true)
public class GlobalSecurityConfig {
}
