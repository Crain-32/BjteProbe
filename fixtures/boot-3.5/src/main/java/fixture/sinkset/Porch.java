package fixture.sinkset;

import org.springframework.stereotype.Component;

/** Calls the injected Lamp: the call names Lamp#shine, a concrete class's method, and may run either bean's. */
@Component
public class Porch {
    private final Lamp lamp;

    public Porch(Lamp lamp) {
        this.lamp = lamp;
    }

    public void greet(String text) {
        lamp.shine(text);
    }
}
