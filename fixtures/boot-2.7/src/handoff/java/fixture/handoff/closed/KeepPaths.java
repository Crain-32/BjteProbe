package fixture.handoff.closed;

/** The application's one {@link PathOp} class, which only reads. */
public class KeepPaths implements PathOp {
    @Override
    public void apply(String[] paths) {
        System.out.println(paths.length);
    }
}
