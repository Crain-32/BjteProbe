package fixture.ignores.domains;

import org.springframework.stereotype.Component;

/** The bean Spring gives Target: it stays under ignoreDeadCode. */
@Component
public class BeanPort implements Port {
    public void go() {
    }
}
