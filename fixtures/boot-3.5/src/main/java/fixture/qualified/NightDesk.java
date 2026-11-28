package fixture.qualified;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** Makes a HaulEscort itself, with the Hauler Spring injects under @Qualifier("drone"). */
@Component
public class NightDesk {
    private final HaulEscort spare;

    public NightDesk(@Qualifier("drone") Hauler hauler) {
        this.spare = new HaulEscort(hauler);
    }

    public HaulEscort spare() {
        return spare;
    }
}
