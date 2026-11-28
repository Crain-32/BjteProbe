package fixture.qualified;

import org.springframework.stereotype.Component;

/** A Hauler bean named "truck". */
@Component("truck")
public class TruckHauler implements Hauler {
    @Override
    public void carry(String parcel) {
        System.out.println("truck " + parcel);
    }
}
