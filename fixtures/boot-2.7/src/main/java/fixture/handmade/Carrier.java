package fixture.handmade;

/**
 * Three application implementations. Only TruckCarrier is a bean; BikeCarrier is made with new, and VanCarrier only by
 * code the fixture doesn't show.
 */
public interface Carrier {
    void carry(String parcel);
}
