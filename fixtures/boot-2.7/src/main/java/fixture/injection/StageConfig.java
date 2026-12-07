package fixture.injection;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * declaredStage is declared a Stage but makes a FastStage: Spring matches it as a FastStage only once it has created
 * it, so a FastStage point gets fastStage alone, or fails with two candidates, by the order the beans are created in.
 */
@Configuration
public class StageConfig {
    @Bean
    public Stage declaredStage() {
        return new FastStage();
    }

    @Bean
    public FastStage fastStage() {
        return new FastStage();
    }
}
