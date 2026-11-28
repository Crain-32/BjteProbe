package fixture.beanparity;

import org.springframework.stereotype.Component;

@Component
public class BpSoloImpl implements BpSolo {
    @Override
    public String shine(String what) {
        return "BpSoloImpl:" + what;
    }
}
