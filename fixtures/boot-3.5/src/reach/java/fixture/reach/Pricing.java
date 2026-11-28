package fixture.reach;

/** How a price is worked out; no bean implements it. */
public interface Pricing {
    long price(int items);
}
