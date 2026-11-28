package fixture.beanrules;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * TieA and TieB share @Priority(5), registered before TieC's @Priority(1). Spring 5.3 (to 6.1.14) fails to start at the
 * first tie it meets; 6.1.15 on resets the tie at a lower value and injects TieC.
 */
@Configuration(proxyBeanMethods = false)
public class TieConfig {
    @Bean
    TieA tieA() {
        return new TieA();
    }

    @Bean
    TieB tieB() {
        return new TieB();
    }

    @Bean
    TieC tieC() {
        return new TieC();
    }
}
