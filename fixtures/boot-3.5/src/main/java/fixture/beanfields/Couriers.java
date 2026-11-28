package fixture.beanfields;

/** A courier held in a static field anyone may set: what it holds isn't known to the analysis. */
public final class Couriers {
    public static Courier fallback = new SpareCourier();

    private Couriers() {
    }
}
