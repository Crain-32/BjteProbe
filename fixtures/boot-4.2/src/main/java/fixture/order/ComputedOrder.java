package fixture.order;

import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/** Ordered, returning what only the running application knows: undetermined. */
@Component
public class ComputedOrder implements Ordered {
    @Override
    public int getOrder() {
        return Integer.getInteger("fixture.order", 3);
    }
}
