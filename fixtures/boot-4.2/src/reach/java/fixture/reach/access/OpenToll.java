package fixture.reach.access;

/** Overrides Toll#levy (same package) and makes it public, so a subclass in any package overrides both. */
public class OpenToll extends Toll {
    @Override
    public void levy() {
        Stamp.openToll();
    }
}
