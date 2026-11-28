package fixture.handmade;

/** Not a bean: only ever made with new, by ParcelDesk#byBike. */
public class BikeCarrier implements Carrier {
    @Override
    public void carry(String parcel) {
        System.out.println("bike " + parcel);
    }
}
