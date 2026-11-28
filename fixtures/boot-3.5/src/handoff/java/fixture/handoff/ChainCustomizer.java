package fixture.handoff;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/**
 * An application interface a chain is handed to (handoff (a)): the tracer doesn't resolve an interface call to its
 * implementations, so {@code customizer.customize(http)} gives the chain to code it doesn't follow.
 */
public interface ChainCustomizer {
    void customize(HttpSecurity http) throws Exception;
}
