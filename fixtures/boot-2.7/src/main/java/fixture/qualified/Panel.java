package fixture.qualified;

import org.springframework.stereotype.Component;

/** Two Gauge beans fit; @Priority decides: LowGauge (1), in every version. */
@Component
public class Panel {
    private final Gauge gauge;

    public Panel(Gauge gauge) {
        this.gauge = gauge;
    }

    public String show(String what) {
        return gauge.read(what);
    }
}
