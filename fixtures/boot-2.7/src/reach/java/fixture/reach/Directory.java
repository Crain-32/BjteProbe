package fixture.reach;

import org.springframework.stereotype.Component;

/** Looks a user up through the Gateway: the outbound call is two calls below the handler. */
@Component
public class Directory {
    private final Gateway gateway;

    public Directory(Gateway gateway) {
        this.gateway = gateway;
    }

    public String lookup(String id) {
        return gateway.call("/users/" + id);
    }
}
