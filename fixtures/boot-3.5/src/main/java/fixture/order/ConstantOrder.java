package fixture.order;

import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/** Ordered, returning a constant: order 5. */
@Component
public class ConstantOrder implements Ordered {
    @Override
    public int getOrder() {
        return 5;
    }
}
