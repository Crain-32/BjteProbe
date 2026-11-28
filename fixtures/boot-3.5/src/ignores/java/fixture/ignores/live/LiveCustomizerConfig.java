package fixture.ignores.live;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;

/** A customizer bean whose object is made by reflection: Spring runs it; m.customizerBean has no row for its class. */
@Configuration
public class LiveCustomizerConfig {
    @Bean
    WebSecurityCustomizer reflected() throws Exception {
        return ReflectedCustomizer.class.getDeclaredConstructor().newInstance();
    }
}
