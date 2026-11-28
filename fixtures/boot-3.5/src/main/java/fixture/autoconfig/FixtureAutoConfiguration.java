package fixture.autoconfig;

import java.time.Clock;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/** Registered in META-INF/spring/...AutoConfiguration.imports. */
@AutoConfiguration
public class FixtureAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public Clock fixtureClock() {
        return Clock.systemUTC();
    }
}
