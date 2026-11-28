package fixture.qualified;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Injected with @Qualifier("truck"): Spring injects the truck. NightDesk also makes one, with what Spring injects
 * there under @Qualifier("drone"). So a call on its field runs on either: [DroneHauler#carry, TruckHauler#carry], TRUE.
 */
@Service
public class HaulEscort {
    private final Hauler hauler;

    public HaulEscort(@Qualifier("truck") Hauler hauler) {
        this.hauler = hauler;
    }

    public void guard(String parcel) {
        hauler.carry(parcel);
    }
}
