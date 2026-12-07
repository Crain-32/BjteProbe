package fixture.methodadvice;

import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;

/** An interceptor per annotation family, each requiring one annotation of its family where it looks. */
@Configuration
@EnableMethodSecurity(securedEnabled = true)
public class MethodAdviceConfig {
}
