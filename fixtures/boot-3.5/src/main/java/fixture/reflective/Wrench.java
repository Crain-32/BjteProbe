package fixture.reflective;

/** Not a bean: what Workshop hands the workers it makes. */
public class Wrench implements Tool {
    @Override
    public void use(String job) {
        System.out.println("wrench " + job);
    }
}
