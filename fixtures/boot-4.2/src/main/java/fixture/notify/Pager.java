package fixture.notify;

/**
 * Two beans: a component, and a @Bean declared as this interface. The bean model can't see the second one's class, so
 * bean-aware call resolution must not narrow calls on a Pager to the first.
 */
public interface Pager {
    String page(String message);
}
