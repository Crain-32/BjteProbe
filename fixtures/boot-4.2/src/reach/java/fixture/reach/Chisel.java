package fixture.reach;

/** A Tool. */
public class Chisel implements Tool {
    @Override
    public String use(String what) {
        return "chisel " + what;
    }
}
