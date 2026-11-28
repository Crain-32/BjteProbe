package fixture.order;

import org.springframework.core.Ordered;
import org.springframework.core.PriorityOrdered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * PriorityOrdered sorts before everything else. getOrder() and @Order disagree: Spring uses getOrder() for the bean
 * itself and @Order if it is proxied, so its order is undetermined.
 */
@Component
@Order(50)
public class FirstOfAll implements PriorityOrdered {
    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
