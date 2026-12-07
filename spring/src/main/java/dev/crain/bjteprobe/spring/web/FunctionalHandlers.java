package dev.crain.bjteprobe.spring.web;

import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.FieldInfo;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Source;
import dev.crain.bjteprobe.dataflow.Summaries;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.query.schema.Extraction;
import dev.crain.bjteprobe.query.schema.FactStrategy;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.flow.SpringFlow;
import dev.crain.bjteprobe.spring.grammar.RouterEffect;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Add;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Nest;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Route;
import dev.crain.bjteprobe.spring.grammar.RouterGrammar;
import dev.crain.bjteprobe.spring.grammar.RouterState;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate;
import dev.crain.bjteprobe.spring.grammar.TraceGrammar;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.grammar.Traces;
import dev.crain.bjteprobe.spring.platform.SpringComponents;
import dev.crain.bjteprobe.spring.vocabulary.SpringWebFn;
import dev.crain.bjteprobe.spring.web.Handler.Kind;
import dev.crain.bjteprobe.spring.web.Handler.Stack;
import dev.crain.bjteprobe.spring.web.RequestPattern.Hole;
import dev.crain.bjteprobe.spring.web.RequestPattern.Part;
import dev.crain.bjteprobe.spring.web.RequestPattern.Text;
import java.lang.reflect.AccessFlag;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * The {@code handler} relation's functional rows: every route of every {@code RouterFunction} bean, as Spring's
 * {@code RouterFunctionMapping} maps them (MVC: the servlet stack's router function beans; WebFlux: the reactive
 * stack's). A row's evidence is the router trace step that made the route ({@code webMvcFn}, {@code webFluxFn}): its
 * {@code source} is that step's location, so {@code from handler h, trace s where s.location == h.source} joins them.
 *
 * <ul>
 *   <li><b>Routes.</b> The router function a bean method returns, read through its trace: a builder's routes (its
 *       method shortcuts, {@code route}, {@code add}, and those of the lambdas {@code nest} and {@code path} are given),
 *       and the static {@code route(..)}, {@code nest(..)}, {@code andRoute}, {@code and}, {@code andOther} and
 *       {@code andNest}. A nest's predicate prefixes its routes: its path before theirs, its HTTP methods and conditions
 *       with theirs. Filters, attributes and resources add no route.</li>
 *   <li><b>The handler.</b> A method reference's target ({@code OrderHandler#get}); a lambda's own method; a
 *       {@code HandlerFunction} object's {@code handle} method. {@code h.definedIn} is the method that declares
 *       the route, out of the lambdas it is written in.</li>
 *   <li><b>The request</b>, as Security sees it: the predicate's paths and HTTP methods, in the PathPattern dialect,
 *       whatever MVC's path matching is ({@code RequestPredicates.path} parses with
 *       {@code PathPatternParser.defaultInstance}, and {@code RouterFunctionMapping.afterPropertiesSet} re-parses with the
 *       mapping's parser, or a {@code new PathPatternParser()}, through {@code RouterFunctions.changeParser}: 5.3.31,
 *       6.0.0, 6.2.19, 7.1.0); the servlet path before each on MVC. A functional {@code GET} answers GET alone: no HEAD
 *       ({@code RequestPredicates}' method predicate compares the request's method, or a pre-flight's
 *       {@code Access-Control-Request-Method}, and nothing else; 5.3.31, 6.2.19, 7.1.0). {@code addPathPrefix} doesn't
 *       apply: neither stack's {@code RouterFunctionMapping} reads path prefixes (5.3.31, 6.2.19, 7.1.0), and
 *       {@code spring.webflux.base-path} is a context path, as for annotated handlers. A servlet route's request is
 *       {@link RequestPattern#mapped} where {@code routerFunctionsMatchable} says {@code RouterFunctionMapping} is a
 *       {@code MatchableHandlerMapping} and MVC matches with PathPattern ({@link #mapped}).</li>
 *   <li><b>What a predicate can't say.</b> {@code accept(..)} is {@code produces}, {@code contentType(..)}
 *       {@code consumes}, {@code param(..)} ({@code queryParam} on WebFlux) {@code params}, {@code headers(..)}
 *       {@code headers}, 7.0's {@code version(..)} {@code version}; none of them limits the request's method or path. A
 *       predicate whose value isn't read, a negated path or method, and two paths that must both match are read as
 *       what they may match at most, with a hole for the path past its literal start, so the request isn't
 *       {@code exact} and {@code covers} and {@code overlaps} answer UNKNOWN on its path rather than FALSE.</li>
 * </ul>
 *
 * <p>Where something a row depends on isn't known (the stack, the dialect, the servlet path) there is a row per reading,
 * as for annotated handlers. A router function value the trace can't read (a parameter, a field, a call the grammar
 * doesn't know) makes the relation partial, with a {@code ROUTER_UNREAD} warning. Read only when a query reads
 * {@code handler}; the bodies cover Framework 5.3 on.
 */
public final class FunctionalHandlers {
    /** Lambdas within lambdas past this many aren't walked out of: {@code h.definedIn} has no value. */
    private static final int MAX_LAMBDA_DEPTH = 16;

    /** Framework 5.3 on: WebMvc.fn and WebFlux.fn as {@link RouterGrammar} reads them. */
    static final FactStrategy FUNCTIONAL = FactStrategy.of("web.handler.functional",
            new Applicability(List.of(new Applicability.InRange(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast("5.3")))),
            List.of(Handlers.HANDLER), FunctionalHandlers::extract);

    private FunctionalHandlers() {
    }

    private static void extract(Extraction extraction) {
        CodeIndex index = extraction.scan().facet(CodeIndex.class).orElse(null);
        if (index == null) {
            return;
        }
        List<Fact<Stack>> stacks = Handlers.stacks(extraction);
        if (stacks.isEmpty()) {
            return;
        }
        Map<Stack, Reader> readers = new HashMap<>();
        List<Fact<List<Part>>> servletPaths = null;
        Boolean servletMapped = null;
        for (Fact<Bean> bean : extraction.rows(BeanFacts.BEAN)) {
            if (bean.truth() == Tri.FALSE) {
                continue;
            }
            TypeName type = PathPrefixes.objectType(bean.value(), extraction);
            for (Fact<Stack> stack : stacks) {
                TraceGrammar<RouterState, RouterEffect> grammar = stack.value() == Stack.SERVLET ? RouterGrammar.WEBMVC : RouterGrammar.WEBFLUX;
                SpringWebFn fn = RouterGrammar.vocabulary(grammar);
                if (!isRouter(type, fn, extraction) && !isRouter(bean.value().beanClass(), fn, extraction)) {
                    continue;
                }
                Reader reader = readers.computeIfAbsent(stack.value(), each -> new Reader(extraction, index, grammar, fn));
                List<ReadRoute> routes = reader.bean(bean.value());
                if (routes.isEmpty()) {
                    continue;
                }
                List<Fact<PathDialect>> dialects = stack.value() == Stack.SERVLET ? functional(PathMatching.mvcDialects(extraction))
                        : PathMatching.webfluxDialects(extraction);
                List<Fact<List<Part>>> paths;
                boolean mapped = false;
                if (stack.value() == Stack.SERVLET) {
                    servletPaths = servletPaths == null ? Handlers.servletPaths(extraction) : servletPaths;
                    paths = servletPaths;
                    servletMapped = servletMapped == null ? mapped(extraction) : servletMapped;
                    mapped = servletMapped;
                } else {
                    paths = List.of(Fact.of(List.of()));
                }
                Fact<Object> label = label(bean, stack);
                for (ReadRoute route : routes) {
                    Optional<Handled> handled = reader.handler(route.handler());
                    for (Fact<PathDialect> dialect : dialects) {
                        for (Fact<List<Part>> servletPath : paths) {
                            Handler row = row(bean.value(), stack.value(), route, handled, dialect.value(), servletPath.value(), index, mapped);
                            Fact<Handler> fact = label(label, dialect, servletPath).withValue(row)
                                    .because(new Evidence(route.row().text(), route.row().location()));
                            if (route.maybe()) {
                                fact = fact.withTruth(fact.truth().and(Tri.UNKNOWN)).because(new Evidence("if the bean returns this "
                                        + "router function, one of several the code may return", route.row().location()));
                            }
                            if (handled.isEmpty()) {
                                fact = fact.because(new Evidence("the handler " + route.handler().render() + " isn't read: the row names "
                                        + "HandlerFunction#handle", route.row().location()));
                            }
                            extraction.add(Handlers.HANDLER, fact);
                        }
                    }
                }
            }
        }
        readers.values().forEach(Reader::report);
    }

    /**
     * Whether a servlet route's request is mapped, as an annotated handler's is: {@code routerFunctionsMatchable} says
     * {@code RouterFunctionMapping} is a {@code MatchableHandlerMapping} ({@link RouterFacts}), so Security's
     * {@code MvcRequestMatcher} matches a request it maps with its pattern parser, and MVC's dialect is that parser's:
     * every {@code mvcPathMatching} reading is PathPattern's, which the mapping is given ({@link #functional}). Where
     * MVC matches with AntPathMatcher, the route's parser is a {@code new PathPatternParser()}, which no reading of the
     * matcher is, so it isn't marked.
     */
    private static boolean mapped(Extraction extraction) {
        List<Fact<PathDialect>> mvc = PathMatching.mvcDialects(extraction);
        return RouterFacts.matchable(extraction) && !mvc.isEmpty()
                && mvc.stream().filter(dialect -> dialect.truth() != Tri.FALSE).allMatch(dialect -> dialect.value().kind() == PathDialect.Kind.PATH_PATTERN);
    }

    /** As {@link Handlers}' labels: the parts' truth, completeness and assumptions, and the evidence of those that aren't TRUE. */
    private static Fact<Object> label(Fact<?>... parts) {
        Fact<Object> label = Fact.of(null);
        for (Fact<?> part : parts) {
            label = label.and(part.truth() == Tri.TRUE ? new Fact<>(null, part.truth(), part.completeness(), List.of(), part.assumptions()) : part);
        }
        return label;
    }

    /**
     * The dialect MVC's router functions read their paths in, for each of MVC's: always a PathPattern parser. With
     * PathPattern matching, MVC's own ({@code WebMvcConfigurationSupport.routerFunctionMapping} gives the
     * {@code RouterFunctionMapping} the configurer's parser); with Ant matching there is no parser to give, so a
     * {@code new PathPatternParser()}, whose trailing-slash default is what MVC's Ant matching has in the same Framework
     * version (on in 5.3, off in 6.x, gone in 7).
     */
    private static List<Fact<PathDialect>> functional(List<Fact<PathDialect>> mvc) {
        List<Fact<PathDialect>> out = new ArrayList<>();
        for (Fact<PathDialect> dialect : mvc) {
            PathDialect read = dialect.value();
            Fact<PathDialect> functional = read.kind() == PathDialect.Kind.PATH_PATTERN ? dialect
                    : dialect.withValue(PathDialect.PATH_PATTERN.withTrailingSlash(read.trailingSlash()));
            if (out.stream().noneMatch(each -> each.value().equals(functional.value()) && each.truth() == functional.truth())) {
                out.add(functional);
            }
        }
        return out;
    }

    /** Whether {@code type} is the stack's {@code RouterFunction}, or implements it. */
    private static boolean isRouter(TypeName type, SpringWebFn fn, Extraction extraction) {
        for (String name : extraction.scan().vocabulary().resolve(fn.routerFunction).names()) {
            if (type.binaryName().equals(name)) {
                return true;
            }
            CodeIndex index = extraction.scan().facet(CodeIndex.class).orElseThrow();
            if (index.hierarchy().isSubtype(type, TypeName.of(name)) == Tri.TRUE) {
                return true;
            }
        }
        return false;
    }

    // ---- The row ----

    /** A route's handler: the method Spring invokes, and the class that declares it. */
    record Handled(MethodRef method, TypeName type) {
    }

    private static Handler row(Bean bean, Stack stack, ReadRoute route, Optional<Handled> handled, PathDialect dialect, List<Part> servletPath,
            CodeIndex index, boolean mapped) {
        List<Alt> alternatives = Denotation.of(route.nests(), route.predicate(), route.row().location(), index);
        List<String> patterns = new ArrayList<>();
        List<RequestPattern> requests = new ArrayList<>();
        Set<String> methods = new TreeSet<>();
        boolean anyMethod = false;
        Set<String> consumes = new LinkedHashSet<>();
        Set<String> produces = new LinkedHashSet<>();
        Set<String> params = new LinkedHashSet<>();
        Set<String> headers = new LinkedHashSet<>();
        String version = "";
        for (Alt alt : alternatives) {
            List<Part> path = alt.pathOrAll();
            String text = MappingPaths.text(path);
            if (!patterns.contains(text)) {
                patterns.add(text);
            }
            RequestPattern request = RequestPattern.of(Handlers.join(servletPath, path), dialect);
            request = alt.methods().map(request::methods).orElse(request);
            // A predicate read only as an upper bound may narrow the methods too, as it does the path.
            requests.add(alt.inexact() ? request.inexactMethods(alt.why()) : request);
            if (alt.methods().isEmpty()) {
                anyMethod = true;
            } else {
                methods.addAll(alt.methods().get());
            }
            consumes.addAll(alt.consumes());
            produces.addAll(alt.produces());
            params.addAll(alt.params());
            headers.addAll(alt.headers());
            if (version.isEmpty() && alt.version() != null) {
                version = alt.version();
            }
        }
        MethodRef method = handled.map(Handled::method).orElseGet(() -> route.fallback());
        TypeName type = handled.map(Handled::type).orElse(method.owner());
        RequestPattern request = requests.isEmpty() ? RequestPattern.unknown("a predicate that matches no request", route.row().location())
                : RequestPattern.union(requests);
        if (mapped && !requests.isEmpty()) {
            request = request.asMapped();
        }
        return new Handler(Kind.FUNCTIONAL, bean, method, type, stack, patterns, anyMethod ? List.of() : List.copyOf(methods), request,
                List.copyOf(consumes), List.copyOf(produces), List.copyOf(params), List.copyOf(headers), version, route.row().method(),
                route.row().location(), route.definedIn());
    }

    // ---- Reading routes from the traces ----

    /**
     * A route as the trace shows it: the predicates of the nests around it, outermost first, its own predicate, its
     * handler value, the step that made it (as a {@code trace} row), and whether it is one of several router functions
     * the code may return ({@code maybe}). {@code fallback} names the stack's {@code HandlerFunction#handle} for a handler
     * that isn't read.
     */
    record ReadRoute(List<RoutePredicate> nests, RoutePredicate predicate, Val handler, TraceStep<RouterEffect> row, boolean maybe,
            MethodRef fallback, MethodRef definedIn) {
    }

    /** One stack's routes: its grammar's traces, indexed by where each step's call is. */
    private static final class Reader {
        private final Extraction extraction;
        private final CodeIndex index;
        private final TraceGrammar<RouterState, RouterEffect> grammar;
        private final SpringWebFn fn;
        private final List<Trace<RouterState, RouterEffect>> traces;
        private final Map<Site, List<Located>> bySite = new HashMap<>();
        private final Map<Trace<RouterState, RouterEffect>, List<TraceStep<RouterEffect>>> rows = new HashMap<>();
        private final Summaries summaries;
        /** The application methods being read for the router they return: one met again is a cycle. */
        private final Set<MethodRef> reading = new HashSet<>();
        private final Set<String> unread = new LinkedHashSet<>();
        private final List<Diagnostic> diagnostics = new ArrayList<>();
        private boolean partial;
        private MethodRef fallback;

        /** A step, in its trace. */
        private record Located(Trace<RouterState, RouterEffect> trace, Trace.Step<RouterState, RouterEffect> step) {
        }

        Reader(Extraction extraction, CodeIndex index, TraceGrammar<RouterState, RouterEffect> grammar, SpringWebFn fn) {
            this.extraction = extraction;
            this.index = index;
            this.grammar = grammar;
            this.fn = fn;
            this.traces = Traces.all(extraction, grammar);
            this.summaries = SpringFlow.summaries(extraction);
            for (Trace<RouterState, RouterEffect> trace : traces) {
                for (Trace.Step<RouterState, RouterEffect> step : trace.steps()) {
                    bySite.computeIfAbsent(step.site(), site -> new ArrayList<>()).add(new Located(trace, step));
                }
            }
        }

        /** The routes of a router function bean: those of the value its {@code @Bean} method returns. */
        List<ReadRoute> bean(Bean bean) {
            Optional<MethodRef> method = bean.factoryCode(index.hierarchy());
            if (method.isEmpty()) {
                unread("the router function bean " + bean.name() + " isn't made by a @Bean method", Location.NOWHERE);
                return List.of();
            }
            return method(method.get(), List.of(), false, null);
        }

        /** The routes of the router function {@code method} returns, with {@code nests} around them. */
        private List<ReadRoute> method(MethodRef method, List<RoutePredicate> nests, boolean maybe, Trace<RouterState, RouterEffect> near) {
            if (!reading.add(method)) {
                return List.of();
            }
            try {
                Optional<Val> returned = summaries.analyze(method).flatMap(flow -> flow.returned());
                if (returned.isEmpty()) {
                    unread(CodeTypesText.render(method) + " returns no router function the code shows", location(method));
                    return List.of();
                }
                Trace<RouterState, RouterEffect> own = traces.stream().filter(trace -> trace.method().equals(method)).findFirst().orElse(near);
                return value(returned.get(), nests, maybe, own, location(method));
            } finally {
                reading.remove(method);
            }
        }

        /** The routes of a router function value: the step that made it, or the method that returns it. */
        private List<ReadRoute> value(Val value, List<RoutePredicate> nests, boolean maybe, Trace<RouterState, RouterEffect> near, Location where) {
            switch (value) {
                case Val.OneOf oneOf -> {
                    List<ReadRoute> all = new ArrayList<>();
                    oneOf.options().forEach(option -> all.addAll(value(option, nests, true, near, where)));
                    return all;
                }
                case Val.Call call -> {
                    Optional<Located> made = step(call.site(), call.method().name(), near);
                    if (made.isPresent()) {
                        return at(made.get().trace(), made.get().step(), nests, maybe);
                    }
                    Optional<MethodInfo> target = index.hierarchy().resolve(call.method().owner(), call.method().key());
                    if (target.isPresent() && target.get().hasCode() && index.origin(target.get().ref().owner()) == Origin.APPLICATION) {
                        return method(target.get().ref(), nests, maybe, near);
                    }
                }
                default -> {
                    // A value cut or merged by dataflow keeps the calls it came from: the router is the last of them the trace made.
                    Optional<Located> latest = Optional.empty();
                    for (Source source : value.sources()) {
                        if (source instanceof Source.Result result) {
                            Optional<Located> made = step(result.site(), result.method().name(), near);
                            if (made.isPresent() && (latest.isEmpty() || later(made.get(), latest.get()))) {
                                latest = made;
                            }
                        }
                    }
                    if (latest.isPresent() && !(value instanceof Val.Param) && !(value instanceof Val.Field) && !(value instanceof Val.Static)) {
                        return at(latest.get().trace(), latest.get().step(), nests, maybe);
                    }
                }
            }
            unread("the router function " + value.render() + " isn't read", where);
            return List.of();
        }

        private static boolean later(Located a, Located b) {
            return a.trace() == b.trace() ? a.step().index() > b.step().index() : a.step().site().compareTo(b.step().site()) > 0;
        }

        /** The step made at {@code site} by a call of {@code name}: in {@code near}'s trace when it has one there. */
        private Optional<Located> step(Site site, String name, Trace<RouterState, RouterEffect> near) {
            List<Located> found = bySite.getOrDefault(site, List.of()).stream().filter(each -> each.step().method().equals(name)).toList();
            return found.stream().filter(each -> each.trace() == near).findFirst().or(() -> found.stream().findFirst());
        }

        /** The routes of the router function {@code step}'s call made (or, for a builder, will build). */
        private List<ReadRoute> at(Trace<RouterState, RouterEffect> trace, Trace.Step<RouterState, RouterEffect> step, List<RoutePredicate> nests,
                boolean maybe) {
            List<ReadRoute> all = new ArrayList<>();
            if (step.states().contains(RouterState.BUILDER) && step.effect().isEmpty() && step.outcome() == Trace.Outcome.ROOT) {
                return builder(trace, step.index(), nests, maybe);
            }
            if (step.receiver() != Trace.Step.NO_RECEIVER && !(step.effect().orElse(null) instanceof RouterEffect.Build)) {
                all.addAll(at(trace, trace.steps().get(step.receiver()), nests, maybe));
            }
            switch (step.effect().orElse(null)) {
                case Route route -> all.add(route(trace, step, nests, route, maybe));
                case Nest nest -> all.addAll(value(nest.body(), with(nests, nest.predicate()), maybe, trace, TraceStep.location(step.site())));
                case Add add -> all.addAll(value(add.router(), nests, maybe, trace, TraceStep.location(step.site())));
                case RouterEffect.Build build -> all.addAll(builder(trace, step.root(), nests, maybe));
                case null -> {
                    if (step.outcome() == Trace.Outcome.ROOT) {
                        unread("the router function " + step.renderArgs() + " the code is given isn't read", TraceStep.location(step.site()));
                    }
                }
                default -> {
                }
            }
            return all;
        }

        /**
         * A builder's routes: every step of its chain ({@code root}) that adds one, wherever it is (in a {@code nest} or
         * {@code path} lambda the builder is given, a helper it is passed to), each with the predicates of the
         * {@code Consumer} nests around it; a {@code Supplier} nest's are the router its lambda returns. A call made on
         * the built router ({@code build().andRoute(..)}) shares the chain but isn't the builder's: it adds its routes to
         * the value it returns, which {@link #at} reads.
         */
        private List<ReadRoute> builder(Trace<RouterState, RouterEffect> trace, int root, List<RoutePredicate> nests, boolean maybe) {
            List<ReadRoute> all = new ArrayList<>();
            for (Trace.Step<RouterState, RouterEffect> step : trace.steps()) {
                if (step.root() != root || step.effect().isEmpty() || !step.states().contains(RouterState.BUILDER)) {
                    continue;
                }
                List<RoutePredicate> around = new ArrayList<>(nests);
                around.addAll(enclosing(trace, step));
                switch (step.effect().get()) {
                    case Route route -> all.add(route(trace, step, around, route, maybe));
                    case Add add -> all.addAll(value(add.router(), around, maybe, trace, TraceStep.location(step.site())));
                    case Nest nest when nest.body() instanceof Val.Fn lambda && !consumer(lambda) -> {
                        Optional<Val> returned = summaries.analyze(lambda.impl()).flatMap(flow -> flow.returned());
                        if (returned.isPresent()) {
                            all.addAll(value(returned.get(), with(around, nest.predicate()), maybe, trace, TraceStep.location(step.site())));
                        } else {
                            unread("the router function " + lambda.render() + " returns isn't read", TraceStep.location(step.site()));
                        }
                    }
                    case Nest nest when !(nest.body() instanceof Val.Fn) ->
                            unread("the nested routes " + nest.body().render() + " aren't read", TraceStep.location(step.site()));
                    default -> {
                    }
                }
            }
            return all;
        }

        /**
         * The predicates of the {@code Consumer} nests of {@code step}'s chain that {@code step} is inside, outermost
         * first: a nest's lambda is traced right after it, one level deeper, in the lambda's own method (a helper it calls
         * deeper still), and ends at the first step back at the nest's depth.
         */
        private static List<RoutePredicate> enclosing(Trace<RouterState, RouterEffect> trace, Trace.Step<RouterState, RouterEffect> step) {
            List<RoutePredicate> around = new ArrayList<>();
            for (Trace.Step<RouterState, RouterEffect> nest : trace.steps().subList(0, step.index())) {
                if (nest.root() == step.root() && nest.effect().orElse(null) instanceof Nest read && read.body() instanceof Val.Fn lambda
                        && consumer(lambda) && inside(trace, nest, step, lambda.impl())) {
                    around.add(read.predicate());
                }
            }
            return around;
        }

        private static boolean inside(Trace<RouterState, RouterEffect> trace, Trace.Step<RouterState, RouterEffect> nest,
                Trace.Step<RouterState, RouterEffect> step, MethodRef lambda) {
            for (int at = nest.index() + 1; at <= step.index(); at++) {
                Trace.Step<RouterState, RouterEffect> between = trace.steps().get(at);
                if (between.depth() <= nest.depth() || between.depth() == nest.depth() + 1 && !between.site().method().equals(lambda)) {
                    return false;
                }
            }
            return true;
        }

        /** A {@code Consumer<Builder>} nest (its lambda is given the builder), not a {@code Supplier<RouterFunction>}: by the interface's method. */
        private static boolean consumer(Val.Fn lambda) {
            return lambda.method().equals("accept");
        }

        private static List<RoutePredicate> with(List<RoutePredicate> nests, RoutePredicate more) {
            List<RoutePredicate> all = new ArrayList<>(nests);
            all.add(more);
            return List.copyOf(all);
        }

        private ReadRoute route(Trace<RouterState, RouterEffect> trace, Trace.Step<RouterState, RouterEffect> step, List<RoutePredicate> nests,
                Route route, boolean maybe) {
            TraceStep<RouterEffect> row = rows.computeIfAbsent(trace, each -> TraceStep.rows(extraction.scan(), grammar, each)).get(step.index());
            if (trace.partialChains().containsKey(step.root())) {
                partial = true;
            }
            return new ReadRoute(List.copyOf(nests), route.predicate(), route.handler(), row, maybe, fallback(), definedIn(step.site().method()));
        }

        /**
         * The method whose code declares a route ({@code h.definedIn}): the method the route's call is in, out of any
         * lambda it is written in, each lambda's body to the method that makes it ({@code m.enclosing}). Null where a
         * lambda's writer isn't one known method.
         */
        private MethodRef definedIn(MethodRef method) {
            MethodRef at = method;
            for (int hop = 0; hop < MAX_LAMBDA_DEPTH; hop++) {
                dev.crain.bjteprobe.query.schema.Rows<MethodRef> writers = dev.crain.bjteprobe.codequery.CodeTypes.ENCLOSING.rows(at, extraction);
                List<MethodRef> known = writers.facts().stream().filter(fact -> fact.truth() != Tri.FALSE).map(Fact::value).distinct().toList();
                if (known.isEmpty()) {
                    // A lambda's body whose writer wasn't found (none, or none read) has no value, never the lambda itself.
                    MethodRef found = at;
                    boolean synthetic = index.type(found.owner()).flatMap(type -> type.method(found.key())).map(MethodInfo::isSynthetic).orElse(true);
                    return writers.diagnostics().isEmpty() && !synthetic ? found : null;
                }
                if (known.size() > 1) {
                    return null;
                }
                at = known.getFirst();
            }
            return null;
        }

        /**
         * The method a route's handler runs, and its class: a method reference's target; a lambda's own method (such as
         * {@code RouterConfig#lambda$orderRoutes$2}, whose calls are the handler's; the method that wrote it,
         * {@code RouterConfig#orderRoutes}, is {@code h.definedIn}); a {@code HandlerFunction} object's {@code handle}
         * method. Empty when the value shows none (a parameter, a field).
         */
        Optional<Handled> handler(Val handler) {
            if (handler instanceof Val.Fn function) {
                return Optional.of(new Handled(function.impl(), function.impl().owner()));
            }
            if (handler instanceof Val.Obj object) {
                for (TypeName at = object.type(); at != null && !at.equals(TypeName.OBJECT); ) {
                    Optional<dev.crain.bjteprobe.code.TypeInfo> info = index.type(at);
                    if (info.isEmpty()) {
                        break;
                    }
                    for (MethodInfo method : info.get().methods("handle")) {
                        if (!method.is(AccessFlag.BRIDGE) && !method.isSynthetic() && method.ref().key().descriptor().startsWith("(L")) {
                            return Optional.of(new Handled(method.ref(), object.type()));
                        }
                    }
                    at = info.get().superclass().orElse(null);
                }
            }
            return Optional.empty();
        }

        /** The stack's {@code HandlerFunction#handle}, for a route whose handler isn't read. */
        private MethodRef fallback() {
            if (fallback == null) {
                for (String name : extraction.scan().vocabulary().resolve(fn.handlerFunction).names()) {
                    Optional<MethodInfo> handle = index.type(TypeName.of(name)).flatMap(info -> info.methods("handle").stream().findFirst());
                    if (handle.isPresent()) {
                        fallback = handle.get().ref();
                        break;
                    }
                }
            }
            return fallback;
        }

        private void unread(String why, Location where) {
            if (unread.add(why)) {
                diagnostics.add(Diagnostic.warning("ROUTER_UNREAD", grammar.name() + ": " + why + ", so its routes may be missing", where));
                partial = true;
            }
        }

        /** The diagnostics, and partiality, of what was read. */
        void report() {
            diagnostics.forEach(extraction::diagnose);
            if (partial) {
                extraction.partial();
            }
        }

        private Location location(MethodRef method) {
            return Location.member(method.owner().binaryName(), method.key().render());
        }
    }

    /** {@code fixture.routers.RouterConfig#orderRoutes(..)}, for evidence. */
    private static final class CodeTypesText {
        static String render(MethodRef method) {
            return Handlers.render(method);
        }
    }

    // ---- What a predicate denotes ----

    /**
     * One way a route's predicate matches: its HTTP methods (empty: any), its path (empty: any), and the conditions it
     * adds that the request's method and path don't show. {@code inexact} when it may match fewer requests than its
     * methods and path say: its path then ends in a hole past its literal start.
     */
    record Alt(Optional<Set<String>> methods, Optional<List<Part>> path, boolean inexact, String why, List<String> consumes,
            List<String> produces, List<String> params, List<String> headers, String version) {
        static final Alt ANY = new Alt(Optional.empty(), Optional.empty(), false, "", List.of(), List.of(), List.of(), List.of(), null);

        Alt {
            consumes = List.copyOf(consumes);
            produces = List.copyOf(produces);
            params = List.copyOf(params);
            headers = List.copyOf(headers);
        }

        /** Its path, {@code /**} for any; inexact, its literal start and then a hole. */
        List<Part> pathOrAll() {
            List<Part> parts = path.orElse(List.of(new Text("/**")));
            return inexact ? Denotation.bounded(parts, why) : parts;
        }

        Alt inexact(String reason) {
            return new Alt(methods, path, true, why.isEmpty() ? reason : why, consumes, produces, params, headers, version);
        }
    }

    /** What a predicate tree denotes, as {@link Alt}ernatives. */
    static final class Denotation {
        private final Location where;
        private final CodeIndex index;

        private Denotation(Location where, CodeIndex index) {
            this.where = where;
            this.index = index;
        }

        /** A route's alternatives under its nests: each nest's path before the route's, the methods and conditions of both. */
        static List<Alt> of(List<RoutePredicate> nests, RoutePredicate predicate, Location where, CodeIndex index) {
            Denotation read = new Denotation(where, index);
            List<Alt> alternatives = read.eval(predicate);
            for (int at = nests.size() - 1; at >= 0; at--) {
                List<Alt> outer = read.eval(nests.get(at));
                List<Alt> nested = new ArrayList<>();
                for (Alt prefix : outer) {
                    for (Alt inner : alternatives) {
                        read.nest(prefix, inner).ifPresent(nested::add);
                    }
                }
                alternatives = nested;
            }
            return alternatives;
        }

        List<Alt> eval(RoutePredicate predicate) {
            return switch (predicate) {
                case RoutePredicate.All all -> List.of(Alt.ANY);
                case RoutePredicate.Path path -> List.of(withPath(Alt.ANY, parts(path.pattern())));
                case RoutePredicate.Verb verb -> {
                    Alt alt = new Alt(Optional.of(Set.of(verb.method())), Optional.empty(), false, "", List.of(), List.of(), List.of(), List.of(), null);
                    yield List.of(verb.pattern().map(pattern -> withPath(alt, parts(pattern))).orElse(alt));
                }
                case RoutePredicate.Methods many -> {
                    Set<String> names = new TreeSet<>();
                    for (Val value : many.methods()) {
                        String name = constant(value);
                        if (name == null) {
                            yield List.of(Alt.ANY.inexact("the HTTP method " + value.render()));
                        }
                        names.add(name.toUpperCase(Locale.ROOT));
                    }
                    yield List.of(new Alt(Optional.of(names), Optional.empty(), false, "", List.of(), List.of(), List.of(), List.of(), null));
                }
                case RoutePredicate.Accept accept -> List.of(extras(List.of(), media(accept.types()), List.of(), List.of(), null));
                case RoutePredicate.ContentType type -> List.of(extras(media(type.types()), List.of(), List.of(), List.of(), null));
                case RoutePredicate.Param param -> {
                    String name = text(param.name());
                    String value = text(param.test());
                    String shown = name == null ? param.name().render() : value == null ? name : name + "=" + value;
                    yield List.of(extras(List.of(), List.of(), List.of(shown), List.of(), null));
                }
                case RoutePredicate.Headers headers -> List.of(extras(List.of(), List.of(), List.of(), List.of(headers.render()), null));
                case RoutePredicate.Version version -> {
                    String text = text(version.version());
                    yield List.of(extras(List.of(), List.of(), List.of(), List.of(), text != null ? text : version.version().render()));
                }
                case RoutePredicate.PathExtension extension -> List.of(Alt.ANY.inexact(extension.render()));
                case RoutePredicate.Unread unread -> List.of(Alt.ANY.inexact(unread.render()));
                case RoutePredicate.Or or -> {
                    List<Alt> all = new ArrayList<>(eval(or.left()));
                    all.addAll(eval(or.right()));
                    yield all;
                }
                case RoutePredicate.And and -> {
                    List<Alt> all = new ArrayList<>();
                    for (Alt left : eval(and.left())) {
                        for (Alt right : eval(and.right())) {
                            both(left, right).ifPresent(all::add);
                        }
                    }
                    yield all;
                }
                case RoutePredicate.Not not -> List.of(negate(not));
            };
        }

        /**
         * A negated predicate: every request but those it matches. Where every way it matches also asks for a condition
         * the request's method and path don't show ({@code accept(..).negate()}), any method and path may meet it: exactly
         * any. Otherwise (a path or a method negated) at most any, inexact.
         */
        private Alt negate(RoutePredicate.Not not) {
            List<Alt> negated = eval(not.predicate());
            boolean conditional = !negated.isEmpty() && negated.stream().allMatch(alt -> !alt.inexact() && (!alt.consumes().isEmpty()
                    || !alt.produces().isEmpty() || !alt.params().isEmpty() || !alt.headers().isEmpty() || alt.version() != null));
            return conditional ? Alt.ANY : Alt.ANY.inexact(not.render());
        }

        /** Both alternatives at once ({@code and}): the methods both take, one path within the other's; empty when no method is in both. */
        private Optional<Alt> both(Alt a, Alt b) {
            Optional<Set<String>> methods = a.methods();
            if (a.methods().isPresent() && b.methods().isPresent()) {
                Set<String> common = new TreeSet<>(a.methods().get());
                common.retainAll(b.methods().get());
                if (common.isEmpty()) {
                    return Optional.empty();
                }
                methods = Optional.of(common);
            } else if (b.methods().isPresent()) {
                methods = b.methods();
            }
            Optional<List<Part>> path = a.path().isPresent() ? a.path() : b.path();
            boolean inexact = a.inexact() || b.inexact();
            String why = !a.why().isEmpty() ? a.why() : b.why();
            if (a.path().isPresent() && b.path().isPresent() && !a.path().equals(b.path())) {
                inexact = true;
                why = why.isEmpty() ? "both " + MappingPaths.text(a.path().get()) + " and " + MappingPaths.text(b.path().get()) : why;
            }
            return Optional.of(new Alt(methods, path, inexact, why, concat(a.consumes(), b.consumes()), concat(a.produces(), b.produces()),
                    concat(a.params(), b.params()), concat(a.headers(), b.headers()), a.version() != null ? a.version() : b.version()));
        }

        /** {@code inner} nested in {@code prefix}: the prefix's path before the inner one's, both's methods and conditions. */
        Optional<Alt> nest(Alt prefix, Alt inner) {
            Alt prefixOnly = new Alt(prefix.methods(), Optional.empty(), prefix.inexact(), prefix.why(), prefix.consumes(), prefix.produces(),
                    prefix.params(), prefix.headers(), prefix.version());
            Optional<Alt> combined = both(prefixOnly, new Alt(inner.methods(), Optional.empty(), inner.inexact(), inner.why(), inner.consumes(),
                    inner.produces(), inner.params(), inner.headers(), inner.version()));
            if (combined.isEmpty()) {
                return Optional.empty();
            }
            Optional<List<Part>> path;
            if (prefix.path().isEmpty()) {
                path = inner.path();
            } else if (inner.path().isPresent() && inner.path().get().equals(List.of(new Text("")))) {
                // An empty pattern matches what the nest's path leaves: nothing more.
                path = prefix.path();
            } else if (inner.path().isEmpty()) {
                path = Optional.of(Handlers.join(prefix.path().get(), List.of(new Text("/**"))));
            } else {
                path = Optional.of(Handlers.join(prefix.path().get(), inner.path().get()));
            }
            Alt alt = combined.get();
            return Optional.of(new Alt(alt.methods(), path, alt.inexact(), alt.why(), alt.consumes(), alt.produces(), alt.params(), alt.headers(),
                    alt.version()));
        }

        /**
         * {@code parts} as an upper bound that isn't exact: its text up to the first segment that isn't literal, then a
         * hole that may hold anything, so {@code covers} and {@code overlaps} answer UNKNOWN where the rest decides.
         */
        static List<Part> bounded(List<Part> parts, String why) {
            String text = MappingPaths.textual(parts) ? MappingPaths.text(parts) : "";
            StringBuilder literal = new StringBuilder();
            String[] segments = text.split("/", -1);
            for (int at = text.startsWith("/") ? 1 : 0; at < segments.length; at++) {
                String segment = segments[at];
                if (segment.isEmpty() || segment.contains("*") || segment.contains("{") || segment.contains("?")) {
                    break;
                }
                literal.append('/').append(segment);
            }
            List<Part> out = new ArrayList<>();
            out.add(new Text(literal + "/"));
            out.add(Hole.of(why, Location.NOWHERE));
            return out;
        }

        private static Alt withPath(Alt alt, List<Part> path) {
            return new Alt(alt.methods(), Optional.of(path), alt.inexact(), alt.why(), alt.consumes(), alt.produces(), alt.params(), alt.headers(),
                    alt.version());
        }

        private static Alt extras(List<String> consumes, List<String> produces, List<String> params, List<String> headers, String version) {
            return new Alt(Optional.empty(), Optional.empty(), false, "", consumes, produces, params, headers, version);
        }

        /**
         * A path pattern as {@code PathPatternParser.initFullPathPattern} reads it: a leading slash added to one without.
         * Not placeholder-resolved: {@code RequestPredicates.path} parses the text as it is, so {@code ${..}} is text. A part
         * the code doesn't fix is a hole.
         */
        private List<Part> parts(Val pattern) {
            List<Part> parts = new ArrayList<>();
            switch (pattern) {
                case Val.Const constant when constant.value() instanceof String text -> parts.add(new Text(text));
                case Val.Concat concat -> {
                    for (Val.Concat.Part part : concat.parts()) {
                        switch (part) {
                            case Val.Concat.Text text -> parts.add(new Text(text.text()));
                            case Val.Concat.Value inner -> parts.addAll(parts(inner.value()));
                        }
                    }
                }
                default -> parts.add(new Hole(pattern.render(), where, Optional.of(pattern)));
            }
            if (parts.getFirst() instanceof Text first && !first.text().isEmpty() && !first.text().startsWith("/")) {
                parts.set(0, new Text("/" + first.text()));
            }
            return parts;
        }

        /** Media types as text: a {@code MediaType} constant by its {@code _VALUE} twin's value in the scanned class, a parsed string as written. */
        private List<String> media(List<Val> types) {
            List<String> out = new ArrayList<>();
            for (Val type : types) {
                String text = switch (type) {
                    case Val.Static field when index != null -> index.type(field.field().owner()).flatMap(info -> info.field(field.field().name() + "_VALUE"))
                            .flatMap(FieldInfo::constantValue).map(String::valueOf).orElse(field.render());
                    case Val.Call call when call.args().size() == 1 && text(call.args().getFirst()) != null -> text(call.args().getFirst());
                    default -> type.render();
                };
                out.add(text);
            }
            return out;
        }

        private static String text(Val value) {
            return value instanceof Val.Const constant && constant.value() instanceof String text ? text : null;
        }

        /** A constant's name: {@code HttpMethod.GET}, a static field of its own class's type. */
        private static String constant(Val value) {
            return value instanceof Val.Static read && read.field().type() instanceof dev.crain.bjteprobe.code.JvmType.Reference type
                    && type.name().equals(read.field().owner()) ? read.field().name() : null;
        }

        private static List<String> concat(List<String> a, List<String> b) {
            Set<String> all = new LinkedHashSet<>(a);
            all.addAll(b);
            return List.copyOf(all);
        }
    }
}
