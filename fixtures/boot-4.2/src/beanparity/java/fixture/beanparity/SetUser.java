package fixture.beanparity;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Optional setters. No bean is a BpPort: Spring starts, doesn't call setPort (AutowiredMethodElement skips an
 * {@code @Autowired(required = false)} method with an argument it can't resolve), nor setBoth, though BpGate has beans,
 * and leaves nullable null (an annotation named Nullable makes a point optional). Every field stays null: port, gate
 * and nullable, so go, open and goNullable each call a method on null.
 */
@Component
public class SetUser {
    private BpPort port;
    private BpGate gate;
    @Autowired
    @Nullable
    private BpPort nullable;

    @Autowired(required = false)
    public void setPort(BpPort port) {
        this.port = port;
    }

    @Autowired(required = false)
    public void setBoth(BpPort port, BpGate gate) {
        this.gate = gate;
    }

    public String go(String what) {
        return port.go(what);
    }

    public String open(String what) {
        return gate.open(what);
    }

    public String goNullable(String what) {
        return nullable.go(what);
    }
}
