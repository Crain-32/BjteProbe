package fixture.handmade;

import org.springframework.stereotype.Service;

/**
 * A bean whose Carrier is injected (TruckCarrier), which the application also makes itself with a new BikeCarrier
 * (ParcelDesk#byBike): a call on its field may run on either object, so both carry methods.
 */
@Service
public class ParcelDispatch {
    private final Carrier carrier;

    public ParcelDispatch(Carrier carrier) {
        this.carrier = carrier;
    }

    public void send(String parcel) {
        carrier.carry(parcel);
    }
}
