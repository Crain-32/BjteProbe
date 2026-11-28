package fixture.beanrules;

import javax.annotation.Priority;

@Priority(1)
public class TieC implements TiePort {
    @Override
    public String go(String what) {
        return "TieC:" + what;
    }
}
