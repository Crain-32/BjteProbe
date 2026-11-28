package fixture.qualified;

import org.springframework.stereotype.Component;

@Component
public class SlowLane implements Lane {
    @Override
    public void pass(String car) {
        System.out.println("SlowLane " + car);
    }
}
