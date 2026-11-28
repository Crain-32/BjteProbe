package fixture.concat;

/**
 * The same source as boot-2.7's {@code fixture.old.UrlBuilder}, compiled at release 21: string concatenation is an
 * invokedynamic StringConcatFactory call, and Inner calls secret() directly as a nestmate. Lifted, both read the same.
 */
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
