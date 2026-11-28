package fixture.handmade;

import org.springframework.stereotype.Component;

/** The only Carrier bean: what Spring injects wherever a Carrier is asked for. */
@Component
public class TruckCarrier implements Carrier {
    @Override
    public void carry(String parcel) {
        System.out.println("truck " + parcel);
    }
}
