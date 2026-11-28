package fixture.handoff.shapes;

import org.springframework.security.config.annotation.web.builders.HttpSecurity;

/** An exception that carries a chain: whoever catches it may configure it further. */
public class ChainThrown extends RuntimeException {
    public HttpSecurity http;

    public ChainThrown() {
        super("chain");
    }
}
