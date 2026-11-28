package fixture.qualified;

/** A Hauler that isn't a bean, which nothing here makes: no call on a Hauler field reaches it. */
public class BikeHauler implements Hauler {
    @Override
    public void carry(String parcel) {
        System.out.println("bike " + parcel);
    }
}
