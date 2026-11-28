package fixture.ignores.domains;

/** Jackson calls its setter (case jsonSetter). */
public class SetterBody {
    private String name;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        Makes.jsonSetter();
        this.name = name;
    }
}
