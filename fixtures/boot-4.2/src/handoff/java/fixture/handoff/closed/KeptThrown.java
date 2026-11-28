package fixture.handoff.closed;

/** An exception that carries an array of patterns. */
public class KeptThrown extends RuntimeException {
    public final String[] paths;

    public KeptThrown(String[] paths) {
        super("kept");
        this.paths = paths;
    }
}
