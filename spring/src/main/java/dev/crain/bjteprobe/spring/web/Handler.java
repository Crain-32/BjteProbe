package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.ListType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.beans.Bean;
import java.util.List;

/**
 * A row of the {@code handler} relation: one handler method Spring maps, with the requests it answers. Spring's handler
 * mappings keep one {@code RequestMappingInfo} per mapped method, and so does this relation: {@code patterns} is a
 * list, and {@code request} the denotation of the whole mapping. The relation holds both the annotated rows
 * ({@link Kind#ANNOTATED}) and router functions' ({@link Kind#FUNCTIONAL}).
 *
 * <p>Its identity is typed: the bean and the method (and, where a reading isn't known, the reading), never text. The
 * row keeps its bean, so {@code enabled(h.bean)} decides the bean's conditions at query time.
 *
 * @param kind          how Spring maps it
 * @param bean          the bean whose type passed {@code isHandler}
 * @param method        the method Spring invokes: declared in the handler's class, or inherited from a superclass
 * @param type          the handler's class, as Spring sees the bean's type
 * @param stack         the web stack serving it, as {@code webApplicationType} deduces it
 * @param patterns      the mapping's patterns as Spring registers them: the class's and the method's combined by this
 *                      version's rules, after any {@code addPathPrefix} prefix; a placeholder as written
 *                      ({@code ${api.base}/x}), an untraced part as {@code <?>}
 * @param httpMethods   the HTTP methods it is limited to, by name; empty for any method
 * @param request       the requests it answers as Security sees them: the servlet path and each pattern, in the stack's
 *                      dialect, the HTTP methods with HEAD for GET; a placeholder is a hole
 * @param consumes      its {@code consumes} media types (the method's, else the class's)
 * @param produces      its {@code produces} media types (the method's, else the class's)
 * @param params        the request parameter expressions it requires (the class's and the method's)
 * @param headers       the header expressions it requires (the class's and the method's)
 * @param version       the API version it maps (Framework 7.0 on); empty for none
 * @param mappingMethod the method whose mapping annotation is read: {@code method} itself, or an interface or
 *                      superclass method it overrides
 * @param source        where that annotation is written
 * @param definedIn     the method whose code declares the route: the handler method itself for an annotated handler;
 *                      for a route, the method whose code makes the route's call, out of any lambda it is in (the
 *                      {@code @Bean} router method, for a lambda handler or a method reference alike); null where that
 *                      isn't known
 */
public record Handler(Kind kind, Bean bean, MethodRef method, TypeName type, Stack stack, List<String> patterns, List<String> httpMethods,
        RequestPattern request, List<String> consumes, List<String> produces, List<String> params, List<String> headers, String version,
        MethodRef mappingMethod, Location source, MethodRef definedIn) {
    /** How Spring maps a handler. */
    public enum Kind {
        /** A controller method's mapping annotations ({@code RequestMappingHandlerMapping}). */
        ANNOTATED,
        /** A router function's route. */
        FUNCTIONAL
    }

    /** The web stack that serves a handler: Spring MVC or WebFlux. */
    public enum Stack {
        SERVLET,
        REACTIVE
    }

    public static final EntityType<Handler> TYPE = EntityType.of("Handler", Handler.class, Handler::render);
    public static final Attr<Handler, Kind> KIND = TYPE.attr("kind", EnumType.of(Kind.class), Handler::kind);
    public static final Attr<Handler, Bean> BEAN = TYPE.attr("bean", Bean.TYPE, Handler::bean);
    public static final Attr<Handler, MethodRef> METHOD = TYPE.attr("method", CodeTypes.METHOD, Handler::method);
    /** The handler's class: {@code h.method.owner} is the superclass for an inherited method. */
    public static final Attr<Handler, TypeName> HANDLER_TYPE = TYPE.attr("type", CodeTypes.TYPE, Handler::type);
    public static final Attr<Handler, Stack> STACK = TYPE.attr("stack", EnumType.of(Stack.class), Handler::stack);
    public static final Attr<Handler, List<String>> PATTERNS = TYPE.attr("patterns", ListType.of(Prim.STRING), Handler::patterns,
            Handler::source);
    public static final Attr<Handler, List<String>> HTTP_METHODS = TYPE.attr("httpMethods", ListType.of(Prim.STRING), Handler::httpMethods);
    public static final Attr<Handler, RequestPattern> REQUEST = TYPE.attr("request", RequestPattern.TYPE, Handler::request, Handler::source);
    public static final Attr<Handler, List<String>> CONSUMES = TYPE.attr("consumes", ListType.of(Prim.STRING), Handler::consumes);
    public static final Attr<Handler, List<String>> PRODUCES = TYPE.attr("produces", ListType.of(Prim.STRING), Handler::produces);
    public static final Attr<Handler, List<String>> PARAMS = TYPE.attr("params", ListType.of(Prim.STRING), Handler::params);
    public static final Attr<Handler, List<String>> HEADERS = TYPE.attr("headers", ListType.of(Prim.STRING), Handler::headers);
    public static final Attr<Handler, String> VERSION = TYPE.attr("version", Prim.STRING, Handler::version);
    public static final Attr<Handler, MethodRef> MAPPING_METHOD = TYPE.attr("mappingMethod", CodeTypes.METHOD, Handler::mappingMethod);
    public static final Attr<Handler, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, Handler::source);
    /**
     * {@code h.definedIn}: the method whose code declares the route. For an annotated handler, the handler method
     * itself ({@code h.method}). For a route, the method that makes the route's call, out of the lambdas it is written
     * in: {@code RouterConfig#staticRoutes(OrderHandler)} for its {@code DELETE? /<?>} lambda and its
     * {@code orders::get} reference alike, and {@code RouterConfig#orderRoutes(OrderHandler)} for
     * {@code GET /orders-text}, a lambda inside a {@code nest(..)} lambda, with no walk through
     * {@code h.method.enclosing}. {@code h.method} stays the method that runs (the lambda's own). No value where a
     * lambda's writer isn't known.
     */
    public static final Attr<Handler, MethodRef> DEFINED_IN = TYPE.attr("definedIn", CodeTypes.METHOD, Handler::definedIn);

    public Handler {
        patterns = List.copyOf(patterns);
        httpMethods = List.copyOf(httpMethods);
        consumes = List.copyOf(consumes);
        produces = List.copyOf(produces);
        params = List.copyOf(params);
        headers = List.copyOf(headers);
    }

    /** {@code GET /greetings/{name} fixture.web.GreetingController#greet(java.lang.String)}; {@code *} for any method. */
    public String render() {
        String methods = httpMethods.isEmpty() ? "*" : String.join(",", httpMethods);
        return methods + " " + String.join(", ", patterns) + " " + CodeTypes.render(method);
    }
}
