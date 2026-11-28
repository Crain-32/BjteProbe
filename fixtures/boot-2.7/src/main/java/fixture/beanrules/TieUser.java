package fixture.beanrules;

import org.springframework.stereotype.Component;

@Component
public class TieUser {
    private final TiePort port;

    public TieUser(TiePort port) {
        this.port = port;
    }

    public String go(String what) {
        return port.go(what);
    }
}
