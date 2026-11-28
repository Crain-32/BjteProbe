package fixture.ignores.domains;

/** The data binder calls its setter: GET /domains/form?name=a (case formSetter). */
public class FormBody {
    private String name;

    public String getName() {
        return name;
    }

    public void setName(String name) {
        Makes.formSetter();
        this.name = name;
    }
}
