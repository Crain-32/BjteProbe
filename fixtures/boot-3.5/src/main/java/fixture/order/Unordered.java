package fixture.order;

import org.springframework.stereotype.Component;

/** No order at all: Spring's default, Ordered.LOWEST_PRECEDENCE. */
@Component
public class Unordered {
}
