package fixture.reach.access;

/** A package-private method: ForeignTariff, in another package, declares rate too, and doesn't override it. */
public class Tariff {
    void rate() {
        Stamp.tariff();
    }
}
