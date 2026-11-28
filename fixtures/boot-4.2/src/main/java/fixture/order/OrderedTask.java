package fixture.order;

import org.springframework.core.Ordered;

/** Not a component: OrderConfig makes it a bean. Ordered: order 9. */
public class OrderedTask implements Runnable, Ordered {
    @Override
    public void run() {
    }

    @Override
    public int getOrder() {
        return 9;
    }
}
