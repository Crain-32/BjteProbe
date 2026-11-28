package fixture.handoff.shapes;

/** An exception that carries a pattern array: whoever catches it may write into the array. */
public class PathsThrown extends RuntimeException {
    public final String[] paths;

    public PathsThrown(String[] paths) {
        super("paths");
        this.paths = paths;
    }
}
