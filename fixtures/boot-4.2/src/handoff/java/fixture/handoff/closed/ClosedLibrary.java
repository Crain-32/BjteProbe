package fixture.handoff.closed;

import java.util.function.Consumer;

/** Code the scan doesn't see: a library's consumer. */
public interface ClosedLibrary {
    Consumer<String[]> sink();
}
