package fixture.domainsextra;

import fixture.ignores.domains.Makes;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.context.annotation.Configuration;

/** Imported; Spring processes its nested configuration (case nestedConfig). */
@Configuration
public class OuterConfig {
    @Configuration
    public static class Inner implements InitializingBean {
        @Override
        public void afterPropertiesSet() {
            Makes.nestedConfig();
        }
    }
}
