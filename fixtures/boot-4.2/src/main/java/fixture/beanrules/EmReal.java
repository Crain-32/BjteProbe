package fixture.beanrules;

import org.springframework.stereotype.Component;

@Component
public class EmReal implements EmPort {
    @Override
    public String go(String what) {
        return "EmReal:" + what;
    }
}
