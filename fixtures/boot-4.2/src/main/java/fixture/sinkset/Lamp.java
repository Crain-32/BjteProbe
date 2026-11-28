package fixture.sinkset;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;

/**
 * A class bean under one profile, and its subclass bean under another. A call on an injected Lamp names Lamp#shine,
 * which is itself one of its targets: Lamp#shine and BrightLamp#shine, a branch.
 */
@Service("lamp")
@Profile("dim")
public class Lamp {
    public void shine(String text) {
        System.out.println("lamp " + text);
    }
}
