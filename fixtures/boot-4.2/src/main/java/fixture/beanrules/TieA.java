package fixture.beanrules;

import jakarta.annotation.Priority;

@Priority(5)
public class TieA implements TiePort {
    @Override
    public String go(String what) {
        return "TieA:" + what;
    }
}
