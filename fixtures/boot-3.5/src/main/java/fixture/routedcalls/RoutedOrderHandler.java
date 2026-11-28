package fixture.routedcalls;

import fixture.proxies.AuditPort;
import fixture.proxies.Order;
import fixture.proxies.OrderService;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.function.ServerRequest;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * A router function's handler that calls a @Transactional service: the call on the injected OrderService runs
 * OrderService#place through its proxy, as a controller's would. It records the request's id through the JDK proxy bean
 * AuditPort, whose calls run AuditHandler#invoke.
 */
@Component
public class RoutedOrderHandler {
    private final OrderService orders;
    private final AuditPort audit;

    public RoutedOrderHandler(OrderService orders, AuditPort audit) {
        this.orders = orders;
        this.audit = audit;
    }

    public ServerResponse create(ServerRequest request) {
        String id = request.pathVariable("id");
        orders.place(new Order(id, 1));
        audit.record(id);
        return ServerResponse.status(201).build();
    }
}
