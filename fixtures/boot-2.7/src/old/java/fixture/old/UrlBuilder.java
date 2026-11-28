package fixture.old;

/** Compiled with --release 8: string concatenation is a StringBuilder chain, and Inner reaches base and secret() through access$000/access$100. */
public class UrlBuilder {
    private final String base;

    public UrlBuilder(String base) {
        this.base = base;
    }

    public String userUrl(String id) {
        return base + "/users/" + id;
    }

    public String innerPath() {
        return new Inner().path();
    }

    private String secret() {
        return "/inner";
    }

    class Inner {
        String path() {
            return base + secret();
        }
    }
}
