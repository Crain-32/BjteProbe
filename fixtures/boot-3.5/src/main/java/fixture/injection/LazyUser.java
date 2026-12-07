package fixture.injection;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/**
 * {@code @Lazy} points: Spring injects a proxy that looks the bean up when first used, so it starts although no bean is
 * an Absent (that first use fails); the Tally proxy resolves to tally.
 */
@Component
public class LazyUser {
    @Autowired
    @Lazy
    private Absent absentLater;

    @Autowired
    @Lazy
    private Tally tallyLater;
}
