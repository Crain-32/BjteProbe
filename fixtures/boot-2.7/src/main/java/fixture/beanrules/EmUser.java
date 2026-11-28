package fixture.beanrules;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

/** Spring injects nothing into either field: no bean has the qualifier "emNone", and no bean is an EmGhost. */
@Component
public class EmUser {
    @Autowired(required = false)
    @Qualifier("emNone")
    private EmPort port;
    @Autowired(required = false)
    private EmGhost ghost;

    public String go(String what) {
        return port.go(what);
    }

    public String boo(String what) {
        return ghost.boo(what);
    }
}
