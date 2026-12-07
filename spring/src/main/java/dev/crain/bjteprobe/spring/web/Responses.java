package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.GenericType;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.annotations.Annotated;
import dev.crain.bjteprobe.code.annotations.Merged;
import dev.crain.bjteprobe.code.annotations.MergedAnnotations;
import dev.crain.bjteprobe.codequery.CodeTypes;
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
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.ReadMemo;
import dev.crain.bjteprobe.query.schema.Fn1;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.spring.annotations.AnnotationFacts;
import dev.crain.bjteprobe.spring.annotations.MergedAnnotation;
import dev.crain.bjteprobe.spring.annotations.SpringAnnotations;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringWeb;
import dev.crain.bjteprobe.spring.web.Handler.Stack;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What a handler writes as the response body: {@code writesBody(h)} and {@code responseType(h)}, and the
 * {@code responseWrapper} version fact they read. Spring's return value handlers (MVC's
 * {@code RequestMappingHandlerAdapter.getDefaultReturnValueHandlers}, WebFlux's result handlers) are asked in order:
 *
 * <ul>
 *   <li>a <b>view</b> ({@code ModelAndView}, {@code View}, {@code Model}; MVC) or <b>headers</b> alone
 *       ({@code HttpHeaders}) write no body, whatever the annotations;</li>
 *   <li>a <b>stream</b> ({@code ResponseBodyEmitter}, {@code SseEmitter}, {@code StreamingResponseBody}; MVC) writes
 *       what the handler sends as it runs: a body, of a type no one can tell;</li>
 *   <li>an <b>entity</b> ({@code HttpEntity}, {@code ResponseEntity}; not {@code RequestEntity}) writes its body, and
 *       from 6.0 a <b>problem</b> ({@code ProblemDetail}, {@code ErrorResponse}) writes itself;</li>
 *   <li>an <b>async</b> value ({@code Callable}, {@code DeferredResult}, {@code WebAsyncTask}, {@code CompletionStage},
 *       and {@code ListenableFuture} before 7.0) or a <b>reactive</b> one ({@code Mono}, {@code Flux}, any
 *       {@code Publisher}) is handled again as the value it completes with;</li>
 *   <li>anything else is a body only under {@code @ResponseBody} on the method or its class ({@code @RestController}),
 *       searched through the type hierarchy with meta-annotations; {@code Optional} is unwrapped there (MVC's
 *       converters, WebFlux's {@code ReactiveAdapterRegistry}). {@code void} and {@code Void} write none.</li>
 * </ul>
 *
 * <p>javap of 5.3.31, 6.0.0 and 7.0.0 (MVC's handlers and their {@code supportsReturnType}, WebFlux's
 * {@code ResponseEntityResultHandler}, spring-core's {@code ReactiveAdapterRegistry}). Not modelled: a Flux streamed as
 * server-sent events, custom return value handlers, Kotlin's coroutines, and MVC's {@code @ModelAttribute} return
 * values.
 */
public final class Responses {
    /** How a return value handler treats a type. */
    public enum WrapperKind {
        /** A view: no body. */
        VIEW,
        /** Headers alone: no body. */
        HEADERS,
        /** A body the handler streams as it runs, of a type no one can tell. */
        STREAM,
        /** An entity: the body is its type argument. */
        ENTITY,
        /** A problem: the value itself is the body (6.0 on). */
        PROBLEM,
        /** Completed later: handled again as its type argument. */
        ASYNC,
        /** A reactive type: handled again as its type argument. */
        REACTIVE,
        /** Unwrapped to its type argument where a body is written. */
        OPTIONAL
    }

    /** A row of {@code responseWrapper}: a return type a stack's handlers treat specially, before {@code @ResponseBody}. */
    public record ResponseWrapper(Stack stack, TypeName type, WrapperKind kind, String reason, Location source) {
        public static final EntityType<ResponseWrapper> TYPE = EntityType.of("ResponseWrapper", ResponseWrapper.class,
                row -> row.stack() + " " + row.type().binaryName() + " " + row.kind());
        public static final Attr<ResponseWrapper, Stack> STACK = TYPE.attr("stack", EnumType.of(Stack.class), ResponseWrapper::stack);
        public static final Attr<ResponseWrapper, TypeName> WRAPPER_TYPE = TYPE.attr("type", CodeTypes.TYPE, ResponseWrapper::type);
        public static final Attr<ResponseWrapper, WrapperKind> KIND = TYPE.attr("kind", EnumType.of(WrapperKind.class), ResponseWrapper::kind);
        public static final Attr<ResponseWrapper, String> REASON = TYPE.attr("reason", Prim.STRING, ResponseWrapper::reason);
        public static final Attr<ResponseWrapper, Location> SOURCE = TYPE.attr("source", Builtins.LOCATION, ResponseWrapper::source);
    }

    public static final RelationDef<ResponseWrapper> RESPONSE_WRAPPER = RelationDef.of("responseWrapper", ResponseWrapper.TYPE);

    static final FactStrategy FIVE = body("5.3", VersionRange.between("5.3", "6.0"), false, true);
    static final FactStrategy SIX = body("6.0", VersionRange.between("6.0", "7.0"), true, true);
    static final FactStrategy SEVEN = body("7.0", VersionRange.atLeast("7.0"), true, false);

    /**
     * {@code writesBody(h)}: whether the handler's return value is written as the response body, at this version, on
     * its stack: TRUE or FALSE with the handler that decides it; UNKNOWN where an annotation can't be read.
     */
    public static final Fn1<Handler, Tri> WRITES_BODY = Fn1.of("writesBody", Prim.BOOL, "handler", Handler.TYPE,
            (handler, context) -> memoised(handler, context).writes()).covering(framework(VersionRange.atLeast("5.3")));

    /**
     * {@code responseType(h)}: the type Spring writes as the body, unwrapped from entities, async and reactive values and
     * {@code Optional} (a {@code Flux}'s elements' type), erased; no value for a handler that writes none, UNKNOWN where
     * Spring decides from the value at runtime (a wildcard, a raw type, a stream).
     */
    public static final Fn1<Handler, TypeName> RESPONSE_TYPE = Fn1.of("responseType", CodeTypes.TYPE, "handler", Handler.TYPE,
            (handler, context) -> memoised(handler, context).type()).covering(framework(VersionRange.atLeast("5.3")));

    private Responses() {
    }

    public static List<FactStrategy> strategies() {
        return List.of(FIVE, SIX, SEVEN);
    }

    private static Applicability.InRange framework(VersionRange range) {
        return new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, range);
    }

    private static final Location MVC_HANDLERS = Location.member("org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter",
            "getDefaultReturnValueHandlers");
    private static final Location WEBFLUX_ENTITY = Location.member("org.springframework.web.reactive.result.method.annotation.ResponseEntityResultHandler",
            "supports");
    private static final Location ADAPTERS = Location.member("org.springframework.core.ReactiveAdapterRegistry", "<init>");

    private static FactStrategy body(String id, VersionRange range, boolean problems, boolean listenableFuture) {
        return FactStrategy.body("web.response-wrapper." + id, framework(range), List.of(RESPONSE_WRAPPER), extraction -> {
            String mvc = "MVC's return value handlers, before RequestResponseBodyMethodProcessor (" + id + ")";
            add(extraction, Stack.SERVLET, SpringWeb.MODEL_AND_VIEW, WrapperKind.VIEW, "ModelAndViewMethodReturnValueHandler: " + mvc, MVC_HANDLERS);
            add(extraction, Stack.SERVLET, SpringWeb.VIEW, WrapperKind.VIEW, "ViewMethodReturnValueHandler: " + mvc, MVC_HANDLERS);
            add(extraction, Stack.SERVLET, SpringWeb.MODEL, WrapperKind.VIEW, "ModelMethodProcessor: " + mvc, MVC_HANDLERS);
            add(extraction, Stack.SERVLET, SpringWeb.RESPONSE_BODY_EMITTER, WrapperKind.STREAM, "ResponseBodyEmitterReturnValueHandler: " + mvc,
                    MVC_HANDLERS);
            add(extraction, Stack.SERVLET, SpringWeb.STREAMING_RESPONSE_BODY, WrapperKind.STREAM, "StreamingResponseBodyReturnValueHandler: " + mvc,
                    MVC_HANDLERS);
            add(extraction, Stack.SERVLET, SpringWeb.HTTP_ENTITY, WrapperKind.ENTITY, "HttpEntityMethodProcessor: " + mvc, MVC_HANDLERS);
            if (problems) {
                add(extraction, Stack.SERVLET, SpringWeb.PROBLEM_DETAIL, WrapperKind.PROBLEM, "HttpEntityMethodProcessor writes it from 6.0.0", MVC_HANDLERS);
                add(extraction, Stack.SERVLET, SpringWeb.ERROR_RESPONSE, WrapperKind.PROBLEM, "HttpEntityMethodProcessor writes its ProblemDetail "
                        + "from 6.0.0", MVC_HANDLERS);
            }
            add(extraction, Stack.SERVLET, SpringWeb.HTTP_HEADERS, WrapperKind.HEADERS, "HttpHeadersReturnValueHandler: " + mvc, MVC_HANDLERS);
            add(extraction, Stack.SERVLET, "java.util.concurrent.Callable", WrapperKind.ASYNC, "CallableMethodReturnValueHandler: " + mvc,
                    MVC_HANDLERS);
            add(extraction, Stack.SERVLET, SpringWeb.DEFERRED_RESULT, WrapperKind.ASYNC, "DeferredResultMethodReturnValueHandler: " + mvc,
                    MVC_HANDLERS);
            add(extraction, Stack.SERVLET, "java.util.concurrent.CompletionStage", WrapperKind.ASYNC, "DeferredResultMethodReturnValueHandler: "
                    + mvc, MVC_HANDLERS);
            if (listenableFuture) {
                add(extraction, Stack.SERVLET, SpringWeb.LISTENABLE_FUTURE, WrapperKind.ASYNC, "DeferredResultMethodReturnValueHandler, until "
                        + "7.0.0 removed the type", MVC_HANDLERS);
            }
            add(extraction, Stack.SERVLET, SpringWeb.WEB_ASYNC_TASK, WrapperKind.ASYNC, "AsyncTaskMethodReturnValueHandler: " + mvc, MVC_HANDLERS);
            add(extraction, Stack.SERVLET, SpringWeb.PUBLISHER, WrapperKind.REACTIVE, "ResponseBodyEmitterReturnValueHandler's ReactiveTypeHandler "
                    + "collects it: " + mvc, MVC_HANDLERS);
            add(extraction, Stack.SERVLET, "java.util.Optional", WrapperKind.OPTIONAL, "AbstractMessageConverterMethodProcessor unwraps it",
                    Location.member("org.springframework.web.servlet.mvc.method.annotation.AbstractMessageConverterMethodProcessor",
                            "writeWithMessageConverters"));

            add(extraction, Stack.REACTIVE, SpringWeb.HTTP_ENTITY, WrapperKind.ENTITY, "ResponseEntityResultHandler, before ResponseBodyResultHandler",
                    WEBFLUX_ENTITY);
            if (problems) {
                add(extraction, Stack.REACTIVE, SpringWeb.PROBLEM_DETAIL, WrapperKind.PROBLEM, "ResponseEntityResultHandler writes it from 6.0.0",
                        WEBFLUX_ENTITY);
                add(extraction, Stack.REACTIVE, SpringWeb.ERROR_RESPONSE, WrapperKind.PROBLEM, "ResponseEntityResultHandler writes its ProblemDetail "
                        + "from 6.0.0", WEBFLUX_ENTITY);
            }
            add(extraction, Stack.REACTIVE, SpringWeb.HTTP_HEADERS, WrapperKind.HEADERS, "ResponseEntityResultHandler: headers alone", WEBFLUX_ENTITY);
            add(extraction, Stack.REACTIVE, SpringWeb.PUBLISHER, WrapperKind.REACTIVE, "ReactiveAdapterRegistry adapts it", ADAPTERS);
            add(extraction, Stack.REACTIVE, "java.util.concurrent.CompletionStage", WrapperKind.REACTIVE, "ReactiveAdapterRegistry adapts it", ADAPTERS);
            add(extraction, Stack.REACTIVE, "java.util.Optional", WrapperKind.OPTIONAL, "ReactiveAdapterRegistry adapts it", ADAPTERS);
        });
    }

    private static void add(Extraction extraction, Stack stack, TypeSym symbol, WrapperKind kind, String reason, Location source) {
        for (String name : AnnotationFacts.names(symbol, extraction.scan())) {
            add(extraction, stack, name, kind, reason, source);
        }
    }

    private static void add(Extraction extraction, Stack stack, String type, WrapperKind kind, String reason, Location source) {
        extraction.add(RESPONSE_WRAPPER, Fact.of(new ResponseWrapper(stack, TypeName.of(type), kind, reason, source)));
    }

    // ---- writesBody(h), responseType(h) ----

    /** Whether a body is written, and its type. */
    private record Body(Fact<Tri> writes, Fact<TypeName> type) {
        static Body none(Fact<?> because) {
            Fact<Tri> no = because.withValue(Tri.FALSE);
            return new Body(no, because.<TypeName>withValue(null).withTruth(Tri.FALSE));
        }
    }

    private static final int MAX_LAYERS = 8;

    /**
     * A handler's body, computed once per scan for {@code writesBody(h)} and {@code responseType(h)} together, with the
     * reads it made replayed ({@link ReadMemo}).
     */
    private static Body memoised(Handler handler, FunctionContext context) {
        return ReadMemo.of(context, new BodyKey(handler), facts -> body(handler, facts));
    }

    /**
     * The handler row itself: the relation's rows are one list per scan and settings, so a later statement reads the same
     * objects, and a handler's record is dear to hash (its bean, its request pattern).
     */
    private record BodyKey(Handler handler) {
        @Override
        public boolean equals(Object other) {
            return other instanceof BodyKey that && handler == that.handler;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(handler);
        }
    }

    private static Body body(Handler handler, FactAccess facts) {
        Location at = Location.member(handler.method().owner().binaryName(), handler.method().key().render());
        String method = CodeTypes.render(handler.method());
        if (handler.kind() == Handler.Kind.FUNCTIONAL) {
            // A handler function returns a ServerResponse (a Mono of one on WebFlux), which decides what it writes when it
            // runs: whether it writes a body, and of what type, isn't in its signature.
            Fact<Tri> runtime = Fact.of(Tri.UNKNOWN, new Evidence(method + " is a handler function: the ServerResponse it builds decides "
                    + "the body when it runs", at));
            return new Body(runtime, runtime.<TypeName>undetermined());
        }
        Optional<MethodInfo> info = CodeTypes.methodInfo(handler.method(), facts);
        if (info.isEmpty()) {
            Fact<Tri> unread = Fact.of(Tri.UNKNOWN, new Evidence(method + " can't be read", at)).partial();
            return new Body(unread, unread.<TypeName>undetermined());
        }
        if (handler.stack() == Stack.SERVLET) {
            Optional<Body> error = statusReason(handler, facts, at, method);
            if (error.isPresent()) {
                return error.get();
            }
        }
        GenericType type = info.get().genericReturnType().orElseGet(() -> raw(info.get().returnType()));
        type = resolve(type, handler, facts);
        List<Fact<ResponseWrapper>> wrappers = facts.rows(RESPONSE_WRAPPER).stream()
                .filter(row -> row.truth() != Tri.FALSE && row.value().stack() == handler.stack()).toList();
        CodeIndex index = facts.scan().facet(CodeIndex.class).orElse(null);
        Optional<Body> runtime = byValue(type, handler, wrappers, index, at, method);
        if (runtime.isPresent()) {
            return runtime.get();
        }
        Fact<Tri> label = Fact.of(Tri.TRUE);
        boolean entity = false;
        // MVC's ReactiveTypeHandler streams a multi-value Publisher whatever the annotations: as text for CharSequence
        // elements, as server-sent events when the request accepts text/event-stream.
        boolean streamed = false;
        Set<String> monos = AnnotationFacts.names(SpringWeb.MONO, facts.scan());
        Set<String> requestEntities = AnnotationFacts.names(SpringWeb.REQUEST_ENTITY, facts.scan());
        for (int layer = 0; layer < MAX_LAYERS; layer++) {
            if (!(type instanceof GenericType.Declared declared)) {
                if (type instanceof GenericType.Primitive primitive && primitive.render().equals("void")) {
                    return Body.none(label.because(new Evidence(method + " returns void: no body", at)));
                }
                if (type instanceof GenericType.Primitive || type instanceof GenericType.ArrayOf) {
                    break;
                }
                // A wildcard or a type variable no supertype binds: Spring writes the value's runtime class.
                Fact<Tri> writes = writes(entity, streamed, type, handler, facts, label, at, method, index);
                Fact<TypeName> unknown = writes.<TypeName>withValue(null).<TypeName>undetermined().because(new Evidence(method + "'s body is declared "
                        + type.render() + ": Spring picks the converter from the value's class at runtime", at));
                return new Body(writes, writes.value() == Tri.FALSE ? writes.<TypeName>withValue(null).withTruth(Tri.FALSE) : unknown);
            }
            if (declared.name().binaryName().equals("java.lang.Void")) {
                return Body.none(label.because(new Evidence(method + " completes with Void: no body", at)));
            }
            Optional<Fact<ResponseWrapper>> wrapper = wrapper(declared.name(), wrappers, index, requestEntities);
            if (wrapper.isEmpty()) {
                break;
            }
            ResponseWrapper row = wrapper.get().value();
            Evidence why = new Evidence(declared.render() + " is a " + row.type().simpleName() + ": " + row.kind() + " (" + row.reason() + ")",
                    row.source());
            switch (row.kind()) {
                case VIEW, HEADERS -> {
                    return Body.none(label.and(wrapper.get()).because(why));
                }
                case STREAM -> {
                    Fact<Tri> writes = label.and(wrapper.get()).because(why);
                    return new Body(writes, writes.<TypeName>withValue(null).<TypeName>undetermined().because(new Evidence(method + " streams objects it "
                            + "chooses as it runs", at)));
                }
                case PROBLEM -> {
                    Fact<Tri> writes = label.and(wrapper.get()).because(why);
                    return new Body(writes, writes.withValue(TypeName.of("org.springframework.http.ProblemDetail")));
                }
                case ENTITY -> entity = true;
                case REACTIVE -> streamed |= handler.stack() == Stack.SERVLET && !monos.contains(declared.name().binaryName());
                case ASYNC, OPTIONAL -> {
                }
            }
            // Optional is unwrapped only where a body is written: otherwise it is a model attribute.
            if (row.kind() == WrapperKind.OPTIONAL && !entity && responseBody(handler, facts, label, at, method).value() == Tri.FALSE) {
                break;
            }
            label = label.and(wrapper.get()).because(why);
            Optional<GenericType> argument = argument(declared, row.type(), index);
            if (argument.isEmpty()) {
                Fact<Tri> writes = writes(entity, streamed, type, handler, facts, label, at, method, index);
                return new Body(writes, writes.value() == Tri.FALSE ? writes.<TypeName>withValue(null).withTruth(Tri.FALSE)
                        : writes.<TypeName>withValue(null).<TypeName>undetermined().because(new Evidence(declared.render() + " gives " + row.type().simpleName()
                        + " no type argument: Spring picks the converter from the value's class at runtime", at)));
            }
            type = argument.get();
        }
        TypeName erased = erasure(type);
        Fact<Tri> writes = writes(entity, streamed, type, handler, facts, label, at, method, index);
        if (writes.value() == Tri.FALSE) {
            return new Body(writes, writes.<TypeName>withValue(null).withTruth(Tri.FALSE));
        }
        Fact<TypeName> written = writes.withValue(erased);
        return new Body(writes, writes.value() == Tri.UNKNOWN ? written.withTruth(Tri.UNKNOWN) : written);
    }

    /**
     * A return type whose value's class picks the return value handler: MVC asks its handlers with the returned value's
     * class ({@code HandlerMethod.ReturnValueMethodParameter.getParameterType}), so a type some wrapper extends (an
     * {@code Object}, a {@code Serializable}) may be a view, an entity or a body, whatever it is declared; WebFlux's
     * {@code ResponseEntityResultHandler} does the same for a declared {@code Object}. UNKNOWN, with the wrappers it may
     * be; empty for any other type.
     */
    private static Optional<Body> byValue(GenericType type, Handler handler, List<Fact<ResponseWrapper>> wrappers, CodeIndex index, Location at,
            String method) {
        if (!(type instanceof GenericType.Declared declared)) {
            return Optional.empty();
        }
        TypeName name = declared.name();
        List<String> may = new ArrayList<>();
        for (Fact<ResponseWrapper> row : wrappers) {
            TypeName wrapper = row.value().type();
            boolean wider = name.equals(TypeName.OBJECT) || handler.stack() == Stack.SERVLET && !wrapper.equals(name) && index != null
                    && index.hierarchy().isSubtype(wrapper, name) == Tri.TRUE;
            if (wider && !may.contains(wrapper.simpleName())) {
                may.add(wrapper.simpleName());
            }
        }
        if (may.isEmpty()) {
            return Optional.empty();
        }
        Location where = handler.stack() == Stack.SERVLET ? Location.member("org.springframework.web.method.HandlerMethod$ReturnValueMethodParameter",
                "getParameterType") : WEBFLUX_ENTITY;
        Fact<Tri> writes = Fact.of(Tri.UNKNOWN, new Evidence(method + " is declared to return " + name.simpleName() + ": Spring picks the "
                + "return value handler from the returned value's class, which may be " + String.join(", ", may) + " or another", where))
                .because(new Evidence("the value " + method + " returns decides whether it is the body, and of what type", at));
        return Optional.of(new Body(writes, writes.<TypeName>undetermined()));
    }

    /**
     * MVC's {@code @ResponseStatus} with a {@code reason}: {@code ServletInvocableHandlerMethod.invokeAndHandle} sends
     * the status and reason as an error ({@code response.sendError}) and returns before any return value handler, so
     * nothing writes the return value. {@code HandlerMethod} reads the annotation on the method, else on the bean's
     * class, merged through their type hierarchies. Empty where it doesn't apply; UNKNOWN where it can't be read.
     * WebFlux reads the status alone and writes the body.
     */
    private static Optional<Body> statusReason(Handler handler, FactAccess facts, Location at, String method) {
        Set<String> names = AnnotationFacts.names(SpringFramework.RESPONSE_STATUS, facts.scan());
        if (names.isEmpty()) {
            return Optional.empty();
        }
        MergedAnnotations annotations = SpringAnnotations.of(facts);
        Optional<Merged> status = annotations.findAny(new Annotated.OnMethod(handler.method()), names, MergedAnnotations.Search.TYPE_HIERARCHY)
                .or(() -> annotations.findAny(new Annotated.OnType(handler.type()), names, MergedAnnotations.Search.TYPE_HIERARCHY));
        if (status.isEmpty()) {
            return Optional.empty();
        }
        Location invoke = Location.member("org.springframework.web.servlet.mvc.method.annotation.ServletInvocableHandlerMethod", "invokeAndHandle");
        Optional<String> reason = status.get().complete() ? status.get().string("reason") : Optional.empty();
        if (reason.isEmpty()) {
            Fact<Tri> unread = Fact.of(Tri.UNKNOWN, new Evidence("whether " + method + "'s @ResponseStatus has a reason isn't known: it can't "
                    + "be read; with one, Spring sends it as an error and writes no body", invoke)).partial();
            return Optional.of(new Body(unread, unread.<TypeName>undetermined()));
        }
        if (reason.get().isEmpty()) {
            return Optional.empty();
        }
        Location written = MergedAnnotation.location(status.get().declaredOn());
        return Optional.of(Body.none(Fact.of(Tri.TRUE, new Evidence(method + " has @ResponseStatus(reason = \"" + reason.get() + "\"): "
                + "ServletInvocableHandlerMethod sends the status and reason as an error, and no return value handler writes the body",
                written))));
    }

    /**
     * Whether {@code @ResponseBody} applies: on the handler's class (its type hierarchy, {@code @RestController}) or on
     * the method (and the methods it overrides), meta-annotations included, as both stacks' body handlers ask.
     */
    private static Fact<Tri> responseBody(Handler handler, FactAccess facts, Fact<Tri> label, Location at, String method) {
        Set<String> names = AnnotationFacts.names(SpringFramework.RESPONSE_BODY, facts.scan());
        MergedAnnotations annotations = SpringAnnotations.of(facts);
        List<Merged> onType = annotations.all(new Annotated.OnType(handler.type()), MergedAnnotations.Search.TYPE_HIERARCHY);
        List<Merged> onMethod = annotations.all(new Annotated.OnMethod(handler.method()), MergedAnnotations.Search.TYPE_HIERARCHY);
        for (List<Merged> found : List.of(onType, onMethod)) {
            for (Merged merged : found) {
                if (names.contains(merged.type().binaryName())) {
                    String via = merged.metaPath().isEmpty() || merged.metaPath().getFirst().equals(merged.type()) ? ""
                            : " (through @" + merged.metaPath().getFirst().simpleName() + ")";
                    String on = found == onType ? handler.type().simpleName() : method;
                    return label.because(new Evidence(on + " has @ResponseBody" + via + ": the return value is the body", at));
                }
            }
        }
        boolean unread = onType.stream().anyMatch(merged -> !merged.complete()) || onMethod.stream().anyMatch(merged -> !merged.complete());
        if (unread) {
            return label.withValue(Tri.UNKNOWN).because(new Evidence("whether " + method + " has @ResponseBody isn't known: an annotation "
                    + "can't be read", at)).partial();
        }
        return label.withValue(Tri.FALSE).because(new Evidence(method + " has no @ResponseBody, nor has " + handler.type().simpleName()
                + ": the return value is a view or a model attribute", at));
    }

    /**
     * Whether the body is written: always for an entity; for a multi-value Publisher on MVC also without
     * {@code @ResponseBody} (TRUE for text, UNKNOWN otherwise: server-sent events when the request accepts them);
     * otherwise under {@code @ResponseBody}.
     */
    private static Fact<Tri> writes(boolean entity, boolean streamed, GenericType element, Handler handler, FactAccess facts, Fact<Tri> label,
            Location at, String method, CodeIndex index) {
        if (entity) {
            return label;
        }
        Fact<Tri> annotated = responseBody(handler, facts, label, at, method);
        if (!streamed || annotated.value() != Tri.FALSE) {
            return annotated;
        }
        TypeName erased = erasure(element);
        boolean text = erased.binaryName().equals("java.lang.CharSequence") || index != null
                && CodeTypes.isClass(erased) && index.hierarchy().isSubtype(erased, TypeName.of("java.lang.CharSequence")) == Tri.TRUE;
        Location handlerAt = Location.member("org.springframework.web.servlet.mvc.method.annotation.ReactiveTypeHandler", "handleValue");
        return text ? label.because(new Evidence(method + " returns a stream of text, which MVC's ReactiveTypeHandler writes whatever the "
                        + "annotations", handlerAt))
                : label.withValue(Tri.UNKNOWN).because(new Evidence(method + " has no @ResponseBody, but MVC's ReactiveTypeHandler streams a "
                        + "multi-value Publisher as server-sent events when the request accepts text/event-stream", handlerAt));
    }

    /** The first wrapper row {@code type} is (a subtype of); never an entity for a {@code RequestEntity}, which no handler writes. */
    private static Optional<Fact<ResponseWrapper>> wrapper(TypeName type, List<Fact<ResponseWrapper>> wrappers, CodeIndex index,
            Set<String> requestEntities) {
        boolean request = requestEntities.contains(type.binaryName()) || index != null && requestEntities.stream()
                .anyMatch(name -> index.hierarchy().isSubtype(type, TypeName.of(name)) == Tri.TRUE);
        for (Fact<ResponseWrapper> row : wrappers) {
            if (request && row.value().kind() == WrapperKind.ENTITY) {
                continue;
            }
            TypeName wrapper = row.value().type();
            if (type.equals(wrapper) || index != null && index.hierarchy().isSubtype(type, wrapper) == Tri.TRUE) {
                return Optional.of(row);
            }
        }
        return Optional.empty();
    }

    /**
     * The type argument {@code declared} gives its supertype {@code wrapper}'s first parameter ({@code ResponseEntity<T>}
     * as an {@code HttpEntity<T>}, {@code CompletableFuture<T>} as a {@code CompletionStage<T>}); empty for a raw type.
     */
    private static Optional<GenericType> argument(GenericType.Declared declared, TypeName wrapper, CodeIndex index) {
        if (declared.arguments().isEmpty()) {
            return Optional.empty();
        }
        if (declared.name().equals(wrapper) || index == null) {
            return declared.arguments().size() == 1 ? Optional.of(declared.arguments().getFirst()) : Optional.empty();
        }
        Optional<List<GenericType>> through = index.hierarchy().typeArguments(declared.name(), wrapper);
        Optional<TypeInfo> info = index.type(declared.name());
        if (through.isEmpty() || through.get().size() != 1 || info.isEmpty()) {
            return Optional.empty();
        }
        Map<String, GenericType> bindings = new HashMap<>();
        List<GenericType.Parameter> parameters = info.get().typeParameters();
        for (int i = 0; i < parameters.size() && i < declared.arguments().size(); i++) {
            bindings.put(parameters.get(i).name(), declared.arguments().get(i));
        }
        return Optional.of(through.get().getFirst().substitute(bindings));
    }

    /**
     * The return type with the type variables of an inherited method's class bound as the handler's class binds them
     * ({@code AbstractListController<Item>}'s {@code List<T>} is {@code List<Item>}), as Spring's
     * {@code ResolvableType.forMethodReturnType(method, containingClass)} does.
     */
    private static GenericType resolve(GenericType type, Handler handler, FactAccess facts) {
        TypeName owner = handler.method().owner();
        if (owner.equals(handler.type())) {
            return type;
        }
        CodeIndex index = facts.scan().facet(CodeIndex.class).orElse(null);
        if (index == null) {
            return type;
        }
        Optional<TypeInfo> info = index.type(owner);
        Optional<List<GenericType>> arguments = index.hierarchy().typeArguments(handler.type(), owner);
        if (info.isEmpty() || arguments.isEmpty()) {
            return type;
        }
        Map<String, GenericType> bindings = new HashMap<>();
        List<GenericType.Parameter> parameters = info.get().typeParameters();
        for (int i = 0; i < parameters.size() && i < arguments.get().size(); i++) {
            bindings.put(parameters.get(i).name(), arguments.get().get(i));
        }
        return type.substitute(bindings);
    }

    private static GenericType raw(JvmType type) {
        return switch (type) {
            case JvmType.Primitive primitive -> new GenericType.Primitive(primitive);
            case JvmType.Array array -> new GenericType.ArrayOf(raw(array.component()));
            case JvmType.Reference reference -> GenericType.raw(reference.name());
        };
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
