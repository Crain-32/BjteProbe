package fixture.qualified;

import org.springframework.stereotype.Component;

/** Injected with the custom qualifier @Express: FastLane, in every version. */
@Component
public class Junction {
    private final Lane lane;

    public Junction(@Express Lane lane) {
        this.lane = lane;
    }

    public void open(String car) {
        lane.pass(car);
    }
}
