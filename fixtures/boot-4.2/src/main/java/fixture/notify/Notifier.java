package fixture.notify;

/** Two implementations; only one is a bean, so bean-aware call resolution picks it where class hierarchy can't. */
public interface Notifier {
    String send(String message);
}
