package fixture.beanrules;

import jakarta.annotation.Priority;

@Priority(5)
public class TieB implements TiePort {
    @Override
    public String go(String what) {
        return "TieB:" + what;
    }
}
