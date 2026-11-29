package fixture.reach;

/** A Tool. */
public class Wrench implements Tool {
    @Override
    public String use(String what) {
        return "wrench " + what;
    }
}
