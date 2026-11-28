package fixture.routedcalls;

import static org.springframework.web.servlet.function.RequestPredicates.POST;
import static org.springframework.web.servlet.function.RouterFunctions.route;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.ServerResponse;

/** One WebMvc.fn route to a handler that calls a @Transactional service. */
@Configuration
public class RoutedOrderRoutes {
    @Bean
    public RouterFunction<ServerResponse> routedOrders(RoutedOrderHandler handler) {
        return route(POST("/routed/orders/{id}"), handler::create);
    }
}
