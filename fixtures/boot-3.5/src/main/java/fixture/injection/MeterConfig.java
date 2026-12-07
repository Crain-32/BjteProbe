package fixture.injection;

import org.springframework.context.annotation.Configuration;

/**
 * Overrides the inherited @Bean method without repeating @Bean: the bean meter is still MeterBase's definition, but
 * Spring invokes meter() on this configuration's instance, so the override runs and the bean is a PreciseMeter.
 */
@Configuration
public class MeterConfig extends MeterBase {
    @Override
    public Meter meter() {
        return new PreciseMeter();
    }
}
