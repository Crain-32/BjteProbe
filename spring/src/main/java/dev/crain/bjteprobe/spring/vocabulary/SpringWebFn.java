package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_FRAMEWORK;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.method;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.since;

import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import java.util.ArrayList;
import java.util.List;

/**
 * Functional endpoints: router functions, one vocabulary per web stack, as Spring has one package per stack with the
 * same names in each. {@link #MVC} is WebMvc.fn ({@code org.springframework.web.servlet.function}, spring-webmvc)
 * and {@link #WEBFLUX} WebFlux.fn ({@code org.springframework.web.reactive.function.server}, spring-webflux).
 *
 * <p>Checked with javap against spring-webmvc and spring-webflux 5.3.0, 5.3.31, 6.0.0, 6.1.0, 6.2.0, 6.2.19, 7.0.0 and
 * 7.1.0 (the fixtures' are 5.3.31, 6.2.19 and 7.1.0, the others from Maven Central). The API is the same in every one,
 * except:
 * <ul>
 *   <li>6.1.0 adds {@code resources(.., BiConsumer<Resource, HttpHeaders>)} overloads, on {@code RouterFunctions} and its
 *       builder;</li>
 *   <li>6.2.0 adds {@code resource(RequestPredicate, Resource[, BiConsumer])}, on both;</li>
 *   <li>7.0.0 adds {@code RequestPredicates.version(Object)} (API versioning);</li>
 *   <li>7.0.0's builder methods are generic in the response ({@code <T extends ServerResponse> GET(String,
 *       HandlerFunction<T>)}), with the same erasures as before.</li>
 * </ul>
 * The two stacks differ only where the types do: WebFlux names its parameter predicate {@code queryParam}, MVC
 * {@code param}; WebFlux's {@code RouterFunctions} also has {@code toHttpHandler} and {@code toWebHandler}; a WebFlux
 * handler returns a {@code Mono}.
 */
public final class SpringWebFn {
    /** Before the stacks, which read it. The HTTP methods the builder and {@code RequestPredicates} have a shortcut for, as their names. */
    public static final List<String> VERBS = List.of("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE", "OPTIONS");

    /** WebMvc.fn: the servlet stack's router functions. */
    public static final SpringWebFn MVC = new SpringWebFn("webmvc.fn", "org.springframework.web.servlet.function.", "param");
    /** WebFlux.fn: the reactive stack's router functions. */
    public static final SpringWebFn WEBFLUX = new SpringWebFn("webflux.fn", "org.springframework.web.reactive.function.server.", "queryParam");

    // ---- Types ----
    /** The static entry points: {@code route()}, {@code route(predicate, handler)}, {@code nest(..)}, {@code resources(..)}. */
    public final TypeSym routerFunctions;
    /** {@code RouterFunctions.Builder}: the method shortcuts, {@code route}, {@code add}, {@code nest}, {@code path}, filters, {@code build()}. */
    public final TypeSym builder;
    /** A router function: {@code and}, {@code andOther}, {@code andRoute}, {@code andNest}, {@code filter}. A bean of it is mapped. */
    public final TypeSym routerFunction;
    /** The predicate factories. */
    public final TypeSym requestPredicates;
    /** A predicate: {@code and}, {@code or}, {@code negate}. */
    public final TypeSym requestPredicate;
    public final TypeSym serverRequest;
    public final TypeSym serverResponse;
    /** {@code handle(ServerRequest)}: what a route runs. */
    public final TypeSym handlerFunction;

    // ---- RouterFunctions' static methods ----
    /** {@code route()}: a builder. Spelled with its (empty) parameters, so it isn't {@code route(predicate, handler)}. */
    public final MethodSym routeBuilder;
    /** {@code route(RequestPredicate, HandlerFunction)}: a router function of one route. */
    public final MethodSym route;
    /** {@code nest(RequestPredicate, RouterFunction)}. */
    public final MethodSym nest;
    /** Static resources: {@code resources(..)}; {@code resource(..)} from 6.2. */
    public final MethodSym resources;

    // ---- RouterFunctions.Builder ----
    /** {@code GET}, {@code HEAD}, {@code POST}, {@code PUT}, {@code PATCH}, {@code DELETE}, {@code OPTIONS}, each in four forms. */
    public final MethodSym builderVerbs;
    /** {@code route(RequestPredicate, HandlerFunction)}. */
    public final MethodSym builderRoute;
    /** {@code add(RouterFunction)}. */
    public final MethodSym builderAdd;
    /** {@code nest(RequestPredicate, Supplier<RouterFunction> | Consumer<Builder>)}. */
    public final MethodSym builderNest;
    /** {@code path(String, Supplier<RouterFunction> | Consumer<Builder>)}: {@code nest(RequestPredicates.path(pattern), ..)}. */
    public final MethodSym builderPath;
    /** {@code filter}, {@code before}, {@code after} and {@code onError}: they wrap the builder's routes, whenever added. */
    public final MethodSym builderFilters;
    /** {@code resources(..)}; {@code resource(..)} from 6.2. */
    public final MethodSym builderResources;
    /** {@code build()}: the router function. */
    public final MethodSym build;

    // ---- RouterFunction ----
    public final MethodSym andRoute;
    /** {@code and(RouterFunction)} and {@code andOther(RouterFunction)}. */
    public final MethodSym and;
    public final MethodSym andNest;
    /** {@code filter(HandlerFilterFunction)}. */
    public final MethodSym routerFilter;

    // ---- RequestPredicates' factories, and RequestPredicate's combinators ----
    public final MethodSym all;
    public final MethodSym path;
    /** {@code method(HttpMethod)} and {@code methods(HttpMethod...)}. */
    public final MethodSym method;
    /** {@code GET(String)} ... {@code OPTIONS(String)}: the method and a path. */
    public final MethodSym verbs;
    public final MethodSym accept;
    public final MethodSym contentType;
    public final MethodSym headers;
    /** MVC's {@code param(name, value|predicate)}, WebFlux's {@code queryParam(..)}. */
    public final MethodSym param;
    public final MethodSym pathExtension;
    /** {@code version(Object)}: API versioning, 7.0 on (absent in 6.2.19, present in 7.0.0 and 7.1.0). */
    public final MethodSym version;
    public final MethodSym predicateAnd;
    public final MethodSym predicateOr;
    public final MethodSym predicateNegate;

    private final String id;

    private SpringWebFn(String id, String pkg, String paramName) {
        this.id = id;
        routerFunctions = named(id, "RouterFunctions", pkg + "RouterFunctions");
        builder = named(id, "RouterFunctions.Builder", pkg + "RouterFunctions$Builder");
        routerFunction = named(id, "RouterFunction", pkg + "RouterFunction");
        requestPredicates = named(id, "RequestPredicates", pkg + "RequestPredicates");
        requestPredicate = named(id, "RequestPredicate", pkg + "RequestPredicate");
        serverRequest = named(id, "ServerRequest", pkg + "ServerRequest");
        serverResponse = named(id, "ServerResponse", pkg + "ServerResponse");
        handlerFunction = named(id, "HandlerFunction", pkg + "HandlerFunction");

        routeBuilder = method(id + ".RouterFunctions.route()", routerFunctions, always("route()", SPRING_FRAMEWORK));
        route = method(id + ".RouterFunctions.route", routerFunctions, always("route(" + pkg + "RequestPredicate, " + pkg + "HandlerFunction)",
                SPRING_FRAMEWORK));
        nest = method(id + ".RouterFunctions.nest", routerFunctions, always("nest", SPRING_FRAMEWORK));
        resources = method(id + ".RouterFunctions.resources", routerFunctions, always("resources", SPRING_FRAMEWORK),
                since("resource", SPRING_FRAMEWORK, "6.2"));

        builderVerbs = method(id + ".Builder.verbs", builder, verbs());
        builderRoute = method(id + ".Builder.route", builder, always("route", SPRING_FRAMEWORK));
        builderAdd = method(id + ".Builder.add", builder, always("add", SPRING_FRAMEWORK));
        builderNest = method(id + ".Builder.nest", builder, always("nest", SPRING_FRAMEWORK));
        builderPath = method(id + ".Builder.path", builder, always("path", SPRING_FRAMEWORK));
        builderFilters = method(id + ".Builder.filters", builder, always("filter", SPRING_FRAMEWORK), always("before", SPRING_FRAMEWORK),
                always("after", SPRING_FRAMEWORK), always("onError", SPRING_FRAMEWORK));
        builderResources = method(id + ".Builder.resources", builder, always("resources", SPRING_FRAMEWORK),
                since("resource", SPRING_FRAMEWORK, "6.2"));
        build = method(id + ".Builder.build", builder, always("build", SPRING_FRAMEWORK));

        andRoute = method(id + ".RouterFunction.andRoute", routerFunction, always("andRoute", SPRING_FRAMEWORK));
        and = method(id + ".RouterFunction.and", routerFunction, always("and", SPRING_FRAMEWORK), always("andOther", SPRING_FRAMEWORK));
        andNest = method(id + ".RouterFunction.andNest", routerFunction, always("andNest", SPRING_FRAMEWORK));
        routerFilter = method(id + ".RouterFunction.filter", routerFunction, always("filter", SPRING_FRAMEWORK));

        all = method(id + ".RequestPredicates.all", requestPredicates, always("all", SPRING_FRAMEWORK));
        path = method(id + ".RequestPredicates.path", requestPredicates, always("path", SPRING_FRAMEWORK));
        method = method(id + ".RequestPredicates.method", requestPredicates, always("method", SPRING_FRAMEWORK),
                always("methods", SPRING_FRAMEWORK));
        verbs = method(id + ".RequestPredicates.verbs", requestPredicates, verbs());
        accept = method(id + ".RequestPredicates.accept", requestPredicates, always("accept", SPRING_FRAMEWORK));
        contentType = method(id + ".RequestPredicates.contentType", requestPredicates, always("contentType", SPRING_FRAMEWORK));
        headers = method(id + ".RequestPredicates.headers", requestPredicates, always("headers", SPRING_FRAMEWORK));
        param = method(id + ".RequestPredicates.param", requestPredicates, always(paramName, SPRING_FRAMEWORK));
        pathExtension = method(id + ".RequestPredicates.pathExtension", requestPredicates, always("pathExtension", SPRING_FRAMEWORK));
        version = method(id + ".RequestPredicates.version", requestPredicates, since("version", SPRING_FRAMEWORK, "7.0"));
        predicateAnd = method(id + ".RequestPredicate.and", requestPredicate, always("and", SPRING_FRAMEWORK));
        predicateOr = method(id + ".RequestPredicate.or", requestPredicate, always("or", SPRING_FRAMEWORK));
        predicateNegate = method(id + ".RequestPredicate.negate", requestPredicate, always("negate", SPRING_FRAMEWORK));
    }

    /** {@code webmvc.fn} or {@code webflux.fn}. */
    public String id() {
        return id;
    }

    private static Candidate[] verbs() {
        return VERBS.stream().map(name -> always(name, SPRING_FRAMEWORK)).toArray(Candidate[]::new);
    }

    private static TypeSym named(String id, String name, String binaryName) {
        return Spell.type(id + "." + name, always(binaryName, SPRING_FRAMEWORK));
    }

    /** Every symbol of both stacks. */
    public static List<Symbol> symbols() {
        List<Symbol> all = new ArrayList<>();
        for (SpringWebFn fn : List.of(MVC, WEBFLUX)) {
            all.addAll(fn.own());
        }
        return List.copyOf(all);
    }

    private List<Symbol> own() {
        return List.of(routerFunctions, builder, routerFunction, requestPredicates, requestPredicate, serverRequest, serverResponse,
                handlerFunction, routeBuilder, route, nest, resources, builderVerbs, builderRoute, builderAdd, builderNest, builderPath,
                builderFilters, builderResources, build, andRoute, and, andNest, routerFilter, all, path, method, verbs, accept, contentType,
                headers, param, pathExtension, version, predicateAnd, predicateOr, predicateNegate);
    }

    @Override
    public String toString() {
        return id;
    }
}
