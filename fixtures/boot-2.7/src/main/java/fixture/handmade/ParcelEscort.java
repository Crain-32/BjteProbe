package fixture.handmade;

import org.springframework.stereotype.Service;

/**
 * A bean whose Carrier is injected, which the application also makes itself from values Spring injects too
 * (ParcelDesk's constructor parameter, and its injected field): a call on its field stays the Carrier beans'.
 */
@Service
public class ParcelEscort {
    private final Carrier carrier;

    public ParcelEscort(Carrier carrier) {
        this.carrier = carrier;
    }

    public void guard(String parcel) {
        carrier.carry(parcel);
    }
}
