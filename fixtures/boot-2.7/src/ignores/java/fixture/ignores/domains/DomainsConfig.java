package fixture.ignores.domains;

import fixture.domainsextra.NestOuterConfig;
import fixture.domainsextra.OuterConfig;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/**
 * Binds {@code NestedProps}, scans {@code fixture.domainsextra.props} for properties classes, imports two
 * configurations whose nested classes Spring processes, and returns a lambda of an application interface whose default
 * method Spring calls (case lambdaDefault).
 */
@Configuration
@EnableConfigurationProperties(NestedProps.class)
@ConfigurationPropertiesScan("fixture.domainsextra.props")
@Import({OuterConfig.class, NestOuterConfig.class})
public class DomainsConfig {
    @Bean
    public SmartInitializingSingleton hook() {
        Hook hook = () -> {
        };
        return hook;
    }
}
