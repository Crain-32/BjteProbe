package fixture.qualified;

import org.springframework.stereotype.Component;

@Component("beacon")
public class BeaconSignal implements Signal {
    @Override
    public void send(String message) {
        System.out.println("beacon " + message);
    }
}
