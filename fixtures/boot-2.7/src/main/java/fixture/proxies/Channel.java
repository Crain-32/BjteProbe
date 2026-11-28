package fixture.proxies;

/** Two beans implement it, each under a profile: until the profiles are known, which one serves a call is AMBIGUOUS. */
public interface Channel {
    void send(String message);
}
