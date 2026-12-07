package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.ParamInfo;
import dev.crain.bjteprobe.code.ParamInfo.NameSource;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.Parameter;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Symbol.TypeSym;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.ReadMemo;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringWeb;
import dev.crain.bjteprobe.spring.web.Handler.Kind;
import dev.crain.bjteprobe.spring.web.Handler.Stack;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What Spring binds a handler method's parameter from: the function {@code binding(p)} and the version facts it
 * reads. Spring's {@code RequestMappingHandlerAdapter} (MVC) and {@code ControllerMethodResolver} (WebFlux) ask their
 * argument resolvers in a fixed order, the first that supports the parameter winning:
 *
 * <ol>
 *   <li>the binding annotations, written on the parameter or inherited ({@code parameterAnnotationInheritance}):
 *       {@code @RequestParam} (and, MVC, an unannotated multipart), {@code @PathVariable}, {@code @MatrixVariable},
 *       {@code @ModelAttribute}, {@code @RequestBody}, {@code @RequestPart}, {@code @RequestHeader},
 *       {@code @CookieValue}, {@code @Value}, {@code @SessionAttribute}, {@code @RequestAttribute} (WebFlux puts
 *       {@code @ModelAttribute} after {@code @RequestPart});</li>
 *   <li>the types: the request, response, session, exchange, principal, entity, model and the framework's own;</li>
 *   <li>the catch-alls: an unannotated simple type ({@code simpleValueType}, unwrapping {@code Optional}) is a request
 *       parameter, anything else a model attribute.</li>
 * </ol>
 *
 * <p>The order is the same in Framework 5.3.31, 6.0.23, 6.1.0, 6.2.8 and 7.0.0 (javap of
 * {@code getDefaultArgumentResolvers} and {@code initResolvers}), save 7.0's {@code ApiVersionMethodArgumentResolver},
 * before the catch-alls. A binding by name (a request parameter, a path variable, a header, a cookie, a part, an
 * attribute) whose annotation gives no name takes the parameter's, as the {@code parameterNameDiscovery} version fact
 * reads it: with none, Spring fails the request ({@code IllegalArgumentException}), and the binding is UNKNOWN, saying
 * so.
 *
 * <p>Not modelled: custom argument resolvers (Security's {@code @AuthenticationPrincipal}, say), {@code PushBuilder},
 * Kotlin's {@code Continuation} and names, and the reactive wrappers of WebFlux's type-based arguments other than
 * {@code Mono}.
 */
public final class Bindings {
    /** What Spring binds a handler parameter from. */
    public enum Binding {
        PATH_VARIABLE,
        REQUEST_PARAM,
        REQUEST_BODY,
        REQUEST_HEADER,
        COOKIE,
        MATRIX_VARIABLE,
        REQUEST_PART,
        /** A command object, bound from the request's parameters (and, MVC, path variables). */
        MODEL_ATTRIBUTE,
        /** The request's headers and body ({@code HttpEntity}, {@code RequestEntity}). */
        HTTP_ENTITY,
        REQUEST_ATTRIBUTE,
        SESSION_ATTRIBUTE,
        /** {@code @Value}: the configuration, not the request. */
        VALUE,
        /** The request itself, or something read from it ({@code HttpMethod}, {@code Locale}, 7.0's API version). */
        REQUEST,
        RESPONSE,
        /** WebFlux's {@code ServerWebExchange}. */
        EXCHANGE,
        SESSION,
        PRINCIPAL,
        MODEL,
        ERRORS,
        /** The framework's own helpers: {@code SessionStatus}, {@code UriComponentsBuilder}. */
        FRAMEWORK
    }

    // ---- Version facts ----

    /**
     * A row of {@code simpleValueType}: a type whose subtypes Spring binds as one value ({@code BeanUtils.isSimpleProperty}),
     * so that an unannotated parameter of it is a request parameter. Primitives (and arrays of simple types) are simple
     * in every version.
     */
    public record SimpleType(TypeName type, String reason, Location source) {
        public static final EntityType<SimpleType> TYPE = EntityType.of("SimpleValueType", SimpleType.class, row -> row.type().binaryName());
        public static final Attr<SimpleType, TypeName> SIMPLE_TYPE = TYPE.attr("type", CodeTypes.TYPE, SimpleType::type);
        public static final Attr<SimpleType, String> REASON = TYPE.attr("reason", Prim.STRING, SimpleType::reason);
        public static final Attr<SimpleType, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, SimpleType::source);
    }

    /** A row of {@code parameterNameDiscovery}: where Spring may read a parameter's name from. */
    public record NameDiscovery(NameSource from, String reason, Location source) {
        public static final EntityType<NameDiscovery> TYPE = EntityType.of("ParameterNameDiscovery", NameDiscovery.class, row -> row.from().name());
        public static final Attr<NameDiscovery, NameSource> FROM = TYPE.attr("from", EnumType.of(NameSource.class), NameDiscovery::from);
        public static final Attr<NameDiscovery, String> REASON = TYPE.attr("reason", Prim.STRING, NameDiscovery::reason);
        public static final Attr<NameDiscovery, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, NameDiscovery::source);
    }

    /** Where a handler parameter's annotations are inherited from, besides the parameter itself. */
    public enum InheritedFrom {
        /** The methods it overrides in its class's interfaces. */
        INTERFACE,
        /** The public methods it overrides in its class's superclasses ({@code getMethods}: 6.1.3 to 6.2.10). */
        SUPERCLASS_PUBLIC,
        /** The non-private methods it overrides in its class's superclasses ({@code getDeclaredMethods}: 6.2.11 on). */
        SUPERCLASS
    }

    /** A row of {@code parameterAnnotationInheritance}: a kind of supertype a parameter's annotations come from. */
    public record AnnotationInheritance(InheritedFrom from, String reason, Location source) {
        public static final EntityType<AnnotationInheritance> TYPE = EntityType.of("ParameterAnnotationInheritance", AnnotationInheritance.class,
                row -> row.from().name());
        public static final Attr<AnnotationInheritance, InheritedFrom> FROM = TYPE.attr("from", EnumType.of(InheritedFrom.class),
                AnnotationInheritance::from);
        public static final Attr<AnnotationInheritance, String> REASON = TYPE.attr("reason", Prim.STRING, AnnotationInheritance::reason);
        public static final Attr<AnnotationInheritance, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, AnnotationInheritance::source);
    }

    public static final RelationDef<SimpleType> SIMPLE_VALUE_TYPE = RelationDef.of("simpleValueType", SimpleType.TYPE);
    public static final RelationDef<NameDiscovery> PARAMETER_NAME_DISCOVERY = RelationDef.of("parameterNameDiscovery", NameDiscovery.TYPE);
    public static final RelationDef<AnnotationInheritance> PARAMETER_ANNOTATION_INHERITANCE = RelationDef.of("parameterAnnotationInheritance",
            AnnotationInheritance.TYPE);

    /** The types {@code BeanUtils.isSimpleValueType} lists in 5.3.31 and 6.0.23, besides primitives and their wrappers. */
    private static final List<String> SIMPLE_FIVE = List.of("java.lang.Boolean", "java.lang.Character", "java.lang.Enum", "java.lang.CharSequence",
            "java.lang.Number", "java.util.Date", "java.time.temporal.Temporal", "java.net.URI", "java.net.URL", "java.util.Locale",
            "java.lang.Class");
    /** What {@code ClassUtils.isSimpleValueType} adds in 6.1.0 (and 6.2.8, 7.0.0), to which {@code BeanUtils} delegates. */
    private static final List<String> SIMPLE_ADDED_SIX_ONE = List.of("java.util.UUID", "java.time.ZoneId", "java.util.TimeZone", "java.io.File",
            "java.nio.file.Path", "java.nio.charset.Charset", "java.util.Currency", "java.net.InetAddress", "java.util.regex.Pattern");

    static final FactStrategy SIMPLE_BEFORE_SIX_ONE = FactStrategy.body("web.simple-value-type.5.3", framework(VersionRange.between("5.3", "6.1")),
            List.of(SIMPLE_VALUE_TYPE), extraction -> simpleTypes(extraction, SIMPLE_FIVE, "BeanUtils.isSimpleValueType lists it (5.3.31, 6.0.23)",
                    Location.member("org.springframework.beans.BeanUtils", "isSimpleValueType")));
    static final FactStrategy SIMPLE_SIX_ONE = FactStrategy.body("web.simple-value-type.6.1", framework(VersionRange.atLeast("6.1")),
            List.of(SIMPLE_VALUE_TYPE), extraction -> {
                simpleTypes(extraction, SIMPLE_FIVE, "ClassUtils.isSimpleValueType lists it (6.1.0, 6.2.8, 7.0.0)",
                        Location.member("org.springframework.util.ClassUtils", "isSimpleValueType"));
                simpleTypes(extraction, SIMPLE_ADDED_SIX_ONE, "ClassUtils.isSimpleValueType lists it from 6.1.0 (not in 6.0.23's BeanUtils)",
                        Location.member("org.springframework.util.ClassUtils", "isSimpleValueType"));
            });

    private static final Location DISCOVERER = Location.member("org.springframework.core.DefaultParameterNameDiscoverer", "<init>");
    static final FactStrategy NAMES_BEFORE_SIX_ONE = FactStrategy.body("web.parameter-names.5.3", framework(VersionRange.between("5.3", "6.1")),
            List.of(PARAMETER_NAME_DISCOVERY), extraction -> {
                extraction.add(PARAMETER_NAME_DISCOVERY, Fact.of(new NameDiscovery(NameSource.METHOD_PARAMETERS, "DefaultParameterNameDiscoverer "
                        + "asks StandardReflectionParameterNameDiscoverer (javac -parameters)", DISCOVERER)));
                extraction.add(PARAMETER_NAME_DISCOVERY, Fact.of(new NameDiscovery(NameSource.LOCAL_VARIABLE_TABLE, "then "
                        + "LocalVariableTableParameterNameDiscoverer (javac -g): 5.3.31, 6.0.0, 6.0.23", DISCOVERER)));
            });
    static final FactStrategy NAMES_SIX_ONE = FactStrategy.body("web.parameter-names.6.1", framework(VersionRange.atLeast("6.1")),
            List.of(PARAMETER_NAME_DISCOVERY), extraction -> extraction.add(PARAMETER_NAME_DISCOVERY, Fact.of(new NameDiscovery(
                    NameSource.METHOD_PARAMETERS, "DefaultParameterNameDiscoverer asks StandardReflectionParameterNameDiscoverer (javac "
                    + "-parameters) only: LocalVariableTableParameterNameDiscoverer is gone from 6.1.0", DISCOVERER))));

    static final FactStrategy INHERITANCE_INTERFACES = FactStrategy.body("web.parameter-annotations.5.3",
            framework(VersionRange.between("5.3", "6.1.3")), List.of(PARAMETER_ANNOTATION_INHERITANCE), extraction -> extraction.add(
                    PARAMETER_ANNOTATION_INHERITANCE, Fact.of(new AnnotationInheritance(InheritedFrom.INTERFACE, "HandlerMethod's parameters "
                            + "merge the annotations of the methods they override in the class's interfaces "
                            + "(getInterfaceParameterAnnotations: 5.3.31, 6.0.23; AnnotatedMethod 6.1.0 to 6.1.2), not its superclasses'",
                            Location.member("org.springframework.web.method.HandlerMethod", "getInterfaceParameterAnnotations")))));
    static final FactStrategy INHERITANCE_SUPERCLASSES = FactStrategy.body("web.parameter-annotations.6.1.3",
            framework(VersionRange.between("6.1.3", "6.2.11")), List.of(PARAMETER_ANNOTATION_INHERITANCE), extraction -> {
                Location source = Location.member("org.springframework.core.annotation.AnnotatedMethod", "getInheritedParameterAnnotations");
                extraction.add(PARAMETER_ANNOTATION_INHERITANCE, Fact.of(new AnnotationInheritance(InheritedFrom.INTERFACE, "AnnotatedMethod "
                        + "merges the annotations of the methods a parameter's method overrides in interfaces", source)));
                extraction.add(PARAMETER_ANNOTATION_INHERITANCE, Fact.of(new AnnotationInheritance(InheritedFrom.SUPERCLASS_PUBLIC, "and from "
                        + "6.1.3 in superclasses, their public methods only (getInheritedParameterAnnotations walks getSuperclass and reads "
                        + "getMethods: 6.1.3, 6.2.8, 6.2.10; 6.1.2 has only getInterfaceParameterAnnotations)", source)));
            });
    static final FactStrategy INHERITANCE_DECLARED = FactStrategy.body("web.parameter-annotations.6.2.11",
            framework(VersionRange.atLeast("6.2.11")), List.of(PARAMETER_ANNOTATION_INHERITANCE), extraction -> {
                Location source = Location.member("org.springframework.core.annotation.AnnotatedMethod", "getInheritedParameterAnnotations");
                extraction.add(PARAMETER_ANNOTATION_INHERITANCE, Fact.of(new AnnotationInheritance(InheritedFrom.INTERFACE, "AnnotatedMethod "
                        + "merges the annotations of the methods a parameter's method overrides in interfaces", source)));
                extraction.add(PARAMETER_ANNOTATION_INHERITANCE, Fact.of(new AnnotationInheritance(InheritedFrom.SUPERCLASS, "and in "
                        + "superclasses, any non-private method (getDeclaredMethods for a superclass from 6.2.11: 6.2.11, 6.2.19, 7.0.0)",
                        source)));
            });

    /**
     * {@code binding(p)}: what Spring binds the parameter from when its method handles a request, at this version, on
     * the stack serving handlers: TRUE with the resolver that takes it; UNKNOWN, keeping the kind, when it binds by a
     * name Spring can't discover (the request fails), or where the stacks read it differently. UNKNOWN with no value
     * for a functional handler's parameter, which isn't invoked through argument resolvers; UNKNOWN keeping the
     * annotated reading where the method is both.
     */
    public static final Fn1<Parameter, Binding> BINDING = Fn1.of("binding", EnumType.of(Binding.class), "parameter", CodeTypes.PARAMETER,
            Bindings::memoised).covering(framework(VersionRange.atLeast("5.3")));

    private Bindings() {
    }

    public static List<RelationDef<?>> relations() {
        return List.of(SIMPLE_VALUE_TYPE, PARAMETER_NAME_DISCOVERY, PARAMETER_ANNOTATION_INHERITANCE);
    }

    public static List<FactStrategy> strategies() {
        return List.of(SIMPLE_BEFORE_SIX_ONE, SIMPLE_SIX_ONE, NAMES_BEFORE_SIX_ONE, NAMES_SIX_ONE, INHERITANCE_INTERFACES, INHERITANCE_SUPERCLASSES,
                INHERITANCE_DECLARED);
    }

    private static Applicability.InRange framework(VersionRange range) {
        return new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, range);
    }

    private static void simpleTypes(Extraction extraction, List<String> types, String reason, Location source) {
        for (String type : types) {
            extraction.add(SIMPLE_VALUE_TYPE, Fact.of(new SimpleType(TypeName.of(type), reason, source)));
        }
    }

    // ---- binding(p) ----

    /** A binding annotation, the kind it binds, and whether it binds by a name it may leave to the parameter. */
    private record ByAnnotation(TypeSym annotation, Binding binding, boolean named) {
    }

    private static final ByAnnotation REQUEST_PARAM = new ByAnnotation(SpringFramework.REQUEST_PARAM, Binding.REQUEST_PARAM, true);
    private static final ByAnnotation PATH_VARIABLE = new ByAnnotation(SpringFramework.PATH_VARIABLE, Binding.PATH_VARIABLE, true);
    private static final ByAnnotation MATRIX_VARIABLE = new ByAnnotation(SpringFramework.MATRIX_VARIABLE, Binding.MATRIX_VARIABLE, true);
    private static final ByAnnotation MODEL_ATTRIBUTE = new ByAnnotation(SpringFramework.MODEL_ATTRIBUTE, Binding.MODEL_ATTRIBUTE, false);
    private static final ByAnnotation REQUEST_BODY = new ByAnnotation(SpringFramework.REQUEST_BODY, Binding.REQUEST_BODY, false);
    private static final ByAnnotation REQUEST_PART = new ByAnnotation(SpringFramework.REQUEST_PART, Binding.REQUEST_PART, true);
    private static final ByAnnotation REQUEST_HEADER = new ByAnnotation(SpringFramework.REQUEST_HEADER, Binding.REQUEST_HEADER, true);
    private static final ByAnnotation COOKIE_VALUE = new ByAnnotation(SpringFramework.COOKIE_VALUE, Binding.COOKIE, true);
    private static final ByAnnotation VALUE = new ByAnnotation(SpringFramework.VALUE, Binding.VALUE, false);
    private static final ByAnnotation SESSION_ATTRIBUTE = new ByAnnotation(SpringFramework.SESSION_ATTRIBUTE, Binding.SESSION_ATTRIBUTE, true);
    private static final ByAnnotation REQUEST_ATTRIBUTE = new ByAnnotation(SpringFramework.REQUEST_ATTRIBUTE, Binding.REQUEST_ATTRIBUTE, true);

    /** MVC's annotation-based resolvers, in {@code getDefaultArgumentResolvers}' order. */
    private static final List<ByAnnotation> MVC_ANNOTATIONS = List.of(REQUEST_PARAM, PATH_VARIABLE, MATRIX_VARIABLE, MODEL_ATTRIBUTE, REQUEST_BODY,
            REQUEST_PART, REQUEST_HEADER, COOKIE_VALUE, VALUE, SESSION_ATTRIBUTE, REQUEST_ATTRIBUTE);
    /** WebFlux's, in {@code ControllerMethodResolver.initResolvers}' order: {@code @ModelAttribute} after {@code @RequestPart}. */
    private static final List<ByAnnotation> WEBFLUX_ANNOTATIONS = List.of(REQUEST_PARAM, PATH_VARIABLE, MATRIX_VARIABLE, REQUEST_BODY, REQUEST_PART,
            MODEL_ATTRIBUTE, REQUEST_HEADER, COOKIE_VALUE, VALUE, SESSION_ATTRIBUTE, REQUEST_ATTRIBUTE);

    /**
     * A type-based resolver: the types it takes, with their subtypes, and the JDK types it takes only as they are
     * ({@code Locale.class == paramType}: a {@code ZoneOffset} isn't a {@code ZoneId} here).
     */
    private record ByType(List<TypeSym> types, List<String> jdkTypes, List<String> exactJdkTypes, Binding binding, String resolver) {
        ByType(List<TypeSym> types, List<String> jdkTypes, Binding binding, String resolver) {
            this(types, jdkTypes, List.of(), binding, resolver);
        }
    }

    /** The JDK types the request resolvers compare by identity, on both stacks. */
    private static final List<String> EXACT_REQUEST_TYPES = List.of("java.util.Locale", "java.util.TimeZone", "java.time.ZoneId");

    /** MVC's type-based resolvers, in order, between the annotations and the catch-alls. */
    private static final List<ByType> MVC_TYPES = List.of(
            new ByType(List.of(SpringWeb.WEB_REQUEST, JakartaEe.SERVLET_REQUEST, SpringWeb.MULTIPART_REQUEST, SpringFramework.HTTP_METHOD),
                    List.of(), EXACT_REQUEST_TYPES, Binding.REQUEST, "ServletRequestMethodArgumentResolver"),
            new ByType(List.of(JakartaEe.HTTP_SESSION), List.of(), Binding.SESSION, "ServletRequestMethodArgumentResolver"),
            new ByType(List.of(), List.of("java.io.InputStream", "java.io.Reader"), Binding.REQUEST_BODY, "ServletRequestMethodArgumentResolver"),
            new ByType(List.of(JakartaEe.SERVLET_RESPONSE), List.of("java.io.OutputStream", "java.io.Writer"), Binding.RESPONSE,
                    "ServletResponseMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.HTTP_ENTITY), List.of(), Binding.HTTP_ENTITY, "HttpEntityMethodProcessor"),
            new ByType(List.of(SpringWeb.REDIRECT_ATTRIBUTES), List.of(), Binding.MODEL, "RedirectAttributesMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.MODEL), List.of(), Binding.MODEL, "ModelMethodProcessor"),
            new ByType(List.of(SpringWeb.ERRORS), List.of(), Binding.ERRORS, "ErrorsMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.SESSION_STATUS), List.of(), Binding.FRAMEWORK, "SessionStatusMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.URI_COMPONENTS_BUILDER), List.of(), Binding.FRAMEWORK, "UriComponentsBuilderMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.API_VERSION), List.of(), Binding.REQUEST, "ApiVersionMethodArgumentResolver (7.0)"),
            new ByType(List.of(), List.of("java.security.Principal"), Binding.PRINCIPAL, "PrincipalMethodArgumentResolver"));
    /** WebFlux's type-based resolvers, in order. */
    private static final List<ByType> WEBFLUX_TYPES = List.of(
            new ByType(List.of(SpringWeb.HTTP_ENTITY), List.of(), Binding.HTTP_ENTITY, "HttpEntityMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.MODEL), List.of(), Binding.MODEL, "ModelMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.ERRORS), List.of(), Binding.ERRORS, "ErrorsMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.SERVER_WEB_EXCHANGE), List.of(), Binding.EXCHANGE, "ServerWebExchangeMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.SERVER_HTTP_REQUEST, SpringFramework.HTTP_METHOD), List.of(), EXACT_REQUEST_TYPES, Binding.REQUEST,
                    "ServerWebExchangeMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.SERVER_HTTP_RESPONSE), List.of(), Binding.RESPONSE, "ServerWebExchangeMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.URI_COMPONENTS_BUILDER, SpringWeb.URI_BUILDER), List.of(), Binding.FRAMEWORK,
                    "ServerWebExchangeMethodArgumentResolver"),
            new ByType(List.of(), List.of("java.security.Principal"), Binding.PRINCIPAL, "PrincipalMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.SESSION_STATUS), List.of(), Binding.FRAMEWORK, "SessionStatusMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.WEB_SESSION), List.of(), Binding.SESSION, "WebSessionMethodArgumentResolver"),
            new ByType(List.of(SpringWeb.API_VERSION), List.of(), Binding.REQUEST, "ApiVersionMethodArgumentResolver (7.0)"));

    private static final TypeName MAP = TypeName.of("java.util.Map");
    private static final TypeName OPTIONAL = TypeName.of("java.util.Optional");

    /** {@code binding(p)}, computed once per scan with the reads it made replayed ({@link ReadMemo}). */
    private static Fact<Binding> memoised(Parameter parameter, FunctionContext context) {
        return ReadMemo.of(context, new BindingKey(parameter), facts -> binding(parameter, facts));
    }

    private record BindingKey(Parameter parameter) {
    }

    private static Fact<Binding> binding(Parameter parameter, FunctionContext context) {
        List<Fact<Stack>> stacks = Handlers.stacks(context);
        if (stacks.isEmpty()) {
            return Fact.of((Binding) null, new Evidence("no stack serves handlers: Boot deduces no web application", Location.NOWHERE))
                    .withTruth(Tri.FALSE);
        }
        Set<Kind> handles = handlerUses(context).getOrDefault(parameter.method(), Uses.NONE).kinds();
        if (handles.contains(Kind.FUNCTIONAL)) {
            return functional(parameter, stacks, handles.contains(Kind.ANNOTATED), context);
        }
        return byResolvers(parameter, stacks, context);
    }

    /**
     * A functional handler's parameter: UNKNOWN, with the reason. Spring calls a route's handler through a
     * {@code HandlerFunctionAdapter} (MVC's and WebFlux's), which passes the request as it is: no argument resolver
     * binds it, and what the handler reads from it ({@code request.param("x")}) is the code's, not a binding. No value;
     * where the method is an annotated handler too, the annotated reading, UNKNOWN, as it binds so only on that path.
     */
    private static Fact<Binding> functional(Parameter parameter, List<Fact<Stack>> stacks, boolean annotatedToo, FunctionContext context) {
        Location at = Location.member(parameter.method().owner().binaryName(), parameter.method().key().render());
        Evidence why = new Evidence("a functional handler isn't invoked through argument resolvers: " + Handlers.render(parameter.method())
                + " handles a route, and Spring passes it the request as it is", at);
        if (!annotatedToo) {
            return Fact.of((Binding) null, why).undetermined();
        }
        return byResolvers(parameter, stacks, context).withTruth(Tri.UNKNOWN).because(why)
                .because(new Evidence("it is an annotated handler too, where argument resolvers bind it as this says", at));
    }

    /**
     * How a method handles requests: the kinds of handler it is, and the bridges Spring maps it through
     * ({@link Handlers#methods}), whose overridden methods' parameter annotations it inherits.
     */
    private record Uses(Set<Kind> kinds, Set<MethodRef> through) {
        static final Uses NONE = new Uses(Set.of(), Set.of());
    }

    /** How each method handles requests: the handler relation's rows, read once per scan and settings. */
    private static Map<MethodRef, Uses> handlerUses(FactAccess facts) {
        List<Fact<Handler>> rows = facts.rows(Handlers.HANDLER);
        CodeIndex index = facts.scan().facet(CodeIndex.class).orElse(null);
        return facts.memo(new HandlerRows(rows), () -> {
            Map<MethodRef, Uses> uses = new HashMap<>();
            for (Fact<Handler> row : rows) {
                if (row.truth() == Tri.FALSE) {
                    continue;
                }
                Handler handler = row.value();
                Uses use = uses.computeIfAbsent(handler.method(), method -> new Uses(EnumSet.noneOf(Kind.class), new LinkedHashSet<>()));
                use.kinds().add(handler.kind());
                if (index != null && handler.kind() == Kind.ANNOTATED && !handler.type().equals(handler.method().owner())) {
                    Handlers.bridgeFor(handler.type(), handler.method(), index).ifPresent(use.through()::add);
                }
            }
            return uses;
        });
    }

    /** The handler rows a map was read from, by identity: the same list is the same rows. */
    private record HandlerRows(List<?> rows) {
        @Override
        public boolean equals(Object other) {
            return other instanceof HandlerRows that && rows == that.rows;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(rows);
        }
    }

    /** What the argument resolvers bind the parameter from, on each stack that may serve it. */
    private static Fact<Binding> byResolvers(Parameter parameter, List<Fact<Stack>> stacks, FunctionContext context) {
        Fact<Binding> first = null;
        Set<Binding> kinds = new LinkedHashSet<>();
        List<Evidence> each = new ArrayList<>();
        for (Fact<Stack> stack : stacks) {
            Fact<Binding> read = binding(parameter, stack.value(), context);
            kinds.add(read.value());
            each.add(new Evidence("on " + stack.value() + ": " + read.value(), Location.NOWHERE));
            Fact<Binding> labelled = read.and(stack.truth() == Tri.TRUE ? Fact.of(null) : stack);
            first = first == null ? labelled : first;
        }
        if (kinds.size() == 1) {
            return first;
        }
        Fact<Binding> answer = first.withTruth(Tri.UNKNOWN);
        for (Evidence evidence : each) {
            answer = answer.because(evidence);
        }
        return answer;
    }

    /** The parameter's binding on one stack. */
    static Fact<Binding> binding(Parameter parameter, Stack stack, FactAccess facts) {
        CodeIndex index = facts.scan().facet(CodeIndex.class).orElse(null);
        Location at = Location.member(parameter.method().owner().binaryName(), parameter.method().key().render());
        Optional<ParamInfo> info = CodeTypes.parameterInfo(parameter, facts);
        if (index == null || info.isEmpty()) {
            return Fact.of((Binding) null, new Evidence(parameter.render() + " can't be read", at)).<Binding>undetermined().partial();
        }
        TypeName type = CodeTypes.declared(info.get().type());
        List<Merged> annotations = annotations(parameter, index, facts);
        boolean mvc = stack == Stack.SERVLET;
        String adapter = mvc ? "RequestMappingHandlerAdapter.getDefaultArgumentResolvers" : "ControllerMethodResolver.initResolvers";
        Location resolvers = mvc ? Location.member("org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter",
                "getDefaultArgumentResolvers") : Location.member("org.springframework.web.reactive.result.method.annotation.ControllerMethodResolver",
                "initResolvers");
        // MVC's first resolver, RequestParamMethodArgumentResolver(useDefaultResolution = false), also takes an
        // unannotated multipart (MultipartFile, Part, their arrays and collections) not marked @RequestPart.
        if (mvc && find(annotations, SpringFramework.REQUEST_PARAM, facts).isEmpty() && find(annotations, SpringFramework.REQUEST_PART, facts).isEmpty()
                && multipart(info.get(), index, facts)) {
            return named(Fact.of(Binding.REQUEST_PARAM, new Evidence(parameter.render() + " is a multipart file: a request parameter "
                    + "(RequestParamMethodArgumentResolver, first in " + adapter + ")", resolvers)), "", parameter, info.get(), facts);
        }
        for (ByAnnotation candidate : mvc ? MVC_ANNOTATIONS : WEBFLUX_ANNOTATIONS) {
            Optional<Merged> found = find(annotations, candidate.annotation(), facts);
            if (found.isEmpty()) {
                continue;
            }
            Merged annotation = found.get();
            String where = annotation.declaredOn() instanceof Annotated.OnParameter on && !on.method().equals(parameter.method())
                    ? " (inherited from " + CodeTypes.render(on.method()) + ")" : "";
            Fact<Binding> bound = Fact.of(candidate.binding(), new Evidence(parameter.render() + " has @" + annotation.type().simpleName() + where
                    + ": " + candidate.binding(), at));
            boolean map = candidate.named() && mapForm(candidate, type, index, facts) == Tri.TRUE;
            if (!candidate.named() || map) {
                return bound;
            }
            String name = annotation.string("name").filter(text -> !text.isEmpty()).orElse(annotation.string("value").orElse(""));
            return named(bound, name, parameter, info.get(), facts);
        }
        // WebFlux's type-based resolvers see through a Mono, but only those for the principal, the session and Errors
        // accept one (checkParameterType); the others, and the catch-all request parameter, reject it
        // (checkParameterTypeNoReactiveWrapper: the request fails).
        Optional<TypeName> mono = mvc ? Optional.empty() : monoArgument(info.get());
        TypeName unwrapped = mono.orElse(type);
        boolean annotated = !annotations.isEmpty();
        for (ByType candidate : mvc ? MVC_TYPES : WEBFLUX_TYPES) {
            Tri matches = matches(unwrapped, candidate, index, facts);
            if (matches == Tri.TRUE) {
                Fact<Binding> bound = Fact.of(candidate.binding(), new Evidence(parameter.render() + " is a " + unwrapped.simpleName() + ": "
                        + candidate.binding() + " (" + candidate.resolver() + ")", at));
                if (mono.isPresent() && !Set.of(Binding.PRINCIPAL, Binding.SESSION, Binding.ERRORS).contains(candidate.binding())) {
                    return bound.withTruth(Tri.UNKNOWN).because(new Evidence(candidate.resolver() + " rejects a Mono of it "
                            + "(checkParameterTypeNoReactiveWrapper): Spring fails the request", at));
                }
                return bound;
            }
        }
        if (mono.isPresent() && simple(unwrapped, facts).value() == Tri.TRUE) {
            return Fact.of(Binding.REQUEST_PARAM, new Evidence(parameter.render() + " is a Mono of the simple type " + unwrapped.simpleName()
                    + ": RequestParamMethodArgumentResolver rejects the wrapper (checkParameterTypeNoReactiveWrapper), so Spring fails the "
                    + "request", at)).withTruth(Tri.UNKNOWN);
        }
        // The map processors take a Map with no parameter annotation at all.
        if (!annotated && assignable(type, MAP, index) == Tri.TRUE) {
            return Fact.of(Binding.MODEL, new Evidence(parameter.render() + " is an unannotated Map: the model ("
                    + (mvc ? "MapMethodProcessor" : "ModelMethodArgumentResolver") + ")", at));
        }
        TypeName nested = type.equals(OPTIONAL) ? optionalArgument(info.get()).orElse(TypeName.OBJECT) : type;
        Fact<Tri> simple = simple(nested, facts);
        if (simple.value() == Tri.FALSE) {
            return simple.withValue(Binding.MODEL_ATTRIBUTE).because(new Evidence(parameter.render() + " is a " + nested.simpleName()
                    + ", no simple value type: a model attribute (ModelAttributeMethodProcessor, the catch-all last in " + adapter + ")", at));
        }
        Fact<Binding> param = simple.withValue(Binding.REQUEST_PARAM).because(new Evidence(parameter.render() + " is a " + nested.simpleName()
                + ", a simple value type: a request parameter (RequestParamMethodArgumentResolver's default resolution)", at));
        if (simple.value() == Tri.UNKNOWN) {
            param = param.withTruth(Tri.UNKNOWN);
        }
        return named(param, "", parameter, info.get(), facts);
    }

    /**
     * A binding by {@code name}, or by the parameter's name where it is empty: UNKNOWN when the class file has the name
     * only where this version doesn't read it, since Spring then fails the request.
     */
    private static Fact<Binding> named(Fact<Binding> bound, String name, Parameter parameter, ParamInfo info, FactAccess facts) {
        if (!name.isEmpty()) {
            return bound;
        }
        List<Fact<NameDiscovery>> sources = facts.rows(PARAMETER_NAME_DISCOVERY).stream().filter(row -> row.truth() != Tri.FALSE).toList();
        Location at = Location.member(parameter.method().owner().binaryName(), parameter.method().key().render());
        Optional<Fact<NameDiscovery>> reads = sources.stream().filter(row -> row.value().from() == info.nameSource()).findFirst();
        if (reads.isPresent()) {
            return reads.get().truth() == Tri.TRUE ? bound : bound.and(reads.get());
        }
        String where = switch (info.nameSource()) {
            case LOCAL_VARIABLE_TABLE -> "only in its local variable table (compiled without -parameters), which this Spring no longer reads";
            case NONE -> "nowhere (compiled without -parameters or -g, or a method without code)";
            case METHOD_PARAMETERS -> "in MethodParameters, which this Spring doesn't read";
        };
        Fact<Binding> unnamed = bound.withTruth(Tri.UNKNOWN).because(new Evidence(parameter.render() + " binds by its name, which the class file "
                + "has " + where + ": Spring fails the request (IllegalArgumentException, \"Ensure that the compiler uses the '-parameters' "
                + "flag\")", at));
        for (Fact<NameDiscovery> source : sources) {
            unnamed = unnamed.because(new Evidence("parameter names come from " + source.value().from() + ": " + source.value().reason(),
                    source.value().source()));
        }
        return unnamed;
    }

    /**
     * The parameter's annotations as Spring's {@code HandlerMethod} sees them: written directly on it (no
     * meta-annotations: {@code MethodParameter.getParameterAnnotation} tests each annotation's type), then those on the
     * parameters of the methods it overrides, from the kinds of supertype this version reads.
     */
    private static List<Merged> annotations(Parameter parameter, CodeIndex index, FactAccess facts) {
        Set<InheritedFrom> from = new LinkedHashSet<>();
        facts.rows(PARAMETER_ANNOTATION_INHERITANCE).stream().filter(row -> row.truth() != Tri.FALSE).forEach(row -> from.add(row.value().from()));
        MergedAnnotations search = SpringAnnotations.of(facts);
        List<Merged> all = new ArrayList<>(search.all(new Annotated.OnParameter(parameter.method(), parameter.index()),
                MergedAnnotations.Search.TYPE_HIERARCHY));
        // Mapped through a bridge, the parameter also inherits from the methods the bridge overrides.
        Set<MethodRef> through = handlerUses(facts).getOrDefault(parameter.method(), Uses.NONE).through();
        for (MethodRef bridge : through) {
            for (Merged each : search.all(new Annotated.OnParameter(bridge, parameter.index()), MergedAnnotations.Search.TYPE_HIERARCHY)) {
                if (each.declaredOn() instanceof Annotated.OnParameter on && !on.method().equals(bridge) && all.stream()
                        .noneMatch(seen -> seen.declaredOn().equals(each.declaredOn()) && seen.type().equals(each.type()))) {
                    all.add(each);
                }
            }
        }
        List<Merged> kept = new ArrayList<>();
        for (Merged merged : all) {
            if (merged.distance() != 0 || !(merged.declaredOn() instanceof Annotated.OnParameter on)) {
                continue;
            }
            if (!on.method().equals(parameter.method())) {
                boolean isInterface = index.type(on.method().owner()).map(TypeInfo::isInterface).orElse(false);
                boolean isPublic = index.type(on.method().owner()).flatMap(type -> type.method(on.method().key()))
                        .map(method -> method.is(AccessFlag.PUBLIC)).orElse(false);
                boolean read = isInterface ? from.contains(InheritedFrom.INTERFACE)
                        : from.contains(InheritedFrom.SUPERCLASS) || isPublic && from.contains(InheritedFrom.SUPERCLASS_PUBLIC);
                if (!read) {
                    continue;
                }
            }
            kept.add(merged);
        }
        return kept;
    }

    private static Optional<Merged> find(List<Merged> annotations, TypeSym symbol, FactAccess facts) {
        Set<String> names = AnnotationFacts.names(symbol, facts.scan());
        return annotations.stream().filter(merged -> names.contains(merged.type().binaryName())).findFirst();
    }

    /**
     * Whether a by-name annotation is its map form, which binds every value and needs no name: a {@code Map} for
     * {@code @RequestParam}, {@code @PathVariable} and {@code @MatrixVariable} with no name, a {@code Map},
     * {@code MultiValueMap} or {@code HttpHeaders} for {@code @RequestHeader}.
     */
    private static Tri mapForm(ByAnnotation candidate, TypeName type, CodeIndex index, FactAccess facts) {
        if (candidate == REQUEST_HEADER) {
            return assignable(type, MAP, index).or(assignableToAny(type, SpringWeb.HTTP_HEADERS, index, facts));
        }
        if (candidate == REQUEST_PARAM || candidate == PATH_VARIABLE || candidate == MATRIX_VARIABLE) {
            return assignable(type, MAP, index);
        }
        return Tri.FALSE;
    }

    /**
     * MVC's {@code MultipartResolutionDelegate.isMultipartArgument}, after {@code nestedIfOptional}: exactly a
     * {@code MultipartFile} or a Servlet {@code Part}, an array of one, or a {@code Collection} or {@code List} of one
     * (6.2.8: the types compared by identity, not assignability).
     */
    private static boolean multipart(ParamInfo info, CodeIndex index, FactAccess facts) {
        Optional<GenericType> generic = info.genericType();
        TypeName type = CodeTypes.declared(info.type());
        if (type.equals(OPTIONAL)) {
            generic = argument(generic);
            type = generic.map(Bindings::erasure).orElse(TypeName.OBJECT);
        }
        Set<String> parts = new LinkedHashSet<>(AnnotationFacts.names(SpringWeb.MULTIPART_FILE, facts.scan()));
        parts.addAll(AnnotationFacts.names(JakartaEe.SERVLET_PART, facts.scan()));
        String name = type.binaryName();
        if (parts.contains(name) || name.endsWith("[]") && parts.contains(name.substring(0, name.length() - 2))) {
            return true;
        }
        if (name.equals("java.util.Collection") || assignable(type, TypeName.of("java.util.List"), index) == Tri.TRUE) {
            return argument(generic).map(Bindings::erasure).map(element -> parts.contains(element.binaryName())).orElse(false);
        }
        return false;
    }

    private static Tri matches(TypeName type, ByType candidate, CodeIndex index, FactAccess facts) {
        Tri answer = Tri.FALSE;
        for (TypeSym symbol : candidate.types()) {
            answer = answer.or(assignableToAny(type, symbol, index, facts));
        }
        for (String name : candidate.jdkTypes()) {
            answer = answer.or(assignable(type, TypeName.of(name), index));
        }
        if (candidate.exactJdkTypes().contains(type.binaryName())) {
            answer = Tri.TRUE;
        }
        return answer;
    }

    /** Whether {@code type} is (a subtype of) one of {@code symbol}'s spellings in this scan. */
    private static Tri assignableToAny(TypeName type, TypeSym symbol, CodeIndex index, FactAccess facts) {
        Tri answer = Tri.FALSE;
        for (String name : AnnotationFacts.names(symbol, facts.scan())) {
            answer = answer.or(assignable(type, TypeName.of(name), index));
        }
        return answer;
    }

    private static Tri assignable(TypeName type, TypeName supertype, CodeIndex index) {
        if (type.equals(supertype)) {
            return Tri.TRUE;
        }
        if (!CodeTypes.isClass(type)) {
            return Tri.FALSE;
        }
        return index.hierarchy().isSubtype(type, supertype);
    }

    /**
     * Whether Spring binds {@code type} as one value ({@code BeanUtils.isSimpleProperty}): a primitive, a subtype of a
     * {@code simpleValueType} row, or an array of one.
     */
    static Fact<Tri> simple(TypeName type, FactAccess facts) {
        TypeName element = type;
        if (element.binaryName().endsWith("[]")) {
            element = TypeName.of(element.binaryName().substring(0, element.binaryName().length() - 2));
        }
        if (!CodeTypes.isClass(element)) {
            return Fact.of(element.binaryName().endsWith("[]") || element.binaryName().equals("void") ? Tri.FALSE : Tri.TRUE);
        }
        CodeIndex index = facts.scan().facet(CodeIndex.class).orElse(null);
        Tri answer = Tri.FALSE;
        for (Fact<SimpleType> row : facts.rows(SIMPLE_VALUE_TYPE)) {
            if (row.truth() == Tri.FALSE) {
                continue;
            }
            Tri is = index == null ? Tri.UNKNOWN : assignable(element, row.value().type(), index);
            if (is == Tri.TRUE) {
                return row.withValue(Tri.TRUE).because(new Evidence(element.simpleName() + " is a simple value type: " + row.value().reason(),
                        row.value().source()));
            }
            answer = answer.or(is);
        }
        return Fact.of(answer);
    }

    /** The type argument of an {@code Optional<T>} parameter, erased. */
    private static Optional<TypeName> optionalArgument(ParamInfo info) {
        return typeArgument(info);
    }

    /** The type argument of a WebFlux {@code Mono<T>} parameter, which its type-based resolvers unwrap. */
    private static Optional<TypeName> monoArgument(ParamInfo info) {
        if (!CodeTypes.declared(info.type()).binaryName().equals("reactor.core.publisher.Mono")) {
            return Optional.empty();
        }
        return typeArgument(info);
    }

    private static Optional<TypeName> typeArgument(ParamInfo info) {
        return argument(info.genericType()).filter(argument -> argument instanceof GenericType.Declared || argument instanceof GenericType.ArrayOf)
                .map(Bindings::erasure);
    }

    /** The one type argument of a generic type, if it has exactly one. */
    private static Optional<GenericType> argument(Optional<GenericType> generic) {
        return generic.filter(GenericType.Declared.class::isInstance).map(GenericType.Declared.class::cast)
                .filter(declared -> declared.arguments().size() == 1).map(declared -> declared.arguments().getFirst());
    }

    private static TypeName erasure(GenericType type) {
        return switch (type) {
            case GenericType.Declared declared -> declared.name();
            case GenericType.ArrayOf array -> TypeName.of(erasure(array.component()).binaryName() + "[]");
            case GenericType.Primitive primitive -> TypeName.of(primitive.render());
            default -> TypeName.OBJECT;
        };
    }
}
