package fixture.beanrules;

import org.springframework.stereotype.Component;

@Component
public class WildIntBin implements WildBin<Integer> {
    @Override
    public String dump(String what) {
        return "WildIntBin:" + what;
    }
}
