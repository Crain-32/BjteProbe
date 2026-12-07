package fixture.startup;

import org.springframework.stereotype.Component;

/**
 * A scanned component nested as {@code DollarOuter$$Inner}: Framework 5.3 cuts its default name at {@code $$}, the CGLIB
 * separator, to {@code dollarOuter}, this class's own, and the scanner refuses the two (ConflictingBeanDefinitionException).
 * Framework 6.2 on starts with both.
 */
@Component
public class DollarOuter {
    /** Named with a leading {@code $}, so its binary name is {@code DollarOuter$$Inner}. */
    @Component
    public static class $Inner {
    }
}
