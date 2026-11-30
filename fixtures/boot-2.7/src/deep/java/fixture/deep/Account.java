package fixture.deep;

/** What the repository returns: its secret is what the chains carry to the endpoints' bodies. */
public class Account {
    private final Long id;
    private final String secret;

    public Account(Long id, String secret) {
        this.id = id;
        this.secret = secret;
    }

    public Long getId() {
        return id;
    }

    public String getSecret() {
        return secret;
    }
}
