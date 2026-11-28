package fixture.reach;

/** A Tool. */
public class Drill implements Tool {
    @Override
    public String use(String what) {
        return "drill " + what;
    }
}
