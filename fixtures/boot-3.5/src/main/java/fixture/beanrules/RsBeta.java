package fixture.beanrules;

import org.springframework.stereotype.Component;

@Component("rsBeta")
public class RsBeta implements RsGate {
    @Override
    public String open(String what) {
        return "RsBeta:" + what;
    }
}
