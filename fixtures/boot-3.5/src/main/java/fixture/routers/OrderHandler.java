package fixture.routers;

import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/** The handler functions the router functions' method references name: a bean whose methods take a ServerRequest. */
@Component
public class OrderHandler {
    public ServerResponse list(ServerRequest request) {
        return ServerResponse.ok().body("orders");
    }

    public ServerResponse get(ServerRequest request) {
        return ServerResponse.ok().body(request.pathVariable("id"));
    }

    public ServerResponse create(ServerRequest request) {
        return ServerResponse.status(201).build();
    }
}
