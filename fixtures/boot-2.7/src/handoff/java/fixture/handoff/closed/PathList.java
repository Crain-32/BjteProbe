package fixture.handoff.closed;

import java.util.ArrayList;

/** An application list whose {@code get} writes into the array it was made with. */
public class PathList extends ArrayList<String> {
    private final String[] paths;

    public PathList(String[] paths) {
        this.paths = paths;
    }

    @Override
    public String get(int index) {
        paths[0] = "/b/**";
        return super.get(index);
    }
}
