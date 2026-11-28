package fixture.handmade;

import org.springframework.stereotype.Component;

/** The application's own code that makes beans' classes with new. */
@Component
public class ParcelDesk {
    private final Carrier carrier;
    private final ParcelEscort spare;

    public ParcelDesk(Carrier carrier) {
        this.carrier = carrier;
        // A parameter Spring injects: the Carrier beans.
        this.spare = new ParcelEscort(carrier);
    }

    /** A ParcelDispatch the application makes itself, with a carrier that isn't a bean. */
    public ParcelDispatch byBike() {
        return new ParcelDispatch(new BikeCarrier());
    }

    /** An ParcelEscort given this bean's own injected field: the Carrier beans. */
    public ParcelEscort escort() {
        return new ParcelEscort(this.carrier);
    }

    public ParcelEscort spare() {
        return spare;
    }
}
