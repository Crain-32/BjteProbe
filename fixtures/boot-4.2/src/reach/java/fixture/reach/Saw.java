package fixture.reach;

/** A Tool. */
public class Saw implements Tool {
    @Override
    public String use(String what) {
        return "saw " + what;
    }
}
