package fixture.beanrules;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

@Primary
@Component("rsAlpha")
public class RsAlpha implements RsGate {
    @Override
    public String open(String what) {
        return "RsAlpha:" + what;
    }
}
