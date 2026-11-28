package fixture.beanparity;

import org.springframework.stereotype.Component;

@Component
public class BpLime implements BpCitrus {
    @Override
    public String peel(String what) {
        return "BpLime:" + what;
    }
}
