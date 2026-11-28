package fixture.handoff.escapes;

import java.util.List;

/** Code the tracer doesn't follow (an interface call), given a holder or a list of chains. */
public interface EscapeLibrary {
    void apply(EscapeHolder holder);

    void all(List<?> chains);
}
