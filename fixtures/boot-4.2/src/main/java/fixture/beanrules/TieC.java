package fixture.beanrules;

import jakarta.annotation.Priority;

@Priority(1)
public class TieC implements TiePort {
    @Override
    public String go(String what) {
        return "TieC:" + what;
    }
}
