package fixture.handoff.closed;

/** An application functional interface: a lambda may implement it, besides {@link KeepPaths}. */
public interface PathOp {
    void apply(String[] paths);
}
