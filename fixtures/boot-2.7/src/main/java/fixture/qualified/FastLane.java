package fixture.qualified;

import org.springframework.stereotype.Component;

@Express
@Component
public class FastLane implements Lane {
    @Override
    public void pass(String car) {
        System.out.println("FastLane " + car);
    }
}
