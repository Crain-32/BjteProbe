package fixture.config;

import fixture.web.Greeting;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class FeatureConfig {
    @Bean
    @ConditionalOnProperty(prefix = "fixture", name = "feature", havingValue = "on")
    public Greeting featureGreeting(UsersSettings settings) {
        return new Greeting(settings.endpoint());
    }
}
