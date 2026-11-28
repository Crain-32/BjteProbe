package fixture.beanrules;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** bin: WildIntBin, the only WildBin whose argument is a Number. */
@Component
public class WildUser {
    @Autowired
    private WildBin<? extends Number> bin;

    public String dump(String what) {
        return bin.dump(what);
    }
}
