package fixture.ignores.live;

import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

/** A Condition named by @Conditional: Spring makes it by the class literal and calls matches. */
@Configuration
@Conditional(LiveCondition.class)
public class LiveConditionConfig {
}
