package fixture.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * A bean switched on by a property no configuration file sets: only the runtime (an environment variable, a
 * command-line argument) can turn it on, so without assuming the files are the whole configuration its state is
 * unknown.
 */
@Configuration(proxyBeanMethods = false)
public class AuditConfig {
    @Bean
    @ConditionalOnProperty(name = "fixture.audit.enabled", havingValue = "true")
    public String auditTrail() {
        return "audit";
    }
}
