package fixture.ignores.live;

import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;

/** Named only in META-INF/spring.factories. */
public class LiveEnvironmentPostProcessor implements org.springframework.boot.env.EnvironmentPostProcessor {
    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Makes.factories();
    }
}
