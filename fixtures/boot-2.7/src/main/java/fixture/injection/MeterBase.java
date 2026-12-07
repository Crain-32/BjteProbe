package fixture.injection;

import org.springframework.context.annotation.Bean;

/** A plain superclass declaring a @Bean method, which MeterConfig inherits and overrides. */
public class MeterBase {
    @Bean
    public Meter meter() {
        return new Meter();
    }
}
