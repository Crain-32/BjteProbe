package fixture.handoff.closed;

import java.util.Collection;
import java.util.HashMap;

/** An application map whose {@code values()} writes into the array it was made with. */
public class PathMap extends HashMap<String, String> {
    private final String[] paths;

    public PathMap(String[] paths) {
        this.paths = paths;
    }

    @Override
    public Collection<String> values() {
        paths[0] = "/b/**";
        return super.values();
    }
}
