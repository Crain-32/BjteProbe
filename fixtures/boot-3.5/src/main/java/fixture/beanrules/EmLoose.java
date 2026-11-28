package fixture.beanrules;

/** An EmGhost that is no bean: what the class hierarchy lists for a call on an EmGhost. */
public class EmLoose implements EmGhost {
    @Override
    public String boo(String what) {
        return "EmLoose:" + what;
    }
}
