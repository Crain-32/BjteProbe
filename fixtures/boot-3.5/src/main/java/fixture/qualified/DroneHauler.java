package fixture.qualified;

import org.springframework.stereotype.Component;

/** A Hauler bean named "drone". */
@Component("drone")
public class DroneHauler implements Hauler {
    @Override
    public void carry(String parcel) {
        System.out.println("drone " + parcel);
    }
}
