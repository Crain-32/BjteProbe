package fixture.ignores.domains;

/** Jackson calls its getter when it writes the response (case jsonGetter). */
public class GetterBody {
    public String name;

    public String getLabel() {
        Makes.jsonGetter();
        return "l";
    }
}
