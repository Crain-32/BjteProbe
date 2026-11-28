package fixture.qualified;

import javax.annotation.Priority;
import org.springframework.stereotype.Component;

@Priority(1)
@Component
public class LowGauge implements Gauge {
    @Override
    public String read(String what) {
        return "LowGauge:" + what;
    }
}
