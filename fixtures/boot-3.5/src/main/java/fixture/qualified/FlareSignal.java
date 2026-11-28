package fixture.qualified;

import org.springframework.stereotype.Component;

@Component("flare")
public class FlareSignal implements Signal {
    @Override
    public void send(String message) {
        System.out.println("flare " + message);
    }
}
