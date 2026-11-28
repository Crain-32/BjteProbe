package dev.crain.bjteprobe.spring.vocabulary;

import static dev.crain.bjteprobe.spring.platform.SpringComponents.REACTOR;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_BOOT;
import static dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_FRAMEWORK;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.always;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.before;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.moved;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.since;
import static dev.crain.bjteprobe.spring.vocabulary.Spell.type;

import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Symbol.MethodSym;
import dev.crain.bjteprobe.core.Symbol.PropertySym;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import java.util.ArrayList;
import java.util.List;

/**
 * spring.web's vocabulary. What decides how Spring MVC and WebFlux match a request's path ({@code PathMatching}): the
 * matchers, the handler mappings holding their options, and Boot's properties. javap of spring-web, spring-webmvc,
 * spring-webflux and spring-core 5.3.31, 6.0.0, 6.0.23, 6.1.0, 6.1.21, 6.2.19, 7.0.0 and 7.1.0, and of Boot's
 * autoconfigure (2.7.18, 3.0.0, 3.5.16) and spring-boot-webmvc / spring-boot-webflux (4.0.0, 4.1.0, 4.1.2, 4.2.0):
 * every type below has the same name in each, unless its range says otherwise.
 *
 * <p>Then what annotated handlers read: the handler mappings and their path prefixes, the argument resolvers' types,
 * and the return values Spring unwraps. Checked with javap against the fixtures' jars (5.3.31, 6.2.19, 7.1.0) and
 * against Maven Central's 6.0.0, 6.0.23, 6.1.0 and 7.0.0 where a range starts or ends there.
 */
public final class SpringWeb {
    /** {@code PathPatternParser}: its {@code matchOptionalTrailingSeparator} and {@code caseSensitive} defaults. */
    public static final TypeSym PATH_PATTERN_PARSER = framework("web.util.pattern.PathPatternParser");
    /** {@code AntPathMatcher} (spring-core): {@code caseSensitive} true, {@code trimTokens} false. */
    public static final TypeSym ANT_PATH_MATCHER = framework("util.AntPathMatcher");
    /** MVC's {@code AbstractHandlerMapping}: its {@code patternParser} (null in 5.3, a new parser from 6.0) and {@code pathMatcher}. */
    public static final TypeSym MVC_HANDLER_MAPPING = framework("web.servlet.handler.AbstractHandlerMapping");
    /** MVC's {@code RequestMappingHandlerMapping}: {@code useTrailingSlashMatch} and {@code useSuffixPatternMatch}, gone in 7.0. */
    public static final TypeSym MVC_REQUEST_MAPPING_HANDLER_MAPPING = framework("web.servlet.mvc.method.annotation.RequestMappingHandlerMapping");
    /** WebFlux's {@code AbstractHandlerMapping}: always a {@code new PathPatternParser()}. */
    public static final TypeSym WEBFLUX_HANDLER_MAPPING = framework("web.reactive.handler.AbstractHandlerMapping");

    /** Boot's {@code WebMvcProperties$Pathmatch}: {@code matchingStrategy} defaults to {@code PATH_PATTERN_PARSER}. */
    public static final TypeSym WEB_MVC_PATHMATCH = moved("WebMvcProperties.Pathmatch", SPRING_BOOT, "4.0",
            "org.springframework.boot.autoconfigure.web.servlet.WebMvcProperties$Pathmatch",
            "org.springframework.boot.webmvc.autoconfigure.WebMvcProperties$Pathmatch");
    /** Boot's {@code HttpHandlerAutoConfiguration}: applies {@code spring.webflux.base-path} as a context path. */
    public static final TypeSym HTTP_HANDLER_AUTO_CONFIGURATION = moved("HttpHandlerAutoConfiguration", SPRING_BOOT, "4.0",
            "org.springframework.boot.autoconfigure.web.reactive.HttpHandlerAutoConfiguration",
            "org.springframework.boot.webflux.autoconfigure.HttpHandlerAutoConfiguration");
    /**
     * Which matcher MVC uses: in the configuration metadata of spring-boot-autoconfigure 2.7.18, 3.0.0 and 3.5.16 and of
     * spring-boot-webmvc 4.0.0, 4.1.0 and 4.2.0 (deprecated there, "Path matching is no longer configurable").
     */
    public static final PropertySym MVC_MATCHING_STRATEGY = new PropertySym("properties.mvc.pathmatch.matching-strategy",
            List.of(always("spring.mvc.pathmatch.matching-strategy", SPRING_BOOT)));
    /** Suffix patterns for MVC's AntPathMatcher: in 2.7.18's metadata (deprecated), gone in 3.0.0. */
    public static final PropertySym MVC_USE_SUFFIX_PATTERN = new PropertySym("properties.mvc.pathmatch.use-suffix-pattern",
            List.of(before("spring.mvc.pathmatch.use-suffix-pattern", SPRING_BOOT, "3.0")));
    /** WebFlux's base path: in 2.7.18's, 3.0.0's and 3.5.16's metadata, and spring-boot-webflux 4.0.0's, 4.1.0's and 4.2.0's. */
    public static final PropertySym WEBFLUX_BASE_PATH = new PropertySym("properties.webflux.base-path",
            List.of(always("spring.webflux.base-path", SPRING_BOOT)));

    // ---- Annotated handlers ----

    /** WebFlux's {@code RequestMappingHandlerMapping}: its {@code isHandler} and {@code getMappingForMethod}, as MVC's. */
    public static final TypeSym WEBFLUX_REQUEST_MAPPING_HANDLER_MAPPING = framework("web.reactive.result.method.annotation.RequestMappingHandlerMapping");
    /** MVC's {@code RequestMappingHandlerAdapter}: its default argument resolvers and return value handlers. */
    public static final TypeSym MVC_REQUEST_MAPPING_HANDLER_ADAPTER = framework("web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter");
    /** WebFlux's {@code ControllerMethodResolver}: its argument resolvers, as MVC's. */
    public static final TypeSym WEBFLUX_CONTROLLER_METHOD_RESOLVER = framework("web.reactive.result.method.annotation.ControllerMethodResolver");
    /** An MVC configurer: {@code configurePathMatch(PathMatchConfigurer)} may add path prefixes. */
    public static final TypeSym WEB_MVC_CONFIGURER = framework("web.servlet.config.annotation.WebMvcConfigurer");
    /** A WebFlux configurer: {@code configurePathMatching(PathMatchConfigurer)} may add path prefixes. */
    public static final TypeSym WEB_FLUX_CONFIGURER = framework("web.reactive.config.WebFluxConfigurer");
    /** MVC's {@code PathMatchConfigurer}: {@code addPathPrefix(String, Predicate<Class<?>>)}. */
    public static final TypeSym MVC_PATH_MATCH_CONFIGURER = framework("web.servlet.config.annotation.PathMatchConfigurer");
    /** WebFlux's {@code PathMatchConfigurer}: {@code addPathPrefix(String, Predicate<Class<?>>)}. */
    public static final TypeSym WEBFLUX_PATH_MATCH_CONFIGURER = framework("web.reactive.config.PathMatchConfigurer");
    /** {@code addPathPrefix}, on either stack's {@code PathMatchConfigurer}. */
    public static final MethodSym ADD_PATH_PREFIX = Spell.method("PathMatchConfigurer.addPathPrefix", type("PathMatchConfigurers",
            always("org.springframework.web.servlet.config.annotation.PathMatchConfigurer", SPRING_FRAMEWORK),
            always("org.springframework.web.reactive.config.PathMatchConfigurer", SPRING_FRAMEWORK)), always("addPathPrefix", SPRING_FRAMEWORK));
    /** The predicate a path prefix is for: {@code forAnnotation}, {@code forBasePackage}, {@code forAssignableType}, a builder. */
    public static final TypeSym HANDLER_TYPE_PREDICATE = framework("web.method.HandlerTypePredicate");
    public static final TypeSym HANDLER_TYPE_PREDICATE_BUILDER = framework("web.method.HandlerTypePredicate$Builder");

    // What a handler returns: the types the return value handlers unwrap to find the body.
    public static final TypeSym HTTP_ENTITY = framework("http.HttpEntity");
    public static final TypeSym RESPONSE_ENTITY = framework("http.ResponseEntity");
    /** An {@code HttpEntity} that is a request: a parameter, never a body written. */
    public static final TypeSym REQUEST_ENTITY = framework("http.RequestEntity");
    public static final TypeSym DEFERRED_RESULT = framework("web.context.request.async.DeferredResult");
    public static final TypeSym WEB_ASYNC_TASK = framework("web.context.request.async.WebAsyncTask");
    /** Unwrapped by MVC's {@code DeferredResultMethodReturnValueHandler} until 7.0, which removed the type (7.0.0, 7.1.0: absent). */
    public static final TypeSym LISTENABLE_FUTURE = type("util.concurrent.ListenableFuture",
            Spell.before("org.springframework.util.concurrent.ListenableFuture", SPRING_FRAMEWORK, "7.0"));
    /** MVC's streaming bodies: each sends objects the handler chooses as it runs. */
    public static final TypeSym RESPONSE_BODY_EMITTER = framework("web.servlet.mvc.method.annotation.ResponseBodyEmitter");
    public static final TypeSym STREAMING_RESPONSE_BODY = framework("web.servlet.mvc.method.annotation.StreamingResponseBody");
    public static final TypeSym MODEL_AND_VIEW = framework("web.servlet.ModelAndView");
    public static final TypeSym MONO = type("reactor.Mono", always("reactor.core.publisher.Mono", REACTOR));
    public static final TypeSym FLUX = type("reactor.Flux", always("reactor.core.publisher.Flux", REACTOR));
    /** Reactive Streams' publisher (reactive-streams, which reactor-core brings). */
    public static final TypeSym PUBLISHER = type("reactor.Publisher", always("org.reactivestreams.Publisher", REACTOR));
    /** MVC's return value handlers for a body ({@code @ResponseBody}) and for an entity. */
    public static final TypeSym REQUEST_RESPONSE_BODY_PROCESSOR = framework("web.servlet.mvc.method.annotation.RequestResponseBodyMethodProcessor");
    public static final TypeSym HTTP_ENTITY_PROCESSOR = framework("web.servlet.mvc.method.annotation.HttpEntityMethodProcessor");
    /** MVC's handlers of asynchronous and reactive return values. */
    public static final TypeSym DEFERRED_RESULT_HANDLER = framework("web.servlet.mvc.method.annotation.DeferredResultMethodReturnValueHandler");
    public static final TypeSym CALLABLE_HANDLER = framework("web.servlet.mvc.method.annotation.CallableMethodReturnValueHandler");
    public static final TypeSym ASYNC_TASK_HANDLER = framework("web.servlet.mvc.method.annotation.AsyncTaskMethodReturnValueHandler");
    public static final TypeSym RESPONSE_BODY_EMITTER_HANDLER = framework("web.servlet.mvc.method.annotation.ResponseBodyEmitterReturnValueHandler");
    /** WebFlux's result handlers for a body and for an entity. */
    public static final TypeSym RESPONSE_BODY_RESULT_HANDLER = framework("web.reactive.result.method.annotation.ResponseBodyResultHandler");
    public static final TypeSym RESPONSE_ENTITY_RESULT_HANDLER = framework("web.reactive.result.method.annotation.ResponseEntityResultHandler");

    // What a handler's parameters may be, besides the binding annotations' (SpringFramework): the type-based resolvers.
    public static final TypeSym SERVER_WEB_EXCHANGE = framework("web.server.ServerWebExchange");
    public static final TypeSym SERVER_HTTP_REQUEST = framework("http.server.reactive.ServerHttpRequest");
    public static final TypeSym SERVER_HTTP_RESPONSE = framework("http.server.reactive.ServerHttpResponse");
    public static final TypeSym WEB_SESSION = framework("web.server.WebSession");
    public static final TypeSym WEB_REQUEST = framework("web.context.request.WebRequest");
    public static final TypeSym MULTIPART_FILE = framework("web.multipart.MultipartFile");
    public static final TypeSym ERRORS = framework("validation.Errors");
    public static final TypeSym MODEL = framework("ui.Model");
    public static final TypeSym MODEL_MAP = framework("ui.ModelMap");
    public static final TypeSym REDIRECT_ATTRIBUTES = framework("web.servlet.mvc.support.RedirectAttributes");
    public static final TypeSym SESSION_STATUS = framework("web.bind.support.SessionStatus");
    public static final TypeSym URI_COMPONENTS_BUILDER = framework("web.util.UriComponentsBuilder");
    /** WebFlux's {@code ServerWebExchangeMethodArgumentResolver} also takes a {@code UriBuilder}. */
    public static final TypeSym URI_BUILDER = framework("web.util.UriBuilder");
    /** MVC's {@code ServletRequestMethodArgumentResolver} takes a {@code MultipartRequest} as the request. */
    public static final TypeSym MULTIPART_REQUEST = framework("web.multipart.MultipartRequest");
    /** The API version a 7.0 {@code ApiVersionMethodArgumentResolver} takes (spring-web 7.0.0; absent in 6.2.8). */
    public static final TypeSym API_VERSION = type("web.accept.SemanticApiVersionParser.Version",
            since("org.springframework.web.accept.SemanticApiVersionParser$Version", SPRING_FRAMEWORK, "7.0"));
    /** Written as the body by MVC's {@code HttpEntityMethodProcessor} and WebFlux's entity handler from 6.0 (spring-web 6.0.0 on). */
    public static final TypeSym PROBLEM_DETAIL = type("http.ProblemDetail", since("org.springframework.http.ProblemDetail", SPRING_FRAMEWORK, "6.0"));
    public static final TypeSym ERROR_RESPONSE = type("web.ErrorResponse", since("org.springframework.web.ErrorResponse", SPRING_FRAMEWORK, "6.0"));
    /** A return value whose headers alone are the response. */
    public static final TypeSym HTTP_HEADERS = framework("http.HttpHeaders");
    /** MVC's views: the return value handlers before the body's take them, so no body is written. */
    public static final TypeSym VIEW = framework("web.servlet.View");
    /** WebFlux's view rendering. */
    public static final TypeSym RENDERING = framework("web.reactive.result.view.Rendering");
    /** {@code MultiValueMap}: a {@code @RequestHeader} or {@code @RequestParam} map. */
    public static final TypeSym MULTI_VALUE_MAP = framework("util.MultiValueMap");

    // Which unannotated parameters are request parameters: BeanUtils.isSimpleProperty, by version.
    /** {@code BeanUtils.isSimpleProperty} and {@code isSimpleValueType}: the list itself through 6.0, delegating from 6.1. */
    public static final TypeSym BEAN_UTILS = framework("beans.BeanUtils");
    /** {@code ClassUtils.isSimpleValueType}, from 6.1 (6.1.0, 6.2.19, 7.1.0; not 5.3.31 or 6.0.23). */
    public static final TypeSym CLASS_UTILS = framework("util.ClassUtils");

    // How Spring names a parameter it binds by name.
    public static final TypeSym DEFAULT_PARAMETER_NAME_DISCOVERER = framework("core.DefaultParameterNameDiscoverer");
    public static final TypeSym STANDARD_REFLECTION_PARAMETER_NAME_DISCOVERER = framework("core.StandardReflectionParameterNameDiscoverer");
    /** Reads the local variable table: in spring-core 5.3.31, 6.0.0 and 6.0.23, removed in 6.1.0 (and absent in 6.2.19, 7.1.0). */
    public static final TypeSym LOCAL_VARIABLE_TABLE_PARAMETER_NAME_DISCOVERER = type("core.LocalVariableTableParameterNameDiscoverer",
            Spell.before("org.springframework.core.LocalVariableTableParameterNameDiscoverer", SPRING_FRAMEWORK, "6.1"));

    // Where a handler parameter's annotations are looked for.
    /** {@code HandlerMethod}: its parameters' annotations include its interfaces' (5.3.31 to 6.0.23). */
    public static final TypeSym HANDLER_METHOD = framework("web.method.HandlerMethod");
    /** {@code AnnotatedMethod} (spring-core, 6.1 on; 6.1.0, 6.2.19, 7.1.0): the same lookup, and its superclasses' from 6.1.3. */
    public static final TypeSym ANNOTATED_METHOD = type("core.annotation.AnnotatedMethod",
            since("org.springframework.core.annotation.AnnotatedMethod", SPRING_FRAMEWORK, "6.1"));

    private SpringWeb() {
    }

    public static List<Symbol> symbols() {
        List<Symbol> symbols = new ArrayList<>(List.of(PATH_PATTERN_PARSER, ANT_PATH_MATCHER, MVC_HANDLER_MAPPING,
                MVC_REQUEST_MAPPING_HANDLER_MAPPING, WEBFLUX_HANDLER_MAPPING, WEB_MVC_PATHMATCH, HTTP_HANDLER_AUTO_CONFIGURATION,
                MVC_MATCHING_STRATEGY, MVC_USE_SUFFIX_PATTERN, WEBFLUX_BASE_PATH));
        symbols.addAll(List.of(WEBFLUX_REQUEST_MAPPING_HANDLER_MAPPING, MVC_REQUEST_MAPPING_HANDLER_ADAPTER, WEBFLUX_CONTROLLER_METHOD_RESOLVER,
                WEB_MVC_CONFIGURER, WEB_FLUX_CONFIGURER, MVC_PATH_MATCH_CONFIGURER, WEBFLUX_PATH_MATCH_CONFIGURER, ADD_PATH_PREFIX.owner(),
                ADD_PATH_PREFIX, HANDLER_TYPE_PREDICATE, HANDLER_TYPE_PREDICATE_BUILDER, HTTP_ENTITY, RESPONSE_ENTITY, REQUEST_ENTITY,
                DEFERRED_RESULT, WEB_ASYNC_TASK, LISTENABLE_FUTURE, RESPONSE_BODY_EMITTER, STREAMING_RESPONSE_BODY, MODEL_AND_VIEW, MONO, FLUX,
                PUBLISHER, REQUEST_RESPONSE_BODY_PROCESSOR, HTTP_ENTITY_PROCESSOR, DEFERRED_RESULT_HANDLER, CALLABLE_HANDLER, ASYNC_TASK_HANDLER,
                RESPONSE_BODY_EMITTER_HANDLER, RESPONSE_BODY_RESULT_HANDLER, RESPONSE_ENTITY_RESULT_HANDLER, SERVER_WEB_EXCHANGE,
                SERVER_HTTP_REQUEST, SERVER_HTTP_RESPONSE, WEB_SESSION, WEB_REQUEST, MULTIPART_FILE, ERRORS, MODEL, MODEL_MAP,
                REDIRECT_ATTRIBUTES, SESSION_STATUS, URI_COMPONENTS_BUILDER, URI_BUILDER, MULTIPART_REQUEST, API_VERSION, PROBLEM_DETAIL,
                ERROR_RESPONSE, HTTP_HEADERS, VIEW, RENDERING, MULTI_VALUE_MAP, BEAN_UTILS, CLASS_UTILS, DEFAULT_PARAMETER_NAME_DISCOVERER,
                STANDARD_REFLECTION_PARAMETER_NAME_DISCOVERER, LOCAL_VARIABLE_TABLE_PARAMETER_NAME_DISCOVERER, HANDLER_METHOD, ANNOTATED_METHOD));
        return List.copyOf(symbols);
    }

    private static TypeSym framework(String suffix) {
        return type(suffix, always("org.springframework." + suffix, SPRING_FRAMEWORK));
    }
}
