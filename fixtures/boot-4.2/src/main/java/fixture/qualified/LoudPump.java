package fixture.qualified;

import org.springframework.stereotype.Component;

@Component
public class LoudPump implements Pump {
    @Override
    public void pump(String what) {
        System.out.println("loud " + what);
    }
}
