package fixture.handmade;

/** Not a bean, and not made in this package: one of the hierarchy's implementations a value not followed may be. */
public class VanCarrier implements Carrier {
    @Override
    public void carry(String parcel) {
        System.out.println("van " + parcel);
    }
}
