package fixture.reach;

/** Another pricing, which usePricing may set. */
public class PremiumPricing implements Pricing {
    @Override
    public long price(int items) {
        return 25L * items + Recursion.factorial(items);
    }
}
