package fixture.reach;

/** A Tool. */
public class Hammer implements Tool {
    @Override
    public String use(String what) {
        return "hammer " + what;
    }
}
