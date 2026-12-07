package fixture.order;

import javax.annotation.Priority;
import org.springframework.stereotype.Component;

/** {@code @Priority}, which Spring reads when there is no @Order: order 7. */
@Component
@Priority(7)
public class PriorityOrder {
}
