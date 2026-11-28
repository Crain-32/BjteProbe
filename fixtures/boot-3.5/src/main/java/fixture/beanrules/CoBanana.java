package fixture.beanrules;

import org.springframework.stereotype.Component;

@Component
public class CoBanana implements CoFruit {
    @Override
    public String eat(String what) {
        return "CoBanana:" + what;
    }
}
