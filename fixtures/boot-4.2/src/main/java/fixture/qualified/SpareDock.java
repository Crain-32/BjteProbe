package fixture.qualified;

/** Not a bean, and never made: what the class hierarchy adds where the field's value isn't known. */
public class SpareDock implements Dock {
    @Override
    public void moor(String ship) {
        System.out.println("spare " + ship);
    }
}
