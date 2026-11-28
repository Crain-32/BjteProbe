package fixture.qualified;

import org.springframework.stereotype.Component;

/**
 * Two Gauge beans fit, and the parameter is named highGauge. Framework 5.3 checks @Priority before the name, so it
 * injects LowGauge; 6.2 on checks the name first, so HighGauge.
 */
@Component
public class Dial {
    private final Gauge gauge;

    public Dial(Gauge highGauge) {
        this.gauge = highGauge;
    }

    public String show(String what) {
        return gauge.read(what);
    }
}
