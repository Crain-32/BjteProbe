package fixture.qualified;

/** Two Gauge beans, at @Priority 1 and 5. */
public interface Gauge {
    String read(String what);
}
