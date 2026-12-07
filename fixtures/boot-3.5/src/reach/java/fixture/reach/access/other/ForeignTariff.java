package fixture.reach.access.other;

import fixture.reach.access.Stamp;
import fixture.reach.access.Tariff;
import org.springframework.stereotype.Component;

/** The only Tariff bean: its rate is package-private in another package than Tariff's, so it overrides nothing. */
@Component
public class ForeignTariff extends Tariff {
    void rate() {
        Stamp.foreignTariff();
    }
}
