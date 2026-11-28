package fixture.handmade;

/** Not a bean: makes a ParcelRelay from whatever its callers pass, which the analysis doesn't follow. */
public class RelayMaker {
    public ParcelRelay relayFor(Carrier carrier) {
        return new ParcelRelay(carrier);
    }
}
