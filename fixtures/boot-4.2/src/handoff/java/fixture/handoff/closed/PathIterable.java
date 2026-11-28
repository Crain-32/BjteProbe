package fixture.handoff.closed;

import java.util.Collections;
import java.util.Iterator;

/** An application iterable whose {@code iterator()} writes into the array it was made with. */
public class PathIterable implements Iterable<String> {
    private final String[] paths;

    public PathIterable(String[] paths) {
        this.paths = paths;
    }

    @Override
    public Iterator<String> iterator() {
        paths[0] = "/b/**";
        return Collections.emptyIterator();
    }
}
