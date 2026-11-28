package fixture.beanparity;

import org.springframework.stereotype.Component;

@Component("resB")
public class ResB implements BpGate {
    @Override
    public String open(String what) {
        return "ResB:" + what;
    }
}
