package fixture.ignores.domains;

public class NestedInner {
    private String v;

    public String getV() {
        return v;
    }

    public void setV(String v) {
        Makes.jsonNested();
        this.v = v;
    }
}
