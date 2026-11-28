package fixture.proxies;

/** Implemented by a JDK proxy: calls on the bean run AuditHandler#invoke. */
public interface AuditPort {
    void record(String event);
}
