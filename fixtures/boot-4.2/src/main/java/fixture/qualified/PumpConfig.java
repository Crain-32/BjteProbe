package fixture.qualified;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class PumpConfig {
    /** Declared as Pump, whose class has no @Qualifier; the object, a QuietPump, has @Qualifier("quiet"). */
    @Bean
    public Pump hush() {
        return new QuietPump();
    }
}
