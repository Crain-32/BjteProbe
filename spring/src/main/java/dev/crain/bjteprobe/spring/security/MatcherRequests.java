package dev.crain.bjteprobe.spring.security;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.LiveCode;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Candidate;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.dataflow.grammar.Call;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.FactAccess;
import dev.crain.bjteprobe.spring.environment.ConfigFacts;
import dev.crain.bjteprobe.spring.environment.Property;
import dev.crain.bjteprobe.spring.environment.PropertyKey;
import dev.crain.bjteprobe.spring.grammar.GrammarFacts;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect;
import dev.crain.bjteprobe.spring.grammar.SecurityState;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherEffect;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.spring.security.MvcMatcherFallbacks.Fallback;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.Basis;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.RequestMatcherDefault;
import dev.crain.bjteprobe.spring.vocabulary.JakartaEe;
import dev.crain.bjteprobe.spring.vocabulary.SpringBoot;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurity;
import dev.crain.bjteprobe.spring.vocabulary.SpringSecurityReactive;
import dev.crain.bjteprobe.spring.web.PathDialect;
import dev.crain.bjteprobe.spring.web.PathMatching;
import dev.crain.bjteprobe.spring.web.RequestPattern;
import dev.crain.bjteprobe.spring.web.RequestPattern.DispatcherType;
import dev.crain.bjteprobe.spring.web.RequestPattern.Hole;
import dev.crain.bjteprobe.spring.web.RequestPattern.Part;
import dev.crain.bjteprobe.spring.web.RequestPattern.Text;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The request a web-security matcher step denotes: {@code request}, a {@link RequestPattern} on the {@code Match},
 * {@code SecurityMatcher}, {@code Ignore} and {@code AnyRequest} steps of both stacks ({@code anyExchange()} is an
 * {@code AnyRequest}, {@code pathMatchers(..)} a {@code Match}). An attribute the security area gives the
 * {@link WebSecurityEffect} family, so a union of {@code httpSecurity} and {@code serverHttpSecurity} reads it bare:
 * {@code s.request}, and in Java {@code s.get(MatcherRequests.REQUEST)}. It lives here, not beside the family's other
 * attributes, because which matcher {@code requestMatchers(String...)} builds is this area's version fact
 * ({@code requestMatcherDefault}), and the shared grammar package uses no area.
 *
 * <p><b>Computed when read</b>, not as the trace is made: a lookup attribute, from the step's effect and the version
 * facts, memoised per step and scan. Tracing does nothing more for it.
 *
 * <p><b>The dialect</b> comes from the matcher kind and the version-fact relations (docs/spring-versions.md), never
 * from a version check here:
 * <ul>
 *   <li>{@code ANT}: {@code antPathMatching}'s dialect ({@code AntPathMatcher} at this spring-core);</li>
 *   <li>{@code MVC}: {@code mvcPathMatching}'s, the MVC mapping's as configured, with the servlet path before the
 *       patterns: a {@code servletPath(..)} modifier's argument, else {@code spring.mvc.servlet.path} from the config
 *       files ({@code MvcRequestMatcher} matches within the DispatcherServlet's mapping). Where the version falls back
 *       ({@code mvcMatcherFallback}: 5.7 to 6.5), a request no handler maps is matched with {@code AntPathMatcher}: the
 *       pattern has that as its unmapped reading ({@link RequestPattern#unmapped}), which holds against anything but a
 *       handler's request;</li>
 *   <li>{@code REQUEST}: as {@code requestMatcherDefault}'s {@code kind} says (below);</li>
 *   <li>{@code REGEX}: the regex dialect: the path, and the query string after a {@code ?} (spring.web reads which
 *       regexes accept any query, {@code PathExpr.acceptsAnyQuery});</li>
 *   <li>{@code PATH_PATTERN}: servlet {@code PathPatternRequestMatcher}s read their builder: {@code withDefaults()} and
 *       {@code pathPattern(..)} the PathPattern dialect ({@code PathPatternParser.defaultInstance}: the class is in
 *       Security 6.5 on, so Framework 6.2 on, with no trailing-slash match); {@code basePath(..)} prefixes the patterns;
 *       a builder the trace can't see (a bean, a parameter) has a hole for its base path and a reading for each parser
 *       option an application may set (trailing slash, case). Reactive ones read {@code webfluxPathMatching}'s dialect
 *       ({@code defaultInstance} has WebFlux's defaults), and match the path within the application;</li>
 *   <li>{@code DISPATCHER_TYPE}: every path, on those dispatches only;</li>
 *   <li>{@code CUSTOM} and {@code UNDETERMINED}: unknown, a hole (every request, as an upper bound).</li>
 * </ul>
 * Matcher objects ({@code requestMatchers(RequestMatcher...)}, {@code securityMatcher(matcher)}, reactive
 * {@code matchers(..)}) are each read for what they were built as and with, so matchers of different kinds are each in
 * their own dialect, a union. HTTP methods come from {@code httpMethod} (none: any method; one the code doesn't fix makes
 * the whole denotation unknown), and a pattern the code doesn't fix, or a part of one, is a hole.
 *
 * <p><b>{@code requestMatcherDefault}</b>: {@code MVC}, {@code ANT} and {@code PATH_PATTERN} as named
 * ({@code PATH_PATTERN} declared by a {@code PathPatternRequestMatcher.Builder} bean is an untraced builder);
 * {@code MVC_OR_ANT} reads a request to the DispatcherServlet as MVC and any other as Ant, per request: the MVC reading
 * with the Ant one as an unmapped reading, so against anything but a handler's request a relation is FALSE (or, for
 * {@code overlaps}, TRUE) only on one request that settles it under whichever reading applies to it (not where each
 * reading says so on a different request, which wouldn't be sound); {@code STARTUP_ERROR} is no matcher at all, so
 * {@code request} has no value (the application doesn't start); {@code UNDETERMINED}, and no row, are unknown. Several
 * rows are each a reading.
 *
 * <p><b>Modifiers and calls read past</b> ({@link TraceStep#followers}): 5.x's {@code servletPath(..)} after
 * {@code mvcMatchers(..)} is a {@code ServletPath} step, whose argument prefixes the patterns. A rule (or any step
 * after the matcher) that the grammar resolved past unrecognised calls made on the matcher's result may have been
 * changed by them: the patterns then get a hole before them, and a regex, which a prefix can't change, is unknown.
 */
public final class MatcherRequests {
    /** Every request: {@code anyRequest()}, {@code anyExchange()}. Any method, any dispatch. */
    private static final RequestPattern EVERY = RequestPattern.of("/**", PathDialect.PATH_PATTERN);
    /** Readings past this many are read as unknown, as {@link RequestPattern#union} does. */
    private static final int MAX_READINGS = 8;
    /** What a parser the trace can't see may be: each option an application can set on a PathPatternParser. */
    private static final List<PathDialect> ANY_PATH_PATTERN_PARSER = List.of(PathDialect.PATH_PATTERN, PathDialect.PATH_PATTERN.withTrailingSlash(true),
            PathDialect.PATH_PATTERN.withCaseSensitive(false), PathDialect.PATH_PATTERN.withTrailingSlash(true).withCaseSensitive(false));

    /**
     * The requests a matcher step matches: {@code Match}, {@code SecurityMatcher}, {@code Ignore} (servlet) and
     * {@code AnyRequest}, on both stacks. No value on other steps, and where Security builds no matcher
     * ({@code requestMatcherDefault} says {@code STARTUP_ERROR}).
     */
    public static final Attr<TraceStep<? extends WebSecurityEffect>, RequestPattern> REQUEST = WebSecurityEffect.family().lookup("request",
            RequestPattern.TYPE, MatcherRequests::request);

    private MatcherRequests() {
    }

    /**
     * The attributes the security area gives the web-security family. Reading them declares them: the schema does, before
     * it registers the family, so a query sees them from the start.
     */
    public static List<Attr<?, ?>> attributes() {
        return List.of(REQUEST);
    }

    // ---- The attribute ----

    private static RequestPattern request(TraceStep<? extends WebSecurityEffect> step, FactAccess facts) {
        WebSecurityEffect effect = step.effect().orElse(null);
        if (!(effect instanceof MatcherEffect) && !anyRequest(effect)) {
            return null;
        }
        Inputs inputs = Inputs.of(facts);
        if (step.kind().equals("SecurityMatcher")) {
            // The chain's memo first: its steps are found by walking every trace row, once per chain, not once per
            // read. Where they don't read as one, each step reads its own.
            Chain chain = facts.memo(new ChainKey(inputs, step.grammar(), step.method().render(), step.root()), () -> {
                List<TraceStep<? extends WebSecurityEffect>> steps = securityMatchers(step, facts);
                return readsAsOne(steps) ? new Chain(true, chain(step, steps, each -> own(each, inputs, facts))) : new Chain(false, null);
            });
            return chain.asOne() ? chain.value() : own(step, inputs, facts);
        }
        if (step.kind().equals("Ignore")) {
            // One value for every Ignore step of the grammar, under the statement's assumptions.
            List<Assumption> assumptions = List.copyOf(facts.assumptions());
            // And under ignoreDeadCode, read here, outside the memo, so the statement says it read it; with the code
            // its entry points reach, which depends on the domains in scope (LiveCode's contributors).
            LiveCode live = WebCustomizers.live(facts);
            return facts.memo(new IgnoreKey(inputs, step.grammar(), assumptions, live),
                    () -> Optional.ofNullable(ignored(step, facts, inputs, assumptions, live))).orElse(null);
        }
        return own(step, inputs, facts);
    }

    // ---- ignoring() ----

    /**
     * What {@code WebSecurity.ignoring()} takes, as one {@link RequestPattern}: the union of every {@code Ignore} step of
     * the grammar, whatever {@code WebSecurityCustomizer} (trace root) it is in. There is one {@code WebSecurity}; each
     * matcher {@code ignoring()} is given becomes a filter chain of its own, with no filters, ahead of every other
     * ({@code WebSecurity.performBuild}), so a request any of them matches skips the chains. So
     * {@code exists i … covers(i.request, r)} asks whether the ignores together take every request of {@code r}, as
     * {@link #chain} does for a chain's {@code securityMatcher}s. No value where one that may run has none (Security
     * builds none).
     *
     * <p>Each step's customizer is read under the statement's assumptions, as {@code enabled(b)} reads its bean
     * ({@link WebCustomizers#runs}):
     * <ul>
     * <li>one that surely runs (no condition, or {@code enabled} TRUE) is sure: its ignores are in both readings;</li>
     * <li>one that surely doesn't ({@code enabled} FALSE) contributes nothing, in either reading;</li>
     * <li>one that may run ({@code enabled} UNKNOWN) is in the upper reading only.</li>
     * </ul>
     * So the value is one of two readings where some customizer may run: the sure ones' ignores ({@code nothing} where
     * there are none), and every ignore that may run. {@code covers} is TRUE only on the first and FALSE only on the
     * second. Every step of the grammar reads the same value, so a raw {@code covers(i.request, r)}, with no
     * {@code enabled(b)}, reads what {@code ignoring()} takes under the statement's assumptions: for a lone
     * {@code @Profile("dev")} customizer, UNKNOWN, TRUE under {@code profiles("dev")} and FALSE under
     * {@code profiles("prod")}; and two {@code @Profile("dev")} customizers that only together take {@code r} do so
     * under {@code profiles("dev")}. So {@code security-endpoints.query}'s {@code ignoredAll}/{@code ignoredSome} are this
     * raw read: an added {@code enabled(b)} would be redundant, and gives a wrong FALSE where a customizer bean's object
     * can't be read.
     *
     * <p>Code no customizer bean is known to run ({@code m.customizerBean} complete with no row, or partial with none) is
     * in the upper reading only, unless the statement runs under {@code ignoreDeadCode} and no entry point reaches it
     * either, where it contributes nothing: {@link WebCustomizers#runs}.
     *
     * <p>A conditional step's lower reading is not "where this step's customizer runs" (the sure ignores plus its own
     * customizer's, whatever was assumed): without {@code enabled(b)} that would give a lone {@code @Profile("dev")}
     * customizer TRUE even under {@code profiles("prod")}.
     */
    @SuppressWarnings("unchecked")
    private static RequestPattern ignored(TraceStep<? extends WebSecurityEffect> step, FactAccess facts, Inputs inputs,
            List<Assumption> assumptions, LiveCode live) {
        List<Fact<TraceStep<? extends WebSecurityEffect>>> steps = new ArrayList<>();
        // The step's own grammar's chains (declared: Reads.receivers).
        for (Fact<TraceStep<?>> row : facts.rows(GrammarFacts.TRACE, TraceStep.GRAMMAR, step.grammar())) {
            TraceStep<?> other = row.value();
            if (row.truth() != Tri.FALSE && other.kind().equals("Ignore")) {
                steps.add((Fact<TraceStep<? extends WebSecurityEffect>>) (Fact<?>) row);
            }
        }
        steps.sort(java.util.Comparator.<Fact<TraceStep<? extends WebSecurityEffect>>, String>comparing(each -> each.value().method().render())
                .thenComparing(each -> each.value().root()).thenComparingInt(each -> each.value().index()));
        Map<dev.crain.bjteprobe.code.MethodRef, Tri> runs = new HashMap<>();
        List<RequestPattern> all = new ArrayList<>();
        List<RequestPattern> sure = new ArrayList<>();
        for (Fact<TraceStep<? extends WebSecurityEffect>> row : steps) {
            TraceStep<? extends WebSecurityEffect> ignore = row.value();
            // A step the trace isn't sure of (an UNKNOWN row) may not run even where its customizer does: at most in
            // the upper reading.
            Tri customizer = row.truth().and(runs.computeIfAbsent(ignore.method(), method -> WebCustomizers.runs(method, facts, assumptions, live)));
            if (customizer == Tri.FALSE) {
                continue;
            }
            RequestPattern own = own(ignore, inputs, facts);
            if (own == null) {
                return null;
            }
            all.add(own);
            if (customizer == Tri.TRUE) {
                sure.add(own);
            }
        }
        if (all.isEmpty()) {
            return RequestPattern.nothing();
        }
        RequestPattern upper = union(all, step.location());
        if (sure.size() == all.size()) {
            return upper;
        }
        return oneOf(List.of(sure.isEmpty() ? RequestPattern.nothing() : union(sure, step.location()), upper), step.location());
    }

    /** The ignores' value for a grammar under some inputs, assumptions and {@code ignoreDeadCode}'s code: the inputs and that by identity. */
    private record IgnoreKey(Inputs inputs, String grammar, List<Assumption> assumptions, LiveCode live) {
        @Override
        public boolean equals(Object other) {
            return other instanceof IgnoreKey that && inputs == that.inputs && grammar.equals(that.grammar) && assumptions.equals(that.assumptions)
                    && live == that.live;
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(inputs) + 17 * grammar.hashCode() + assumptions.hashCode() + System.identityHashCode(live);
        }
    }

    /**
     * A chain's value, memoised: whether its {@code SecurityMatcher} steps read as one, and if so the value they share
     * (null where Security builds none).
     */
    private record Chain(boolean asOne, RequestPattern value) {
    }

    /** A step's own denotation, memoised. */
    private static RequestPattern own(TraceStep<? extends WebSecurityEffect> step, Inputs inputs, FactAccess facts) {
        return facts.memo(new StepKey(inputs, step.id()), () -> Optional.ofNullable(denote(step, inputs))).orElse(null);
    }

    // ---- A chain's securityMatchers ----

    /**
     * What the chain a {@code SecurityMatcher} step is in matches: one {@link RequestPattern} for all its
     * {@code securityMatcher}s, as Security keeps one matcher per chain.
     * {@code HttpSecurity.securityMatcher(..)} (5.x {@code requestMatcher(..)}, {@code antMatcher(..)}, ..., and
     * {@code ServerHttpSecurity.securityMatcher(..)}) replaces it ({@code putfield requestMatcher}); each matcher
     * {@code securityMatchers(..)} (5.x {@code requestMatchers()}) is given is added to the configurer's list, and the
     * chain's matcher becomes an {@code OrRequestMatcher} of the whole list ({@code RequestMatcherConfigurer.setMatchers}:
     * javap of spring-security-config 5.7.11, 6.5.11 and 7.2.0). So the chain matches what the last of its steps set: a
     * replacing step's own, or the union of every step the configurer was given so far.
     *
     * <p>Every {@code SecurityMatcher} step of the chain reads it, so a query that asks whether some step's
     * {@code request} covers a request asks it of the chain's union. A step whose receiver may be either
     * ({@code HTTP|MATCHERS}) leaves which it did unknown: each step then reads its own. No value where a matcher it
     * rests on has none (Security builds none).
     */
    static RequestPattern chain(TraceStep<? extends WebSecurityEffect> step, List<TraceStep<? extends WebSecurityEffect>> steps,
            java.util.function.Function<TraceStep<? extends WebSecurityEffect>, RequestPattern> ownOf) {
        if (!readsAsOne(steps)) {
            return ownOf.apply(step);
        }
        TraceStep<? extends WebSecurityEffect> last = steps.getLast();
        if (replaces(last)) {
            return ownOf.apply(last);
        }
        List<RequestPattern> each = new ArrayList<>();
        for (TraceStep<? extends WebSecurityEffect> accumulated : steps) {
            if (accumulates(accumulated)) {
                RequestPattern own = ownOf.apply(accumulated);
                if (own == null) {
                    return null;
                }
                each.add(own);
            }
        }
        return union(each, step.location());
    }

    /** Whether the chain's steps say which replaced and which added: then they read as one value. */
    private static boolean readsAsOne(List<TraceStep<? extends WebSecurityEffect>> steps) {
        return !steps.isEmpty() && steps.stream().allMatch(each -> replaces(each) || accumulates(each));
    }

    /** The chain's {@code SecurityMatcher} steps, in trace order: same grammar, method traced and root. */
    @SuppressWarnings("unchecked")
    private static List<TraceStep<? extends WebSecurityEffect>> securityMatchers(TraceStep<? extends WebSecurityEffect> step, FactAccess facts) {
        List<TraceStep<? extends WebSecurityEffect>> steps = new ArrayList<>();
        for (Fact<TraceStep<?>> row : facts.rows(GrammarFacts.TRACE, TraceStep.GRAMMAR, step.grammar())) {
            TraceStep<?> other = row.value();
            if (row.truth() != Tri.FALSE && other.root().equals(step.root())
                    && other.method().equals(step.method()) && other.kind().equals("SecurityMatcher")) {
                steps.add((TraceStep<? extends WebSecurityEffect>) other);
            }
        }
        steps.sort(java.util.Comparator.comparingInt(TraceStep::index));
        return steps;
    }

    /** Called on the chain's builder: replaces the chain's matcher (reactive {@code securityMatcher} always does). */
    private static boolean replaces(TraceStep<? extends WebSecurityEffect> step) {
        return step.effect().orElse(null) instanceof ReactiveSecurityEffect || step.state().equals(SecurityState.HTTP.name());
    }

    /** Called on {@code securityMatchers(..)}' configurer: adds to its list, whose union the chain then matches. */
    private static boolean accumulates(TraceStep<? extends WebSecurityEffect> step) {
        return step.effect().orElse(null) instanceof SecurityEffect && step.state().equals(SecurityState.MATCHERS.name());
    }

    /** A chain's union under some inputs: the chain by grammar, method and root, the inputs by identity. */
    private record ChainKey(Inputs inputs, String grammar, String method, Location root) {
        @Override
        public boolean equals(Object other) {
            return other instanceof ChainKey that && inputs == that.inputs && grammar.equals(that.grammar) && method.equals(that.method)
                    && root.equals(that.root);
        }

        @Override
        public int hashCode() {
            return 31 * (31 * (31 * System.identityHashCode(inputs) + grammar.hashCode()) + method.hashCode()) + root.hashCode();
        }
    }

    private static boolean anyRequest(WebSecurityEffect effect) {
        return effect instanceof SecurityEffect.AnyRequest || effect instanceof ReactiveSecurityEffect.AnyRequest;
    }

    /** A step's denotation; null where Security builds no matcher. */
    static RequestPattern denote(TraceStep<? extends WebSecurityEffect> step, Inputs in) {
        WebSecurityEffect effect = step.effect().orElseThrow();
        if (anyRequest(effect)) {
            return EVERY;
        }
        MatcherEffect matcher = (MatcherEffect) effect;
        if (matcher.matcher() == MatcherKind.ANY_REQUEST) {
            // anyRequest() in a chain's securityMatchers: every request, as a rule's anyRequest().
            return EVERY;
        }
        boolean servlet = effect instanceof SecurityEffect;
        Location where = step.location();
        Modified modified = modified(step);
        if (!matcher.matchers().isEmpty()) {
            List<RequestPattern> each = new ArrayList<>();
            for (Val value : matcher.matchers()) {
                each.add(servlet ? requestMatcher(value, in, where) : exchangeMatcher(value, in, where));
            }
            return modified.readPast().map(hole -> readPast(union(each, where), hole)).orElseGet(() -> union(each, where));
        }
        Optional<List<String>> methods = methods(matcher.httpMethod());
        if (methods.isEmpty()) {
            return RequestPattern.unknown("the HTTP method " + matcher.httpMethod().map(Val::render).orElse("") + ", which the code doesn't fix", where);
        }
        if (matcher.matcher() == MatcherKind.DISPATCHER_TYPE) {
            return modified.readPast().map(hole -> readPast(dispatches(matcher.patterns(), methods.get(), where), hole))
                    .orElseGet(() -> dispatches(matcher.patterns(), methods.get(), where));
        }
        List<Way> ways = switch (matcher.matcher()) {
            case ANT -> ant(in, true);
            case MVC -> mvc(in, modified.servletPath().map(List::of).orElse(in.servletPaths()));
            case REGEX -> List.of(Way.of(PathDialect.REGEX));
            case PATH_PATTERN -> servlet ? List.of(Way.of(PathDialect.PATH_PATTERN)) : webflux(in);
            case REQUEST -> request(in, where);
            case DISPATCHER_TYPE, ANY_REQUEST, CUSTOM, UNDETERMINED -> List.of(Way.unknown("a " + matcher.matcher() + " matcher " + render(matcher.patterns())));
        };
        if (ways.isEmpty()) {
            return null;
        }
        List<Val> patterns = matcher.patterns();
        if (patterns.isEmpty()) {
            // requestMatchers(HttpMethod) and antMatchers(HttpMethod) mean "/**"; the other families build no matcher.
            if (matcher.matcher() != MatcherKind.REQUEST && matcher.matcher() != MatcherKind.ANT) {
                return RequestPattern.unknown("a " + matcher.matcher() + " matcher with no patterns", where);
            }
            patterns = List.of(Val.Const.of("/**"));
        }
        return read(modified.apply(ways), patterns, methods.get(), where);
    }

    // ---- Ways to read patterns ----

    /**
     * One way a matcher's patterns may be read: a dialect and what comes before each pattern, or unknown, saying why.
     * Several are readings, one of which holds.
     */
    record Way(PathDialect dialect, List<Part> prefix, String unknown, List<Way> unmapped) {
        Way(PathDialect dialect, List<Part> prefix, String unknown) {
            this(dialect, prefix, unknown, List.of());
        }

        static Way of(PathDialect dialect) {
            return new Way(dialect, List.of(), null);
        }

        static Way unknown(String why) {
            return new Way(PathDialect.UNKNOWN, List.of(), why);
        }

        /** The same way with {@code before} as its prefix, and its unmapped ways' (each an MVC matcher's fallback). */
        Way prefixed(List<Part> before) {
            return unknown != null ? this : new Way(dialect, before, null, unmapped.stream().map(way -> way.prefixed(before)).toList());
        }
    }

    /** AntPathMatcher at this spring-core ({@code antPathMatching}), case-sensitive or not. */
    private static List<Way> ant(Inputs in, boolean caseSensitive) {
        if (in.ant().isEmpty()) {
            return List.of(Way.unknown("no antPathMatching row says how AntPathMatcher reads a pattern"));
        }
        return in.ant().stream().map(dialect -> Way.of(dialect.withCaseSensitive(caseSensitive))).toList();
    }

    /**
     * The MVC mapping's dialect ({@code mvcPathMatching}), each with each servlet path it may be within. Where
     * {@code MvcRequestMatcher} reads a request no handler maps otherwise ({@code mvcMatcherFallback}), each way has
     * that reading as its unmapped one, within the same servlet path: {@code request} reads a handler's request (a mapped
     * one) in the MVC dialect, and anything else as a mix of the two, a request reading one, not knowing which.
     */
    private static List<Way> mvc(Inputs in, List<List<Part>> servletPaths) {
        if (in.mvc().isEmpty()) {
            return List.of(Way.unknown("no mvcPathMatching row says how Spring MVC reads a pattern"));
        }
        List<Way> fallback = in.mvcFallsBack() ? ant(in, true) : List.of();
        List<Way> ways = new ArrayList<>();
        for (PathDialect dialect : in.mvc()) {
            for (List<Part> servletPath : servletPaths) {
                ways.add(new Way(dialect, List.of(), null, fallback).prefixed(servletPath));
            }
        }
        return ways;
    }

    /** WebFlux's PathPatternParser defaults ({@code webfluxPathMatching}), as {@code PathPatternParser.defaultInstance} has them. */
    private static List<Way> webflux(Inputs in) {
        if (in.webflux().isEmpty()) {
            return List.of(Way.unknown("no webfluxPathMatching row says how a PathPatternParser reads a pattern"));
        }
        return in.webflux().stream().map(Way::of).toList();
    }

    /** What {@code requestMatchers(String...)} builds, by {@code requestMatcherDefault}'s rows: each a reading. */
    private static List<Way> request(Inputs in, Location where) {
        if (in.defaults().isEmpty()) {
            return List.of(Way.unknown("no requestMatcherDefault row says which matcher requestMatchers(String...) builds"));
        }
        List<Way> ways = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (RequestMatcherDefault row : in.defaults()) {
            switch (row.kind()) {
                case MVC -> ways.addAll(mvc(in, in.servletPaths()));
                case ANT -> ways.addAll(ant(in, true));
                case PATH_PATTERN -> ways.addAll(row.basis() == Basis.DECLARED
                        ? untracedBuilder(Hole.of("the base path of the declared PathPatternRequestMatcher.Builder bean", where))
                        : List.of(Way.of(PathDialect.PATH_PATTERN)));
                // A delegating matcher: Mvc for the DispatcherServlet's requests, Ant for the others, per request. So the Ant
                // ways are each MVC way's unmapped ones, beside its own fallback.
                case MVC_OR_ANT -> {
                    List<Way> ant = ant(in, true);
                    for (Way way : mvc(in, in.servletPaths())) {
                        if (way.unknown() != null) {
                            ways.add(way);
                            continue;
                        }
                        List<Way> unmapped = new ArrayList<>(way.unmapped());
                        ant.stream().filter(each -> !unmapped.contains(each)).forEach(unmapped::add);
                        ways.add(new Way(way.dialect(), way.prefix(), null, List.copyOf(unmapped)));
                    }
                }
                case STARTUP_ERROR -> errors.add(row.reason());
                case UNDETERMINED -> ways.add(Way.unknown("which matcher requestMatchers(String...) builds isn't known (" + row.reason() + ")"));
            }
        }
        if (!ways.isEmpty()) {
            errors.forEach(reason -> ways.add(Way.unknown("requestMatchers(String...) may fail at startup (" + reason + ")")));
        }
        return List.copyOf(new LinkedHashSet<>(ways));
    }

    /** A PathPatternRequestMatcher.Builder the trace can't see: its base path a hole, its parser any options. */
    private static List<Way> untracedBuilder(Hole basePath) {
        return ANY_PATH_PATTERN_PARSER.stream().map(dialect -> new Way(dialect, List.of(basePath), null)).toList();
    }

    /** Each pattern in each way, the readings one pattern; limited to the HTTP methods (empty: any). */
    private static RequestPattern read(List<Way> ways, List<Val> patterns, List<String> methods, Location where) {
        List<RequestPattern> readings = new ArrayList<>();
        for (Way way : ways) {
            if (way.unknown() != null) {
                readings.add(RequestPattern.unknown(way.unknown(), where));
                continue;
            }
            RequestPattern read = read(way, patterns, where);
            if (!way.unmapped().isEmpty()) {
                read = read.unmappedAs(oneOf(way.unmapped().stream().map(unmapped -> read(unmapped, patterns, where)).toList(), where));
            }
            readings.add(read);
        }
        return oneOf(readings, where).methods(methods);
    }

    /** The patterns read in one way, a union; unknown for a way that is. */
    private static RequestPattern read(Way way, List<Val> patterns, Location where) {
        if (way.unknown() != null) {
            return RequestPattern.unknown(way.unknown(), where);
        }
        List<RequestPattern> each = patterns.stream().map(pattern -> RequestPattern.of(pattern, way.dialect(), where).prefixed(way.prefix())).toList();
        return each.size() == 1 ? each.getFirst() : RequestPattern.union(each);
    }

    // ---- Modifiers ----

    /**
     * What the steps after a matcher did to it: a {@code servletPath(..)} modifier's argument (the last one: each sets
     * it), and a hole for calls one of them read past, made on the matcher's result.
     */
    record Modified(Optional<List<Part>> servletPath, Optional<Hole> readPast) {
        /** The ways, with the read-past hole before their patterns; a regex, which a prefix can't change, unknown. */
        List<Way> apply(List<Way> ways) {
            if (readPast.isEmpty()) {
                return ways;
            }
            return ways.stream().map(way -> way.dialect().kind() == PathDialect.Kind.REGEX
                    ? Way.unknown("a regex matcher " + readPast.get().why()) : way.prefixed(List.of(readPast.get()))).toList();
        }
    }

    private static Modified modified(TraceStep<? extends WebSecurityEffect> step) {
        Optional<List<Part>> servletPath = Optional.empty();
        Optional<Hole> readPast = Optional.empty();
        // Only a rule's matcher hands on an object that holds it (an AuthorizedUrl, an Access): a chain's securityMatcher
        // returns HttpSecurity, an ignoring() matcher its registry, which a call read past doesn't change the matcher on.
        boolean holdsMatcher = step.kind().equals("Match");
        for (TraceStep.Follower<? extends WebSecurityEffect> follower : step.followers()) {
            if (follower.effect().orElse(null) instanceof SecurityEffect.ServletPath path) {
                servletPath = Optional.of(parts(path.path(), follower.location()));
            }
            if (holdsMatcher && !follower.skipped().isEmpty() && readPast.isEmpty()) {
                readPast = Optional.of(Hole.of("what " + follower.skipped() + ", read past after the matcher, did to it", follower.location()));
            }
        }
        return new Modified(servletPath, readPast);
    }

    /** A pattern after calls read past: a hole before its paths; unknown where a regex is among them. */
    private static RequestPattern readPast(RequestPattern pattern, Hole hole) {
        if (pattern.alternatives().stream().anyMatch(alternative -> alternative.dialect().kind() == PathDialect.Kind.REGEX)) {
            return RequestPattern.unknown("a regex matcher " + hole.why(), hole.where());
        }
        return pattern.prefixed(List.of(hole));
    }

    // ---- Dispatcher types ----

    /** Every path, on the dispatches named; unknown where one isn't a constant the code fixes. */
    private static RequestPattern dispatches(List<Val> types, List<String> methods, Location where) {
        List<DispatcherType> dispatches = new ArrayList<>();
        for (Val type : types) {
            String name = constant(type);
            Optional<DispatcherType> dispatch = name == null ? Optional.empty()
                    : java.util.Arrays.stream(DispatcherType.values()).filter(known -> known.name().equals(name)).findFirst();
            if (dispatch.isEmpty()) {
                return RequestPattern.unknown("the dispatcher type " + type.render() + ", which the code doesn't fix", where);
            }
            dispatches.add(dispatch.get());
        }
        if (dispatches.isEmpty()) {
            return RequestPattern.unknown("a dispatcher-type matcher with no dispatcher types", where);
        }
        return EVERY.dispatcherTypes(dispatches).methods(methods);
    }

    // ---- Matcher objects ----

    /** A servlet {@code RequestMatcher} value, read for what it was built as and with. */
    private static RequestPattern requestMatcher(Val value, Inputs in, Location where) {
        switch (value) {
            case Val.OneOf oneOf when oneOf.options().size() <= MAX_READINGS -> {
                return oneOf(oneOf.options().stream().map(option -> requestMatcher(option, in, where)).toList(), where);
            }
            case Val.Domain domain when domain.value() instanceof RequestPattern pattern -> {
                return pattern;
            }
            case Val.Obj obj -> {
                return requestMatcher(obj.type(), true, Optional.empty(), JvmType.parameters(obj.constructor().descriptor()), obj.args(), value, in, where);
            }
            case Val.Call call when JvmType.returnType(call.method().descriptor()) instanceof JvmType.Reference returned -> {
                return requestMatcher(returned.name(), false, call.receiver(), JvmType.parameters(call.method().descriptor()), call.args(), value, in,
                        where);
            }
            default -> {
                return RequestPattern.unknown(value.render(), where);
            }
        }
    }

    private static RequestPattern requestMatcher(TypeName type, boolean constructed, Optional<Val> receiver, List<JvmType> parameters, List<Val> args,
            Val value, Inputs in, Location where) {
        Args read = Args.of(parameters, args);
        if (is(type, SpringSecurity.ANT_PATH_REQUEST_MATCHER) || is(type, SpringSecurity.REGEX_REQUEST_MATCHER)) {
            boolean ant = is(type, SpringSecurity.ANT_PATH_REQUEST_MATCHER);
            Optional<Val> method = read.method();
            Val pattern = read.strings().isEmpty() ? Val.Const.of(ant ? "/**" : ".*") : read.strings().getFirst();
            if (constructed && read.strings().size() > 1) {
                // new AntPathRequestMatcher(pattern, method[, caseSensitive]), new RegexRequestMatcher(pattern, method[, caseInsensitive]).
                Val named = read.strings().get(1);
                method = named instanceof Val.Const constant && (constant.value() == null || "".equals(constant.value())) ? Optional.empty()
                        : Optional.of(named);
            }
            // Ant's flag is caseSensitive, Regex's caseInsensitive; both match case by default. A flag the code doesn't fix is
            // either.
            List<Boolean> caseSensitive = read.flags().isEmpty() ? List.of(true)
                    : flag(read.flags().getFirst()).map(given -> List.of(ant == given)).orElse(List.of(true, false));
            List<Way> ways = new ArrayList<>();
            for (boolean sensitive : caseSensitive) {
                ways.addAll(ant ? ant(in, sensitive) : List.of(Way.of(PathDialect.REGEX.withCaseSensitive(sensitive))));
            }
            return withMethod(ways, pattern, method, where);
        }
        if (is(type, SpringSecurity.MVC_REQUEST_MATCHER) && !read.strings().isEmpty()) {
            // new MvcRequestMatcher(introspector, pattern), or MvcRequestMatcher.Builder's pattern([method,] pattern).
            Optional<List<Part>> servletPath = constructed ? Optional.empty() : mvcBuilderServletPath(receiver, where);
            return withMethod(mvc(in, servletPath.map(List::of).orElse(in.servletPaths())), read.strings().getFirst(), read.method(), where);
        }
        if (is(type, SpringSecurity.PATH_PATTERN_REQUEST_MATCHER) && !read.strings().isEmpty()) {
            // PathPatternRequestMatcher.pathPattern([method,] path), or a Builder's matcher([method,] path).
            List<Way> ways = constructed || receiver.isEmpty() ? List.of(Way.of(PathDialect.PATH_PATTERN)) : pathPatternBuilder(receiver.get(), where);
            return withMethod(ways, read.strings().getFirst(), read.method(), where);
        }
        if (is(type, SpringSecurity.DISPATCHER_TYPE_REQUEST_MATCHER) && !read.dispatcherTypes().isEmpty()) {
            Optional<List<String>> methods = methods(read.method());
            return methods.isEmpty() ? RequestPattern.unknown("the HTTP method of " + value.render(), where)
                    : dispatches(read.dispatcherTypes(), methods.get(), where);
        }
        // Another class (a Boot PathRequest, the application's own), or the interface: not read.
        return RequestPattern.unknown(value.render(), where);
    }

    /**
     * The servlet path an {@code MvcRequestMatcher.Builder} was given ({@code servletPath(..)}, 5.8 to 6.5): none for
     * {@code new MvcRequestMatcher.Builder(introspector)}, a hole for a builder the trace can't see.
     */
    private static Optional<List<Part>> mvcBuilderServletPath(Optional<Val> builder, Location where) {
        if (builder.isEmpty() || builder.get() instanceof Val.Obj) {
            return Optional.empty();
        }
        if (builder.get() instanceof Val.Call call && call.method().name().equals("servletPath") && is(call.method().owner(), SpringSecurity.MVC_REQUEST_MATCHER_BUILDER)
                && !call.args().isEmpty()) {
            return Optional.of(parts(call.args().getFirst(), where));
        }
        return Optional.of(List.of(Hole.of("the servlet path of " + builder.get().render(), where)));
    }

    /**
     * How a {@code PathPatternRequestMatcher.Builder} reads its paths: {@code withDefaults()} as the PathPattern dialect,
     * {@code basePath(..)} its argument before them, {@code withPathPatternParser(..)} any parser options, and a builder
     * the trace can't see a hole for its base path, with any options.
     */
    private static List<Way> pathPatternBuilder(Val builder, Location where) {
        if (builder instanceof Val.Call call && call.receiver().isEmpty() && call.method().name().equals("withDefaults")) {
            return List.of(Way.of(PathDialect.PATH_PATTERN));
        }
        if (builder instanceof Val.Call call && call.receiver().isEmpty() && call.method().name().equals("withPathPatternParser")) {
            return ANY_PATH_PATTERN_PARSER.stream().map(Way::of).toList();
        }
        if (builder instanceof Val.Call call && call.receiver().isPresent() && call.method().name().equals("basePath") && !call.args().isEmpty()
                && is(call.method().owner(), SpringSecurity.PATH_PATTERN_REQUEST_MATCHER_BUILDER)) {
            List<Part> basePath = parts(call.args().getFirst(), where);
            return pathPatternBuilder(call.receiver().get(), where).stream().map(way -> way.prefixed(basePath)).toList();
        }
        return untracedBuilder(Hole.of("the base path of " + builder.render(), where));
    }

    /** A reactive {@code ServerWebExchangeMatcher} value, read for what it was built as and with. */
    private static RequestPattern exchangeMatcher(Val value, Inputs in, Location where) {
        switch (value) {
            case Val.OneOf oneOf when oneOf.options().size() <= MAX_READINGS -> {
                return oneOf(oneOf.options().stream().map(option -> exchangeMatcher(option, in, where)).toList(), where);
            }
            case Val.Domain domain when domain.value() instanceof RequestPattern pattern -> {
                return pattern;
            }
            case Val.Call call when call.receiver().isEmpty() && is(call.method().owner(), SpringSecurityReactive.SERVER_WEB_EXCHANGE_MATCHERS) -> {
                List<JvmType> parameters = JvmType.parameters(call.method().descriptor());
                List<Val> args = spread(call.args());
                if (named(call.method().name(), SpringSecurityReactive.EXCHANGE_MATCHERS_PATH_MATCHERS)) {
                    boolean limited = !parameters.isEmpty() && isHttpMethod(parameters.getFirst());
                    List<Val> patterns = limited ? args.subList(1, args.size()) : args;
                    Optional<List<String>> methods = methods(limited ? Optional.of(args.getFirst()) : Optional.empty());
                    if (patterns.isEmpty() || methods.isEmpty()) {
                        return RequestPattern.unknown(value.render(), where);
                    }
                    return read(webflux(in), patterns, methods.get(), where);
                }
                if (named(call.method().name(), SpringSecurityReactive.EXCHANGE_MATCHERS_MATCHERS)) {
                    return union(args.stream().map(each -> exchangeMatcher(each, in, where)).toList(), where);
                }
                if (call.method().name().equals("anyExchange") && args.isEmpty()) {
                    return EVERY;
                }
                return RequestPattern.unknown(value.render(), where);
            }
            case Val.Obj obj when is(obj.type(), SpringSecurityReactive.PATH_PATTERN_EXCHANGE_MATCHER) && !obj.args().isEmpty() -> {
                // new PathPatternParserServerWebExchangeMatcher(pattern[, method]): a PathPattern argument is a hole.
                Args read = Args.of(JvmType.parameters(obj.constructor().descriptor()), obj.args());
                return withMethod(webflux(in), obj.args().getFirst(), read.method(), where);
            }
            default -> {
                return RequestPattern.unknown(value.render(), where);
            }
        }
    }

    /** One pattern read in each way, limited to the method; unknown where the method isn't fixed. */
    private static RequestPattern withMethod(List<Way> ways, Val pattern, Optional<Val> method, Location where) {
        Optional<List<String>> methods = methods(method);
        if (methods.isEmpty()) {
            return RequestPattern.unknown("the HTTP method " + method.map(Val::render).orElse("") + ", which the code doesn't fix", where);
        }
        return read(ways, List.of(pattern), methods.get(), where);
    }

    /** A constructor's or factory's arguments by their declared types: HTTP method, strings, dispatcher types, booleans. */
    private record Args(Optional<Val> method, List<Val> strings, List<Val> dispatcherTypes, List<Val> flags) {
        static Args of(List<JvmType> parameters, List<Val> args) {
            Optional<Val> method = Optional.empty();
            List<Val> strings = new ArrayList<>();
            List<Val> dispatcherTypes = new ArrayList<>();
            List<Val> flags = new ArrayList<>();
            for (int i = 0; i < parameters.size() && i < args.size(); i++) {
                JvmType parameter = parameters.get(i);
                if (parameter instanceof JvmType.Primitive primitive && primitive.code() == 'Z') {
                    flags.add(args.get(i));
                } else if (parameter instanceof JvmType.Reference reference) {
                    if (is(reference.name(), SpringFramework.HTTP_METHOD)) {
                        method = Optional.of(args.get(i));
                    } else if (reference.name().binaryName().equals("java.lang.String")) {
                        strings.add(args.get(i));
                    } else if (is(reference.name(), JakartaEe.DISPATCHER_TYPE)) {
                        dispatcherTypes.add(args.get(i));
                    }
                } else if (parameter instanceof JvmType.Array array && array.component() instanceof JvmType.Reference reference
                        && is(reference.name(), JakartaEe.DISPATCHER_TYPE)) {
                    dispatcherTypes.addAll(Call.elements(args.get(i)));
                }
            }
            return new Args(method, strings, dispatcherTypes, flags);
        }
    }

    // ---- Values ----

    /** The HTTP method's name, as a list of one; empty for any method; no value (empty Optional) where the code doesn't fix it. */
    private static Optional<List<String>> methods(Optional<Val> method) {
        if (method.isEmpty()) {
            return Optional.of(List.of());
        }
        String name = method.get() instanceof Val.Const constant && constant.value() instanceof String text ? text : constant(method.get());
        return name == null ? Optional.empty() : Optional.of(List.of(name));
    }

    /** A constant of its own class, by name ({@code HttpMethod.POST}, {@code DispatcherType.FORWARD}); null otherwise. */
    private static String constant(Val value) {
        return value instanceof Val.Static read && read.field().type() instanceof JvmType.Reference type && type.name().equals(read.field().owner())
                ? read.field().name() : null;
    }

    /** A boolean constant (javac writes {@code true} as the int 1). */
    private static Optional<Boolean> flag(Val value) {
        if (value instanceof Val.Const constant) {
            if (constant.value() instanceof Boolean bool) {
                return Optional.of(bool);
            }
            if (constant.value() instanceof Integer number) {
                return Optional.of(number != 0);
            }
        }
        return Optional.empty();
    }

    /** A prefix's text: a constant's, a concatenation's parts, or a hole for what the code doesn't fix. */
    private static List<Part> parts(Val value, Location where) {
        List<Part> out = new ArrayList<>();
        switch (value) {
            case Val.Const constant when constant.value() instanceof String text -> out.add(new Text(text));
            case Val.Concat concat -> {
                for (Val.Concat.Part part : concat.parts()) {
                    switch (part) {
                        case Val.Concat.Text text -> out.add(new Text(text.text()));
                        case Val.Concat.Value inner -> out.addAll(parts(inner.value(), where));
                    }
                }
            }
            default -> out.add(new Hole(value.render(), where, Optional.of(value)));
        }
        return out;
    }

    private static List<Val> spread(List<Val> args) {
        if (args.isEmpty()) {
            return args;
        }
        List<Val> spread = new ArrayList<>(args.subList(0, args.size() - 1));
        spread.addAll(Call.elements(args.getLast()));
        return List.copyOf(spread);
    }

    private static String render(List<Val> values) {
        return values.stream().map(Val::render).toList().toString();
    }

    private static RequestPattern union(List<RequestPattern> patterns, Location where) {
        return patterns.size() == 1 ? patterns.getFirst() : RequestPattern.union(patterns);
    }

    private static RequestPattern oneOf(List<RequestPattern> readings, Location where) {
        if (readings.size() == 1) {
            return readings.getFirst();
        }
        RequestPattern all = RequestPattern.oneOf(readings);
        return all.readings().size() <= MAX_READINGS ? all : RequestPattern.unknown("one of " + all.readings().size() + " readings: " + all.render(), where);
    }

    private static boolean is(TypeName type, Symbol.TypeSym symbol) {
        return symbol.candidates().stream().map(Candidate::name).anyMatch(type.binaryName()::equals);
    }

    private static boolean isHttpMethod(JvmType type) {
        return type instanceof JvmType.Reference reference && is(reference.name(), SpringFramework.HTTP_METHOD);
    }

    private static boolean named(String name, Symbol.MethodSym method) {
        return method.candidates().stream().map(Candidate::name).anyMatch(name::equals);
    }

    // ---- What the version facts and the config files say ----

    /**
     * The facts a denotation reads, once per scan and version context (and per the rows' settings): the Ant, MVC and
     * WebFlux dialects, {@code requestMatcherDefault}'s rows, and the servlet paths {@code spring.mvc.servlet.path} may
     * set, each a prefix. Several of any are readings.
     */
    record Inputs(List<PathDialect> ant, List<PathDialect> mvc, List<PathDialect> webflux, List<RequestMatcherDefault> defaults,
            List<List<Part>> servletPaths, List<Fallback> mvcFallbacks) {
        static Inputs of(FactAccess facts) {
            Sources sources = new Sources(facts.rows(PathMatching.ANT_PATH_MATCHING), facts.rows(PathMatching.MVC_PATH_MATCHING),
                    facts.rows(PathMatching.WEBFLUX_PATH_MATCHING), facts.rows(SecurityDefaults.REQUEST_MATCHER_DEFAULT), facts.rows(ConfigFacts.PROPERTY),
                    facts.rows(MvcMatcherFallbacks.MVC_MATCHER_FALLBACK));
            return facts.memo(sources, () -> new Inputs(values(PathMatching.antDialects(facts)), values(PathMatching.mvcDialects(facts)),
                    values(PathMatching.webfluxDialects(facts)), sources.defaults().stream().filter(row -> row.truth() != Tri.FALSE).map(Fact::value)
                    .toList(), MatcherRequests.servletPaths(facts), facts.rows(MvcMatcherFallbacks.MVC_MATCHER_FALLBACK).stream()
                    .filter(row -> row.truth() != Tri.FALSE).map(row -> row.value().fallback()).distinct().toList()));
        }

        /**
         * Whether an MVC matcher falls back to AntPathMatcher for a request no handler maps: a row says so, or no row says
         * anything (unknown is read as falling back, the weaker reading).
         */
        boolean mvcFallsBack() {
            return mvcFallbacks.isEmpty() || mvcFallbacks.contains(Fallback.ANT);
        }

        private static List<PathDialect> values(List<Fact<PathDialect>> rows) {
            return rows.stream().map(Fact::value).distinct().toList();
        }
    }

    /**
     * The rows the inputs are read from, compared by identity: a statement reads a relation's rows as one list, so the same
     * lists mean the same inputs, and other settings give other lists.
     */
    private record Sources(List<?> ant, List<?> mvc, List<?> webflux, List<Fact<RequestMatcherDefault>> defaults, List<?> properties,
            List<?> fallbacks) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Sources that && ant == that.ant && mvc == that.mvc && webflux == that.webflux && defaults == that.defaults
                    && properties == that.properties && fallbacks == that.fallbacks;
        }

        @Override
        public int hashCode() {
            int hash = System.identityHashCode(ant);
            for (Object each : List.of(mvc, webflux, defaults, properties, fallbacks)) {
                hash = 31 * hash + System.identityHashCode(each);
            }
            return hash;
        }
    }

    /** A step's denotation under some inputs: the step by its id, the inputs by identity. */
    private record StepKey(Inputs inputs, StableId step) {
        @Override
        public boolean equals(Object other) {
            return other instanceof StepKey that && inputs == that.inputs && step.equals(that.step);
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(inputs) + step.hashCode();
        }
    }

    /**
     * The prefixes {@code spring.mvc.servlet.path} may give MVC's patterns: what Boot maps the DispatcherServlet at, less
     * a trailing {@code /} or {@code /*} ({@code DispatcherServletPath.getPrefix}). A declaration every profile reads
     * replaces Boot's {@code /} (the last, in Boot's precedence order), and each profile-specific one is a reading too;
     * none means no prefix. A value the files don't fix ({@code ${..}}) is a hole.
     */
    private static List<List<Part>> servletPaths(FactAccess facts) {
        List<String> keys = facts.scan().vocabulary().resolve(SpringBoot.MVC_SERVLET_PATH).names().stream().map(PropertyKey::canonical).toList();
        List<Property> declared = facts.rows(ConfigFacts.PROPERTY).stream().map(Fact::value).filter(entry -> keys.contains(entry.canonicalKey()))
                .toList();
        List<Property> everywhere = declared.stream().filter(entry -> !entry.document().profileSpecific()).toList();
        List<Property> profiled = declared.stream().filter(entry -> entry.document().profileSpecific()).toList();
        LinkedHashSet<List<Part>> prefixes = new LinkedHashSet<>();
        prefixes.add(everywhere.isEmpty() ? List.of() : servletPath(everywhere.getLast()));
        profiled.forEach(entry -> prefixes.add(servletPath(entry)));
        return List.copyOf(prefixes);
    }

    private static List<Part> servletPath(Property entry) {
        String value = entry.value().trim();
        if (value.contains("${")) {
            return List.of(Hole.of(entry.key() + "=" + value + " in " + entry.document().render(), entry.source()));
        }
        int star = value.indexOf('*');
        String prefix = star < 0 ? value : value.substring(0, star);
        while (prefix.endsWith("/")) {
            prefix = prefix.substring(0, prefix.length() - 1);
        }
        return prefix.isEmpty() ? List.of() : List.of(new Text(prefix.startsWith("/") ? prefix : "/" + prefix));
    }
}
