package fixture.ignores.live;

import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

/** A selector and a registrar, each a bean row; what they name by string or class literal is made by Spring. */
@Configuration
@Import({LiveSelector.class, LiveRegistrar.class})
public class LiveImports {
}
