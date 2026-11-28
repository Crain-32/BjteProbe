package fixture.qualified;

import org.springframework.stereotype.Component;

@Component
public class BeanDock implements Dock {
    @Override
    public void moor(String ship) {
        System.out.println("bean " + ship);
    }
}
