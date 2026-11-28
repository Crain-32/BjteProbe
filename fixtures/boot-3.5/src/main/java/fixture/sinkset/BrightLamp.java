package fixture.sinkset;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

@Service("brightLamp")
@Profile("bright")
public class BrightLamp extends Lamp {
    @Override
    public void shine(String text) {
        System.out.println("bright " + text);
    }
}
