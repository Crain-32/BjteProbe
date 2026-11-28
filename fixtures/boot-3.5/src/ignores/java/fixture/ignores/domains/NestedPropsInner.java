package fixture.ignores.domains;

public class NestedPropsInner {
    private String x;

    public String getX() {
        return x;
    }

    public void setX(String x) {
        Makes.propsNested();
        this.x = x;
    }
}
