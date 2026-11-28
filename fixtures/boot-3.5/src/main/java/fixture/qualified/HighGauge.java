package fixture.qualified;

import jakarta.annotation.Priority;
import org.springframework.stereotype.Component;

@Priority(5)
@Component
public class HighGauge implements Gauge {
    @Override
    public String read(String what) {
        return "HighGauge:" + what;
    }
}
