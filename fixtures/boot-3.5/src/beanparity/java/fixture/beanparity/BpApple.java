package fixture.beanparity;

import org.springframework.stereotype.Component;

/** Not Comparable. */
@Component
public class BpApple implements BpFruit {
    @Override
    public String eat(String what) {
        return "BpApple:" + what;
    }
}
