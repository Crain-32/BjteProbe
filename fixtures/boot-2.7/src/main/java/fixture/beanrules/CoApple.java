package fixture.beanrules;

import org.springframework.stereotype.Component;

@Component
public class CoApple implements CoFruit {
    @Override
    public String eat(String what) {
        return "CoApple:" + what;
    }
}
