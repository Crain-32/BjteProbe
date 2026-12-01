package fixture.reach.access;

/**
 * A package-private method overridden from another package through a class between (JVMS 5.4.5): OpenToll, in this
 * package, overrides it with a public levy, which CityToll, in another package, overrides.
 */
public class Toll {
    void levy() {
        Stamp.toll();
    }
}
