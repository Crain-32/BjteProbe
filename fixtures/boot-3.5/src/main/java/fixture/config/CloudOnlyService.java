package fixture.config;

import org.springframework.context.annotation.Conditional;
import org.springframework.stereotype.Component;

/**
 * A bean behind a bare {@code @Conditional}: its condition class runs in the application, so whether the bean exists
 * is unknown without running it.
 */
@Component
@Conditional(OnCloud.class)
public class CloudOnlyService {
}
