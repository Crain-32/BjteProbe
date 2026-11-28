package fixture.beanparity;

import org.springframework.stereotype.Component;

/** Not Comparable. */
@Component
public class BpPear implements BpFruit {
    @Override
    public String eat(String what) {
        return "BpPear:" + what;
    }
}
