package fixture.order;

import org.springframework.core.Ordered;
import org.springframework.stereotype.Component;

/** Ordered, returning a field its constructor sets to a constant: order 20. */
@Component
public class FieldOrder implements Ordered {
    private final int order;

    public FieldOrder() {
        this.order = 20;
    }

    @Override
    public int getOrder() {
        return order;
    }
}
