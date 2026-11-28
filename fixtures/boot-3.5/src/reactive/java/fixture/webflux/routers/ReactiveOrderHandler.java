package fixture.webflux.routers;

import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;

/** The handler functions the WebFlux router functions' method references name. */
@Component
public class ReactiveOrderHandler {
    public Mono<ServerResponse> list(ServerRequest request) {
        return ServerResponse.ok().bodyValue("orders");
    }

    public Mono<ServerResponse> get(ServerRequest request) {
        return ServerResponse.ok().bodyValue(request.pathVariable("id"));
    }

    public Mono<ServerResponse> create(ServerRequest request) {
        return ServerResponse.status(201).build();
    }
}
