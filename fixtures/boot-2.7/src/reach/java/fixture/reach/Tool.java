package fixture.reach;

/** Five implementations, more than the spring domain's call resolution lists (4): a call on a Tool gives up there. */
public interface Tool {
    String use(String what);
}
