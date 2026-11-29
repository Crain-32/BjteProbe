package fixture.reach;

/** The pricing the controller starts with. */
public class FlatPricing implements Pricing {
    @Override
    public long price(int items) {
        return 10L * items;
    }
}
