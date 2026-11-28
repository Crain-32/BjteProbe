package fixture.beanparity;

/** Not a bean: the class hierarchy lists it, Spring never injects it. */
public class BpPortImpl implements BpPort {
    @Override
    public String go(String what) {
        return "BpPortImpl:" + what;
    }
}
