package fixture.handoff.held;

import java.util.List;
import java.util.Map;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/**
 * Code the tracer doesn't follow (an interface call), given objects that hold a chain's HttpSecurity: a mutable list, a
 * map, a holder set with a setter or a field write.
 */
public interface ChainLibrary {
    void configureAll(List<HttpSecurity> chains);

    void configureEach(Map<String, HttpSecurity> chains);

    void apply(ChainHolder holder);
}
