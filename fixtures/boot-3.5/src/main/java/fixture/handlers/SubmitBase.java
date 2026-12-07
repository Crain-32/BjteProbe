package fixture.handlers;

/** A plain class with no mapping: its submit(String) implements {@code SubmitApi<String>} in SubmitController. */
public class SubmitBase {
    public String submit(String body) {
        return body;
    }
}
