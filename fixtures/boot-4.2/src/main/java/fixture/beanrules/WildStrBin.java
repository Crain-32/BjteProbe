package fixture.beanrules;

import org.springframework.stereotype.Component;

@Component
public class WildStrBin implements WildBin<String> {
    @Override
    public String dump(String what) {
        return "WildStrBin:" + what;
    }
}
