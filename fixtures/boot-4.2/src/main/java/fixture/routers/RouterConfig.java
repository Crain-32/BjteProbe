package fixture.routers;

import static org.springframework.web.servlet.function.RequestPredicates.GET;
import static org.springframework.web.servlet.function.RequestPredicates.POST;
import static org.springframework.web.servlet.function.RequestPredicates.PUT;
import static org.springframework.web.servlet.function.RequestPredicates.accept;
import static org.springframework.web.servlet.function.RequestPredicates.contentType;
import static org.springframework.web.servlet.function.RequestPredicates.method;
import static org.springframework.web.servlet.function.RequestPredicates.param;
import static org.springframework.web.servlet.function.RequestPredicates.path;
import static org.springframework.web.servlet.function.RequestPredicates.version;
import static org.springframework.web.servlet.function.RouterFunctions.route;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.function.RouterFunction;
import org.springframework.web.servlet.function.RouterFunctions;
import org.springframework.web.servlet.function.ServerResponse;

/**
 * WebMvc.fn router functions, mapped by Spring MVC's RouterFunctionMapping: the builder with path(..) and nest(..) (a
 * Consumer and a Supplier), and the static route(..).andRoute(..) form; method references and lambdas; a negated
 * predicate; Framework 7's version(..) predicate. FilterChainSecurityConfig's /public/** permitAll reaches GET
 * /public/routes/{id} for sure, and its POST /admin/** hasRole(ADMIN) reaches POST /admin/routes.
 */
@Configuration
public class RouterConfig {
    @Bean
    public RouterFunction<ServerResponse> orderRoutes(OrderHandler orders) {
        return route()
                .path("/orders", builder -> builder
                        .GET("/{id}", orders::get)
                        .POST(contentType(MediaType.APPLICATION_JSON), orders::create)
                        .GET("", accept(MediaType.APPLICATION_JSON), orders::list)
                        .GET("/latest", version("1.1"), orders::list))
                .nest(accept(MediaType.TEXT_PLAIN), builder -> builder
                        .GET("/orders-text", request -> ServerResponse.ok().body("orders")))
                .path("/catalog", () -> route(GET("/items"), orders::list))
                .before(request -> request)
                .build();
    }

    @Bean
    public RouterFunction<ServerResponse> staticRoutes(OrderHandler orders) {
        return RouterFunctions.route(GET("/public/routes/{id}"), orders::get)
                .andRoute(POST("/admin/routes").or(PUT("/admin/routes")), orders::create)
                .andRoute(path("/internal/**").negate().and(method(HttpMethod.DELETE)), request -> ServerResponse.noContent().build())
                .andNest(path("/v2"), route(GET("/orders"), orders::list)
                        .andRoute(GET("/search").and(param("q", "all")), orders::list));
    }

    /**
     * Routes chained onto a built router: build() makes the RouterFunction, and each call after it adds one route, as
     * Spring maps it: andRoute(..), and(..), andNest(..) and andOther(..), one row each.
     */
    @Bean
    public RouterFunction<?> chainedRoutes(OrderHandler orders) {
        return route()
                .GET("/chained/built", orders::list)
                .build()
                .andRoute(GET("/chained/and-route"), orders::list)
                .and(route(GET("/chained/and"), orders::list))
                .andNest(path("/chained/nest"), route(GET("/inner"), orders::list))
                .andOther(route(GET("/chained/and-other"), orders::list));
    }
}
