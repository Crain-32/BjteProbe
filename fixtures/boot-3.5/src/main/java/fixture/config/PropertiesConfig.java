package fixture.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.PropertySource;

/** Two @PropertySource annotations: javac wraps them in the @PropertySources container. */
@Configuration
@PropertySource("classpath:a.properties")
@PropertySource("classpath:b.properties")
public class PropertiesConfig {
}
