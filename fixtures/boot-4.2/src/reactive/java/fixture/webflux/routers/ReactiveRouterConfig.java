package fixture.webflux.routers;

import static org.springframework.web.reactive.function.server.RequestPredicates.DELETE;
import static org.springframework.web.reactive.function.server.RequestPredicates.GET;
import static org.springframework.web.reactive.function.server.RequestPredicates.accept;
import static org.springframework.web.reactive.function.server.RequestPredicates.path;
import static org.springframework.web.reactive.function.server.RequestPredicates.queryParam;
import static org.springframework.web.reactive.function.server.RouterFunctions.route;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.RouterFunctions;
import org.springframework.web.reactive.function.server.ServerResponse;

/**
 * WebFlux.fn router functions, mapped by WebFlux's RouterFunctionMapping: the builder with path(..) and nest(..), and
 * the static nest(..) and route(..).andRoute(..) forms; method references and lambdas; a negated predicate.
 * ReactivePathConfig's /rx-api prefix doesn't apply to them: addPathPrefix is for annotated handlers.
 */
@Configuration
public class ReactiveRouterConfig {
    @Bean
    public RouterFunction<ServerResponse> reactiveOrderRoutes(ReactiveOrderHandler orders) {
        return route()
                .path("/rx-orders", builder -> builder
                        .GET("/{id}", orders::get)
                        .POST(orders::create))
                .nest(accept(MediaType.APPLICATION_JSON), builder -> builder
                        .GET("/rx-orders-json", orders::list))
                .GET("/rx-ping", request -> ServerResponse.ok().bodyValue("pong"))
                .build();
    }

    @Bean
    public RouterFunction<ServerResponse> reactiveStaticRoutes(ReactiveOrderHandler orders) {
        return RouterFunctions.nest(path("/rx-static"), route(GET("/items"), orders::list)
                        .andRoute(GET("/search").and(queryParam("q", "all")), orders::list))
                .andRoute(DELETE("/rx-items/{id}").and(accept(MediaType.TEXT_PLAIN).negate()), orders::create);
    }

    /** Routes chained onto a built router: each call after build() adds one route, as Spring maps it. */
    @Bean
    public RouterFunction<ServerResponse> reactiveChainedRoutes(ReactiveOrderHandler orders) {
        return route()
                .GET("/rx-chained/built", orders::list)
                .build()
                .andRoute(GET("/rx-chained/and-route"), orders::list)
                .andNest(path("/rx-chained/nest"), route(GET("/{*rest}"), orders::list));
    }
}
