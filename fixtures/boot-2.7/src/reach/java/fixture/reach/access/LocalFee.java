package fixture.reach.access;

import org.springframework.stereotype.Component;

/** The only Fee bean: same package as Fee, so its charge overrides Fee#charge. */
@Component
public class LocalFee extends Fee {
    @Override
    void charge() {
        Stamp.localFee();
    }
}
