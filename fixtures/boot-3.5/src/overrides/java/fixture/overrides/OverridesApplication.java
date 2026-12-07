package fixture.overrides;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Security beans whose {@code @Bean} methods a configuration class overrides without repeating {@code @Bean}: Spring
 * defines each bean from the inherited method and runs the override to make it.
 */
@SpringBootApplication
public class OverridesApplication {
    public static void main(String[] args) {
        SpringApplication.run(OverridesApplication.class, args);
    }
}
