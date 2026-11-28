package fixture.ignores.domains;

import org.springframework.stereotype.Component;

/** A bean made by hand too, with a port each case gives it: {@code run()}'s targets are the ports of the code reached. */
@Component
public class Target {
    private final Port port;

    public Target(Port port) {
        this.port = port;
    }

    public void run() {
        port.go();
    }
}
