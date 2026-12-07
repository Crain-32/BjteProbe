package fixture.configfiles;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

/** A property file Spring adds through @PropertySource, below the config files. */
@Configuration(proxyBeanMethods = false)
@PropertySource("classpath:fixture-extra.properties")
public class ExtraSourceConfig {
    @Value("${fixture.extra:none}")
    String extra;

    // application.properties sets it too, and wins.
    @Value("${fixture.shared:none}")
    String shared;

    @Bean
    @ConditionalOnProperty(name = "fixture.extra", havingValue = "v")
    public String extraBean() {
        return "extra";
    }
}
