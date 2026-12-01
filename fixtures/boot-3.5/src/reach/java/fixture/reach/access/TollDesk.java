package fixture.reach.access;

import org.springframework.stereotype.Component;

/** Spring injects the only Toll bean, a CityToll; the call (invokevirtual Toll.levy) runs CityToll#levy. */
@Component
public class TollDesk {
    private final Toll toll;

    public TollDesk(Toll toll) {
        this.toll = toll;
    }

    public void run() {
        toll.levy();
    }
}
