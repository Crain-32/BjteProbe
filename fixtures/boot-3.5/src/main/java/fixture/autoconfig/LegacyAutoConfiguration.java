package fixture.autoconfig;

import org.springframework.context.annotation.Configuration;

/**
 * Registered under the EnableAutoConfiguration key of META-INF/spring.factories. Boot 3.0 stopped reading that, but
 * this class is also in a component-scanned package: Boot 2.7 excludes it from scanning as an auto-configuration;
 * Boot 3 no longer knows it is one, so scanning picks it up as a plain @Configuration.
 */
@Configuration(proxyBeanMethods = false)
public class LegacyAutoConfiguration {
}
