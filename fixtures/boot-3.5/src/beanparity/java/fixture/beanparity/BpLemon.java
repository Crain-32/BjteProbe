package fixture.beanparity;

import org.springframework.stereotype.Component;

@Component
public class BpLemon implements BpCitrus {
    @Override
    public String peel(String what) {
        return "BpLemon:" + what;
    }
}
