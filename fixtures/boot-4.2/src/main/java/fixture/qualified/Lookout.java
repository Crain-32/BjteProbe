package fixture.qualified;

import org.springframework.stereotype.Component;

/** Two Signal beans fit; the parameter's name, flare, names one: FlareSignal, in every version. */
@Component
public class Lookout {
    private final Signal signal;

    public Lookout(Signal flare) {
        this.signal = flare;
    }

    public void watch(String message) {
        signal.send(message);
    }
}
