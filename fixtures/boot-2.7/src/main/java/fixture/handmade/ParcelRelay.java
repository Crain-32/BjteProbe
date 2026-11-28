package fixture.handmade;

import org.springframework.stereotype.Service;

/**
 * A bean whose Carrier is injected, which the application also makes itself from a value the analysis doesn't follow
 * (RelayMaker#relayFor's parameter, whatever its callers pass): a call on its field is UNKNOWN.
 */
@Service
public class ParcelRelay {
    private final Carrier carrier;

    public ParcelRelay(Carrier carrier) {
        this.carrier = carrier;
    }

    public void pass(String parcel) {
        carrier.carry(parcel);
    }
}
