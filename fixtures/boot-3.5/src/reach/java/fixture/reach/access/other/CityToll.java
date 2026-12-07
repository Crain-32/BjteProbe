package fixture.reach.access.other;

import fixture.reach.access.OpenToll;
import fixture.reach.access.Stamp;
import org.springframework.stereotype.Component;

/** The only Toll bean: overrides OpenToll#levy, and through it Toll#levy, though Toll's is package-private elsewhere. */
@Component
public class CityToll extends OpenToll {
    @Override
    public void levy() {
        Stamp.cityToll();
    }
}
