package fixture.beanparity;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

@Primary
@Component
public class ResA implements BpGate {
    @Override
    public String open(String what) {
        return "ResA:" + what;
    }
}
