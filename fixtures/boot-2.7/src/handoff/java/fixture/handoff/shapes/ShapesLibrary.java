package fixture.handoff.shapes;

/** Code the analysis doesn't see (an interface no class implements): it may write into what it is given. */
public interface ShapesLibrary {
    void any(Object value);
}
