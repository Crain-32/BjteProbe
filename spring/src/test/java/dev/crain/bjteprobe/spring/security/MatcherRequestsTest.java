package dev.crain.bjteprobe.spring.security;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.MethodKey;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.Site;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row3;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.grammar.GrammarFacts;
import dev.crain.bjteprobe.spring.grammar.HttpSecurityGrammar;
import dev.crain.bjteprobe.spring.grammar.ReactiveSecurityEffect;
import dev.crain.bjteprobe.spring.grammar.SecurityEffect;
import dev.crain.bjteprobe.spring.grammar.ServerHttpSecurityGrammar;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.Basis;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.DefaultMatcher;
import dev.crain.bjteprobe.spring.security.SecurityDefaultRows.RequestMatcherDefault;
import dev.crain.bjteprobe.spring.web.PathDialect;
import dev.crain.bjteprobe.spring.web.RequestPattern;
import dev.crain.bjteprobe.spring.web.RequestPattern.Part;
import dev.crain.bjteprobe.spring.web.RequestPattern.Text;
import dev.crain.bjteprobe.spring.web.RequestRelations;
import dev.crain.bjteprobe.spring.web.WebFunctions;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * {@code request} on the security matcher steps of both stacks ({@link MatcherRequests}): each matcher kind's reading,
 * from the inputs the version facts give, then on the fixtures, in text and in Java.
 */
class MatcherRequestsTest {
    private static final TypeName CONFIG = TypeName.of("com.acme.SecurityConfig");
    private static final Location AT = Location.member(CONFIG.binaryName(), "chain()");
    private static final Site SITE = new Site(MethodRef.of(CONFIG, "chain", "()V"), 0, 10);
    private static final String WEB = "org.springframework.security.web.";
    private static final TypeName HTTP_METHOD = TypeName.of("org.springframework.http.HttpMethod");
    private static final TypeName DISPATCHER_TYPE = TypeName.of("jakarta.servlet.DispatcherType");
    private static final TypeName PATH_PATTERN_MATCHER = TypeName.of(WEB + "servlet.util.matcher.PathPatternRequestMatcher");
    private static final TypeName PATH_PATTERN_BUILDER = TypeName.of(WEB + "servlet.util.matcher.PathPatternRequestMatcher$Builder");
    private static final PathDialect MVC_53 = PathDialect.PATH_PATTERN.withTrailingSlash(true);
    private static final PathDialect ANT_53 = PathDialect.ANT.withLegacyDoubleWildcard(true);

    /** Inputs where an MVC matcher falls back to AntPathMatcher for a request no handler maps: Security 5.7 to 6.5. */
    private static MatcherRequests.Inputs fallingBack(List<PathDialect> ant, List<PathDialect> mvc, List<PathDialect> webflux,
            List<RequestMatcherDefault> defaults, List<List<Part>> servletPaths) {
        return new MatcherRequests.Inputs(ant, mvc, webflux, defaults, servletPaths, List.of(MvcMatcherFallbacks.Fallback.ANT));
    }

    /** Boot 2.7's inputs: Ant with spring-core 5.3's **, MVC and WebFlux matching a trailing slash, no servlet path. */
    private static MatcherRequests.Inputs inputs(RequestMatcherDefault... defaults) {
        return fallingBack(List.of(ANT_53), List.of(MVC_53), List.of(MVC_53), List.of(defaults), List.of(List.of()));
    }

    private static RequestMatcherDefault row(DefaultMatcher kind, Basis basis) {
        return new RequestMatcherDefault(kind, basis, "because", "spring.mvc.servlet.path", "");
    }

    private static String denote(WebSecurityEffect effect, MatcherRequests.Inputs inputs) {
        return denote(effect, inputs, List.of());
    }

    private static String denote(WebSecurityEffect effect, MatcherRequests.Inputs inputs, List<TraceStep.Follower<WebSecurityEffect>> followers) {
        RequestPattern pattern = MatcherRequests.denote(step(effect, followers), inputs);
        return pattern == null ? null : pattern.render();
    }

    private static TraceStep<WebSecurityEffect> step(WebSecurityEffect effect, List<TraceStep.Follower<WebSecurityEffect>> followers) {
        String grammar = effect instanceof SecurityEffect ? "httpSecurity" : "serverHttpSecurity";
        return new TraceStep<>(StableId.of("trace", "probe"), grammar, MethodRef.of(CONFIG, "chain", "()V"), AT, 3, 2, 0, "RECOGNISED", "URLS",
                "requestMatchers", "", Optional.of(effect), "", AT, "", Optional.empty(), followers);
    }

    private static Val text(String text) {
        return Val.Const.of(text);
    }

    private static Val constant(TypeName type, String name) {
        return new Val.Static(new FieldRef(type, name, JvmType.of(type)));
    }

    private static Val method(String name) {
        return constant(HTTP_METHOD, name);
    }

    private static SecurityEffect.Match match(MatcherKind kind, Optional<Val> method, Val... patterns) {
        return new SecurityEffect.Match(kind, method, List.of(patterns));
    }

    /** A {@code requestMatchers(RequestMatcher...)} rule of {@code matchers}, its kind as the grammar reads it. */
    private static SecurityEffect.Match objects(MatcherKind kind, Val... matchers) {
        return new SecurityEffect.Match(kind, Optional.empty(), List.of(), Optional.empty(), List.of(matchers));
    }

    private static Val call(TypeName owner, String name, String descriptor, Optional<Val> receiver, Val... args) {
        return new Val.Call(MethodRef.of(owner, name, descriptor), receiver, List.of(args), SITE);
    }

    private static Val construct(String type, String descriptor, Val... args) {
        return new Val.Obj(TypeName.of(type), new MethodKey("<init>", descriptor), List.of(args), SITE);
    }

    // ---- Each kind ----

    /** Ant: antPathMatching's dialect; the HTTP method a matcher is limited to is in the denotation. */
    @Test
    void antReadsAntPathMatchingsDialect() {
        assertThat(denote(match(MatcherKind.ANT, Optional.of(method("POST")), text("/admin/**")), inputs())).isEqualTo("POST /admin/** (ANT, legacy **)");
        assertThat(denote(match(MatcherKind.ANT, Optional.empty(), text("/static/**"), text("/favicon.ico")), inputs()))
                .isEqualTo("/static/**, /favicon.ico (ANT, legacy **)");
        // antMatchers(HttpMethod) alone is "/**" for that method.
        assertThat(denote(match(MatcherKind.ANT, Optional.of(method("GET"))), inputs())).isEqualTo("GET /** (ANT, legacy **)");
    }

    /** MVC: the MVC mapping's dialect, within the servlet path the config files set, or a servletPath(..) modifier's. */
    @Test
    void mvcReadsTheMvcDialectWithinTheServletPath() {
        SecurityEffect.Match reports = match(MatcherKind.MVC, Optional.empty(), text("/reports/**"));
        // Security 5.7 to 6.5 match a request no handler maps with AntPathMatcher: that is the unmapped reading.
        assertThat(denote(reports, inputs())).isEqualTo("/reports/** (PATH_PATTERN, trailing slash) else unmapped /reports/** (ANT, legacy **)");
        MatcherRequests.Inputs servletPath = fallingBack(List.of(ANT_53), List.of(MVC_53), List.of(), List.of(),
                List.of(List.<Part>of(new Text("/mvc"))));
        assertThat(denote(reports, servletPath)).isEqualTo("/mvc/reports/** (PATH_PATTERN, trailing slash) else unmapped /mvc/reports/** (ANT, legacy **)");
        // A profile may set another: each is a reading.
        MatcherRequests.Inputs profiles = fallingBack(List.of(ANT_53), List.of(MVC_53), List.of(), List.of(),
                List.of(List.of(), List.<Part>of(new Text("/mvc"))));
        assertThat(denote(reports, profiles)).isEqualTo("oneof(/reports/** (PATH_PATTERN, trailing slash) | /mvc/reports/** (PATH_PATTERN, trailing slash))"
                + " else unmapped oneof(/reports/** (ANT, legacy **) | /mvc/reports/** (ANT, legacy **))");

        // servletPath("/app") after mvcMatchers(..): the modifier's argument, whatever the config files say.
        TraceStep.Follower<WebSecurityEffect> modifier = new TraceStep.Follower<>(4, Optional.of(new SecurityEffect.ServletPath(text("/app"))), "", AT);
        TraceStep.Follower<WebSecurityEffect> rule = new TraceStep.Follower<>(5, Optional.of(new SecurityEffect.Access("hasRole", List.of(text("ANALYST")))),
                "", AT);
        assertThat(denote(reports, servletPath, List.of(modifier, rule))).isEqualTo("/app/reports/** (PATH_PATTERN, trailing slash)"
                + " else unmapped /app/reports/** (ANT, legacy **)");
        // One the code doesn't fix is a hole.
        TraceStep.Follower<WebSecurityEffect> unfixed = new TraceStep.Follower<>(4, Optional.of(new SecurityEffect.ServletPath(new Val.Param(1,
                Optional.of("path")))), "", AT);
        assertThat(denote(reports, inputs(), List.of(unfixed))).isEqualTo("<?>/reports/** (PATH_PATTERN, trailing slash)"
                + " else unmapped <?>/reports/** (ANT, legacy **)");
    }

    /**
     * MvcRequestMatcher's fallback is a version fact. Against a handler's request (mapped) an MVC matcher reads the MVC
     * dialect exactly; against anything else, where the version falls back, both readings, as MVC_OR_ANT. So
     * {@code covers(mvc("/admin"), "/admin/")} isn't TRUE (as 5.3's MVC, which takes the trailing slash, would say) for a
     * request no handler maps: AntPathMatcher's {@code /admin} doesn't match {@code /admin/}.
     */
    @Test
    void mvcFallsBackToAntForARequestNoHandlerMaps() {
        RequestPattern mvc = MatcherRequests.denote(step(match(MatcherKind.MVC, Optional.empty(), text("/admin")), List.of()), inputs());
        RequestPattern mapping = RequestPattern.of("/admin", MVC_53).handlerMethods(List.of("GET")).asMapped();
        RequestPattern unmappedSlash = RequestPattern.of("/admin/", PathDialect.PATH_PATTERN);
        // A handler's request: the MVC dialect exactly, which takes the trailing slash.
        assertThat(RequestRelations.covers(mvc, mapping).value()).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.covers(mvc, RequestPattern.of("/admin/", MVC_53).asMapped()).value()).isEqualTo(Tri.TRUE);
        // Anything else: MVC says /admin/ matches, Ant says it doesn't: UNKNOWN, saying why.
        assertThat(RequestRelations.covers(mvc, unmappedSlash).value()).isEqualTo(Tri.UNKNOWN);
        assertThat(RequestRelations.covers(mvc, unmappedSlash).evidence()).extracting(e -> e.fact())
                .anySatisfy(fact -> assertThat(fact).startsWith("an MvcRequestMatcher matches a request no handler maps with AntPathMatcher"));
        // Where the two readings agree, the answer stands.
        assertThat(RequestRelations.covers(mvc, RequestPattern.of("/admin", PathDialect.ANT)).value()).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.overlaps(mvc, RequestPattern.of("/other/**", PathDialect.ANT)).value()).isEqualTo(Tri.FALSE);
        // Security 7 has no MvcRequestMatcher: a NONE row, and no unmapped reading.
        MatcherRequests.Inputs seven = new MatcherRequests.Inputs(List.of(PathDialect.ANT), List.of(PathDialect.PATH_PATTERN), List.of(), List.of(),
                List.of(List.of()), List.of(MvcMatcherFallbacks.Fallback.NONE));
        assertThat(denote(match(MatcherKind.MVC, Optional.empty(), text("/admin")), seven)).isEqualTo("/admin (PATH_PATTERN)");
        // No row (no Security version fact): read as falling back, the weaker reading.
        MatcherRequests.Inputs none = new MatcherRequests.Inputs(List.of(PathDialect.ANT), List.of(PathDialect.PATH_PATTERN), List.of(), List.of(),
                List.of(List.of()), List.of());
        assertThat(denote(match(MatcherKind.MVC, Optional.empty(), text("/admin")), none)).isEqualTo("/admin (PATH_PATTERN) else unmapped /admin (ANT)");
    }

    /** A chain's {@code SecurityMatcher} step at {@code index}, its receiver in {@code state}. */
    private static TraceStep<WebSecurityEffect> chainStep(int index, String state, String... patterns) {
        WebSecurityEffect effect = new SecurityEffect.SecurityMatcher(MatcherKind.ANT, java.util.Arrays.stream(patterns).map(MatcherRequestsTest::text).toList());
        return new TraceStep<>(StableId.of("trace", "chain", Integer.toString(index)), "httpSecurity", MethodRef.of(CONFIG, "chain", "()V"), AT, index,
                1, 0, "RECOGNISED", state, "requestMatchers", "", Optional.of(effect), "", AT, "", Optional.empty(), List.of());
    }

    private static String chain(List<TraceStep<WebSecurityEffect>> steps, int at) {
        RequestPattern pattern = MatcherRequests.chain(steps.get(at), List.copyOf(steps), each -> MatcherRequests.denote(each, inputs()));
        return pattern == null ? null : pattern.render();
    }

    /**
     * A chain's securityMatchers are one union, as Security builds one {@code OrRequestMatcher}.
     * {@code securityMatchers("/a/**", "/b/**")} against a mapping of {@code /a/x} and {@code /b/x} is covered by neither
     * step alone (FALSE); read step by step, a later chain could claim "some": a wrong TRUE.
     */
    @Test
    void aChainsSecurityMatchersAreOneUnion() {
        List<TraceStep<WebSecurityEffect>> configurer = List.of(chainStep(2, "MATCHERS", "/a/**"), chainStep(3, "MATCHERS", "/b/**"));
        RequestPattern mapping = RequestPattern.union(List.of(RequestPattern.of("/a/x", MVC_53), RequestPattern.of("/b/x", MVC_53))).asMapped();
        for (TraceStep<WebSecurityEffect> each : configurer) {
            assertThat(RequestRelations.covers(MatcherRequests.denote(each, inputs()), mapping).value()).as("one step alone").isEqualTo(Tri.FALSE);
        }
        assertThat(chain(configurer, 0)).isEqualTo("/a/**, /b/** (ANT, legacy **)").isEqualTo(chain(configurer, 1));
        RequestPattern union = MatcherRequests.chain(configurer.getFirst(), List.copyOf(configurer), each -> MatcherRequests.denote(each, inputs()));
        assertThat(RequestRelations.covers(union, mapping).value()).isEqualTo(Tri.TRUE);
        // securityMatcher(..) on HttpSecurity replaces the chain's matcher: the last one is what the chain matches.
        List<TraceStep<WebSecurityEffect>> replaced = List.of(chainStep(1, "HTTP", "/a/**"), chainStep(2, "HTTP", "/b/**"));
        assertThat(chain(replaced, 0)).isEqualTo("/b/** (ANT, legacy **)");
        // The configurer's list survives a replacement, and its next matcher makes the chain's the whole list again.
        List<TraceStep<WebSecurityEffect>> mixed = List.of(chainStep(1, "MATCHERS", "/a/**"), chainStep(2, "HTTP", "/c/**"),
                chainStep(3, "MATCHERS", "/b/**"));
        assertThat(chain(mixed, 1)).isEqualTo("/a/**, /b/** (ANT, legacy **)");
        // A receiver that may be either: which it did isn't known, so each step reads its own only.
        List<TraceStep<WebSecurityEffect>> unclear = List.of(chainStep(1, "HTTP|MATCHERS", "/a/**"), chainStep(2, "MATCHERS", "/b/**"));
        assertThat(chain(unclear, 0)).isEqualTo("/a/** (ANT, legacy **)");
        assertThat(chain(unclear, 1)).isEqualTo("/b/** (ANT, legacy **)");
    }

    /** REQUEST: as requestMatcherDefault's kind says. */
    @Test
    void requestReadsRequestMatcherDefault() {
        SecurityEffect.Match accounts = match(MatcherKind.REQUEST, Optional.empty(), text("/accounts/{username}/**"));
        assertThat(denote(accounts, inputs(row(DefaultMatcher.MVC, Basis.ASSUMED)))).isEqualTo("/accounts/{username}/** (PATH_PATTERN, trailing slash)"
                + " else unmapped /accounts/{username}/** (ANT, legacy **)");
        assertThat(denote(accounts, inputs(row(DefaultMatcher.ANT, Basis.CLASSPATH)))).isEqualTo("/accounts/{username}/** (ANT, legacy **)");
        assertThat(denote(accounts, inputs(row(DefaultMatcher.PATH_PATTERN, Basis.VERSION)))).isEqualTo("/accounts/{username}/** (PATH_PATTERN)");
        // Mvc for the DispatcherServlet's requests, Ant for the others', per request: Ant is the unmapped reading, not a
        // oneof(<MVC> | <ANT>) of two readings one of which holds for every request.
        assertThat(denote(accounts, inputs(row(DefaultMatcher.MVC_OR_ANT, Basis.DECLARED))))
                .isEqualTo("/accounts/{username}/** (PATH_PATTERN, trailing slash) else unmapped /accounts/{username}/** (ANT, legacy **)");
        // Within a servlet path, the MVC fallback is within it and the other servlets' Ant isn't: both are unmapped readings.
        MatcherRequests.Inputs servlet = fallingBack(List.of(ANT_53), List.of(MVC_53), List.of(MVC_53), List.of(row(DefaultMatcher.MVC_OR_ANT,
                Basis.DECLARED)), List.of(List.of(new Text("/app"))));
        assertThat(denote(accounts, servlet)).isEqualTo("/app/accounts/{username}/** (PATH_PATTERN, trailing slash) else unmapped "
                + "oneof(/app/accounts/{username}/** (ANT, legacy **) | /accounts/{username}/** (ANT, legacy **))");
        // A declared PathPatternRequestMatcher.Builder bean: its base path a hole, its parser any options.
        assertThat(denote(accounts, inputs(row(DefaultMatcher.PATH_PATTERN, Basis.DECLARED)))).startsWith("oneof(<?>/accounts/{username}/** (PATH_PATTERN) | ")
                .contains("<?>/accounts/{username}/** (PATH_PATTERN, trailing slash, case-insensitive))");
        // requestMatchers(String...) throws at startup: no matcher, so no value.
        assertThat(denote(accounts, inputs(row(DefaultMatcher.STARTUP_ERROR, Basis.DECLARED)))).isNull();
        assertThat(denote(accounts, inputs(row(DefaultMatcher.UNDETERMINED, Basis.DECLARED)))).isEqualTo("<?> (UNKNOWN)");
        assertThat(denote(accounts, inputs())).isEqualTo("<?> (UNKNOWN)");
        // requestMatchers(HttpMethod) alone is "/**" for that method.
        assertThat(denote(match(MatcherKind.REQUEST, Optional.of(method("GET"))), inputs(row(DefaultMatcher.PATH_PATTERN, Basis.VERSION))))
                .isEqualTo("GET /** (PATH_PATTERN)");
    }

    /** REGEX: the regex dialect; DISPATCHER_TYPE: every path on those dispatches; CUSTOM and UNDETERMINED: unknown. */
    @Test
    void regexDispatcherTypesAndUnknownMatchers() {
        assertThat(denote(match(MatcherKind.REGEX, Optional.empty(), text("/legacy-api/v[0-9]+/.*")), inputs())).isEqualTo("/legacy-api/v[0-9]+/.* (REGEX)");
        SecurityEffect.Match dispatch = match(MatcherKind.DISPATCHER_TYPE, Optional.empty(), constant(DISPATCHER_TYPE, "FORWARD"),
                constant(DISPATCHER_TYPE, "ERROR"));
        assertThat(denote(dispatch, inputs())).isEqualTo("/** on FORWARD,ERROR (PATH_PATTERN)");
        assertThat(denote(match(MatcherKind.DISPATCHER_TYPE, Optional.empty(), new Val.Param(0, Optional.of("type"))), inputs())).isEqualTo("<?> (UNKNOWN)");
        Val custom = construct("com.acme.InternalNetworkMatcher", "()V");
        assertThat(denote(objects(MatcherKind.CUSTOM, custom), inputs())).isEqualTo("<?> (UNKNOWN)");
        assertThat(denote(objects(MatcherKind.UNDETERMINED, new Val.Param(1, Optional.of("matcher"))), inputs())).isEqualTo("<?> (UNKNOWN)");
        assertThat(denote(new SecurityEffect.AnyRequest(), inputs())).isEqualTo("/** (PATH_PATTERN)");
    }

    /** An HTTP method the code doesn't fix can't limit the denotation: the whole of it is unknown. */
    @Test
    void anUnfixedHttpMethodIsUnknown() {
        assertThat(denote(match(MatcherKind.ANT, Optional.of(new Val.Param(0, Optional.of("method"))), text("/a")), inputs())).isEqualTo("<?> (UNKNOWN)");
    }

    /**
     * Matcher objects are read for what they were built with: Ant's and Regex's method and case flag, a
     * PathPatternRequestMatcher's builder, each object in its own dialect.
     */
    @Test
    void matcherObjectsAreReadForWhatTheyWereBuiltWith() {
        Val ant = construct(WEB + "util.matcher.AntPathRequestMatcher", "(Ljava/lang/String;Ljava/lang/String;Z)V", text("/health"), text("GET"),
                new Val.Const(0, JvmType.BOOLEAN));
        assertThat(denote(objects(MatcherKind.ANT, ant), inputs())).isEqualTo("GET /health (ANT, case-insensitive, legacy **)");
        Val regex = construct(WEB + "util.matcher.RegexRequestMatcher", "(Ljava/lang/String;Ljava/lang/String;)V", text("/v[0-9]+/.*"),
                new Val.Const(null, JvmType.of(TypeName.of("java.lang.String"))));
        assertThat(denote(objects(MatcherKind.REGEX, regex), inputs())).isEqualTo("/v[0-9]+/.* (REGEX)");
        // Different kinds in one requestMatchers(..): each in its own dialect, a union.
        assertThat(denote(objects(MatcherKind.UNDETERMINED, ant, regex), inputs()))
                .isEqualTo("GET /health (ANT, case-insensitive, legacy **); /v[0-9]+/.* (REGEX)");

        String matcher = "(Lorg/springframework/http/HttpMethod;Ljava/lang/String;)L" + PATH_PATTERN_MATCHER.binaryName().replace('.', '/') + ";";
        String builder = "L" + PATH_PATTERN_BUILDER.binaryName().replace('.', '/') + ";";
        Val defaults = call(PATH_PATTERN_MATCHER, "withDefaults", "()" + builder, Optional.empty());
        Val deleteItems = call(PATH_PATTERN_BUILDER, "matcher", matcher, Optional.of(defaults), method("DELETE"), text("/items/**"));
        assertThat(denote(objects(MatcherKind.PATH_PATTERN, deleteItems), inputs())).isEqualTo("DELETE /items/** (PATH_PATTERN)");
        Val based = call(PATH_PATTERN_BUILDER, "basePath", "(Ljava/lang/String;)" + builder, Optional.of(defaults), text("/api"));
        assertThat(denote(objects(MatcherKind.PATH_PATTERN, call(PATH_PATTERN_BUILDER, "matcher", matcher, Optional.of(based), method("GET"),
                text("/items"))), inputs())).isEqualTo("GET /api/items (PATH_PATTERN)");
        // A builder the trace can't see (a bean, a parameter): a hole for its base path, a reading per parser option.
        Val unseen = call(PATH_PATTERN_BUILDER, "matcher", matcher, Optional.of(new Val.Param(1, Optional.of("builder"))), method("GET"), text("/items"));
        assertThat(denote(objects(MatcherKind.PATH_PATTERN, unseen), inputs())).isEqualTo("oneof(GET <?>/items (PATH_PATTERN) | "
                + "GET <?>/items (PATH_PATTERN, trailing slash) | GET <?>/items (PATH_PATTERN, case-insensitive) | "
                + "GET <?>/items (PATH_PATTERN, trailing slash, case-insensitive))");
        Val pathPattern = call(PATH_PATTERN_MATCHER, "pathPattern", "(Ljava/lang/String;)L" + PATH_PATTERN_MATCHER.binaryName().replace('.', '/') + ";",
                Optional.empty(), text("/legacy-api/**"));
        assertThat(denote(new SecurityEffect.SecurityMatcher(MatcherKind.PATH_PATTERN, Optional.empty(), List.of(text("/legacy-api/**")), Optional.empty(),
                List.of(pathPattern)), inputs())).isEqualTo("/legacy-api/** (PATH_PATTERN)");
    }

    /** Reactive: pathMatchers(..) and the matcher objects read in WebFlux's dialect; anyExchange() every request. */
    @Test
    void reactiveMatchersReadWebFluxsDialect() {
        assertThat(denote(new ReactiveSecurityEffect.Match(MatcherKind.PATH_PATTERN, Optional.of(method("GET")), List.of(text("/api/public/**")),
                Optional.empty(), List.of()), inputs())).isEqualTo("GET /api/public/** (PATH_PATTERN, trailing slash)");
        TypeName matchers = TypeName.of(WEB + "server.util.matcher.ServerWebExchangeMatchers");
        String exchange = "L" + WEB.replace('.', '/') + "server/util/matcher/ServerWebExchangeMatcher;";
        Val api = call(matchers, "pathMatchers", "([Ljava/lang/String;)" + exchange, Optional.empty(), text("/api/**"));
        Val any = call(matchers, "anyExchange", "()" + exchange, Optional.empty());
        assertThat(denote(new ReactiveSecurityEffect.SecurityMatcher(MatcherKind.PATH_PATTERN, Optional.empty(), List.of(text("/api/**")), Optional.empty(),
                List.of(api)), inputs())).isEqualTo("/api/** (PATH_PATTERN, trailing slash)");
        assertThat(denote(new ReactiveSecurityEffect.SecurityMatcher(MatcherKind.UNDETERMINED, Optional.empty(), List.of(any), Optional.empty(),
                List.of(any)), inputs())).isEqualTo("/** (PATH_PATTERN)");
        Val web = construct(WEB + "server.util.matcher.PathPatternParserServerWebExchangeMatcher",
                "(Ljava/lang/String;Lorg/springframework/http/HttpMethod;)V", text("/web/**"), method("POST"));
        assertThat(denote(new ReactiveSecurityEffect.Match(MatcherKind.PATH_PATTERN, Optional.of(method("POST")), List.of(text("/web/**")), Optional.empty(),
                List.of(web)), inputs())).isEqualTo("POST /web/** (PATH_PATTERN, trailing slash)");
        assertThat(denote(new ReactiveSecurityEffect.AnyRequest(), inputs())).isEqualTo("/** (PATH_PATTERN)");
    }

    /**
     * Calls a rule was resolved past, made on what its matcher returned, may have changed the matcher: a hole before its
     * patterns, a regex unknown. A chain's securityMatcher hands on HttpSecurity, which such calls don't change it on.
     */
    @Test
    void callsReadPastAfterAMatcherMayHaveChangedIt() {
        TraceStep.Follower<WebSecurityEffect> rule = new TraceStep.Follower<>(5, Optional.of(new SecurityEffect.Access("hasRole", List.of(text("A")))),
                "audit", AT);
        assertThat(denote(match(MatcherKind.ANT, Optional.empty(), text("/a/**")), inputs(), List.of(rule))).isEqualTo("<?>/a/** (ANT, legacy **)");
        assertThat(denote(match(MatcherKind.REGEX, Optional.empty(), text("/a/.*")), inputs(), List.of(rule))).isEqualTo("<?> (UNKNOWN)");
        assertThat(denote(new SecurityEffect.SecurityMatcher(MatcherKind.ANT, List.of(text("/secure/**"))), inputs(), List.of(rule)))
                .isEqualTo("/secure/** (ANT, legacy **)");
    }

    /** What the readings give the relations: every request covers anything; an unknown matcher settles nothing. */
    @Test
    void theRelationsReadTheDenotationsSoundly() {
        RequestPattern every = MatcherRequests.denote(step(new SecurityEffect.AnyRequest(), List.of()), inputs());
        RequestPattern status = MatcherRequests.denote(step(match(MatcherKind.REQUEST, Optional.of(method("GET")), text("/status")), List.of()),
                inputs(row(DefaultMatcher.PATH_PATTERN, Basis.VERSION)));
        RequestPattern unknown = MatcherRequests.denote(step(objects(MatcherKind.CUSTOM, construct("com.acme.Custom", "()V")), List.of()), inputs());
        assertThat(RequestRelations.covers(every, status).value()).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.covers(status, every).value()).isEqualTo(Tri.FALSE);
        assertThat(RequestRelations.covers(unknown, status).value()).isEqualTo(Tri.UNKNOWN);
        assertThat(RequestRelations.overlaps(unknown, status).value()).isEqualTo(Tri.UNKNOWN);
        // A handler mapping for GET also answers HEAD, which ignoring GET /status doesn't: it overlaps, and doesn't cover.
        RequestPattern mapping = RequestPattern.of("/status", PathDialect.PATH_PATTERN).handlerMethods(List.of("GET"));
        assertThat(RequestRelations.covers(status, mapping).value()).isEqualTo(Tri.FALSE);
        assertThat(RequestRelations.overlaps(status, mapping).value()).isEqualTo(Tri.TRUE);
    }

    // ---- On the fixtures ----

    /** The version fact on the fixtures (javap: 5.7.11 and 6.5.11 fall back to AntPathMatcher; 7.2.0 has no MvcRequestMatcher). */
    @ParameterizedTest
    @FixtureSource
    void mvcMatcherFallbackIsAVersionFact(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            String rows = Queries.run("fallback", "with domain spring { from mvcMatcherFallback f select f.fallback }", scan.scan()).results()
                    .getLast().render();
            assertThat(rows).contains("-- 1 row").contains(fixture.name().equals("boot-4.2") ? "\nNONE\n" : "\nANT\n");
        }
    }

    /**
     * {@code covers}, {@code overlaps} and {@code moreSpecific} with an argument that has no value give UNKNOWN, saying
     * which, and the statement doesn't fail. An {@code Access} step has no {@code request}. Java behaves the same.
     */
    @ParameterizedTest
    @FixtureSource
    void aRelationOnAMissingRequestIsUnknown(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            String text = "with domain spring { from trace a, trace b where a.grammar == \"httpSecurity\" and a.kind == \"Access\""
                    + " and b.grammar == \"httpSecurity\" and b.root == a.root and b.kind == \"SecurityMatcher\""
                    + " select a.request, b.request, covers(b.request, a.request), overlaps(a.request, b.request), moreSpecific(b.request, a.request) }";
            String rendered = Queries.run("missing", text, scan.scan()).results().getLast().render();
            assertThat(rendered).doesNotContain("FAILED").contains("covers: its second argument has no value")
                    .contains("overlaps: its first argument has no value").contains("moreSpecific: its second argument has no value");
            var a = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("a");
            var b = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("b");
            var rows = from(a, b).where(a.get(TraceStep.KIND).eq("Access").and(b.get(TraceStep.ROOT).eq(a.get(TraceStep.ROOT)))
                            .and(b.get(TraceStep.KIND).eq("SecurityMatcher")))
                    .select(a.get(MatcherRequests.REQUEST), b.get(MatcherRequests.REQUEST),
                            WebFunctions.COVERS.call(b.get(MatcherRequests.REQUEST), a.get(MatcherRequests.REQUEST)))
                    .rows(scan.scan());
            assertThat(rows).isNotEmpty().allSatisfy(row -> {
                assertThat(row.value().third()).isEqualTo(Tri.UNKNOWN);
                assertThat(row.evidence()).extracting(e -> e.fact()).contains("covers: its second argument has no value");
            });
        }
    }

    /**
     * {@code ignoring()} is one union across every {@code WebSecurityCustomizer}, so an {@code Ignore} step's
     * {@code request} is every ignore's, as a chain's {@code securityMatcher}s are one.
     * {@code fixture.security.ignoredunion} ignores GET {@code /ignored-union/status} in one customizer and HEAD in
     * another: together they take every request of the GET mapping. Neither covers it alone; read step by step,
     * {@code ignoredAll} would be FALSE and a chain said to handle some of it: a wrong TRUE.
     */
    @ParameterizedTest
    @FixtureSource
    void ignoringIsOneUnion(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            String text = "import def ignoredAll, handled from \"security-endpoints.query\"\n"
                    + "with domain spring { from handler h select h.method, h.request, ignoredAll(h.request), handled(h) }";
            String row = Queries.run("union", text, scan.scan(), QueryFile.LIBRARY).results().getLast().render().lines()
                    .filter(line -> line.startsWith("fixture.security.ignoredunion.IgnoredUnionController#status()")).findFirst().orElseThrow();
            assertThat(row).endsWith("| TRUE | FALSE");
            // Each Ignore step reads the union, in Java too.
            var i = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("i");
            List<RequestPattern> ignores = from(i).where(i.get(TraceStep.KIND).eq("Ignore")).select(i.get(MatcherRequests.REQUEST)).run(scan.scan()).rows()
                    .stream().map(each -> each.first()).distinct().toList();
            assertThat(ignores).singleElement().satisfies(union -> assertThat(union.render()).contains("GET /ignored-union/status")
                    .contains("HEAD /ignored-union/status").contains("/static/**"));
        }
        // An ignore Spring may not register (a @Profile("dev") customizer) doesn't surely join the union: GET
        // /maybe-ignored/status is ignored for sure and HEAD only under the profile, so whether the ignores take every
        // request of the GET mapping isn't known. Reading the union of all in every step would give a wrong TRUE. Every
        // step reads the statement's assumptions, the same for all: with none, the sure GET only, or every ignore that may
        // run (ignoredmaybe's HEAD, loneconditional's and ignoredtogether's, each @Profile("dev")), so each of the 5 steps
        // (ignoredtogether's two among them) covers the mapping UNKNOWN, and ignoredAll is UNKNOWN.
        try (FixtureScan findings = FixtureScan.of(fixture, "findings")) {
            String text = "import def ignoredAll from \"security-endpoints.query\"\n"
                    + "with domain spring { from handler h, trace i where i.grammar == \"httpSecurity\" and i.kind == \"Ignore\""
                    + " select h.method, i.method, covers(i.request, h.request), ignoredAll(h.request) }";
            List<String> rows = Queries.run("maybe", text, findings.scan(), QueryFile.LIBRARY).results().getLast().render().lines()
                    .filter(line -> line.startsWith("fixture.findings.ignoredmaybe.MaybeIgnoredController#status()")).toList();
            assertThat(rows).hasSize(5).allSatisfy(line -> assertThat(line).endsWith("| UNKNOWN | UNKNOWN"));
        }
    }

    /** security-requests.query per generation: every matcher's request, and links that check it. */
    @ParameterizedTest
    @FixtureSource
    void securityRequestsMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/security-requests/" + fixture.name() + ".txt", QueryFile.run(scan, "security-requests.query"));
        }
    }

    /**
     * Java reads {@code request} on the union of both stacks as text does, and joins through spring.web's
     * {@code covers}: every rule under a chain's securityMatcher, with the same tree, text and result.
     */
    @ParameterizedTest
    @FixtureSource
    void javaReadsTheRequestAsTextDoes(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Var<TraceStep<? extends WebSecurityEffect>> c = GrammarFacts.TRACE
                    .of(WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR, ServerHttpSecurityGrammar.GRAMMAR)).as("c");
            Var<TraceStep<? extends WebSecurityEffect>> m = GrammarFacts.TRACE
                    .of(WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR, ServerHttpSecurityGrammar.GRAMMAR)).as("m");
            Query<Row3<RequestPattern, RequestPattern, Tri>> inside = from(c, m)
                    .where(c.get(TraceStep.KIND).eq("SecurityMatcher").and(m.get(TraceStep.ROOT).eq(c.get(TraceStep.ROOT)))
                            .and(m.get(TraceStep.KIND).eq("Match")))
                    .select(c.get(MatcherRequests.REQUEST), m.get(MatcherRequests.REQUEST),
                            WebFunctions.COVERS.call(c.get(MatcherRequests.REQUEST), m.get(MatcherRequests.REQUEST)));
            String union = "(%1$s.grammar == \"httpSecurity\" or %1$s.grammar == \"serverHttpSecurity\")";
            String text = "with domain spring {\n    from trace c, trace m\n    where " + union.formatted("c") + " and " + union.formatted("m")
                    + " and c.kind == \"SecurityMatcher\" and m.root == c.root and m.kind == \"Match\"\n"
                    + "    select c.request, m.request, covers(c.request, m.request)\n}\n";
            assertThat(inside.toText()).isEqualTo(text);
            assertThat(Queries.parse(inside.toText())).isEqualTo(inside.document());
            assertThat(inside.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            // The dispatcher-type rule is inside /dispatch/** for some requests only: FORWARD and ERROR dispatches of any path.
            assertThat(inside.rows(scan.scan())).filteredOn(row -> row.value().second().render().contains("on FORWARD,ERROR"))
                    .singleElement().satisfies(row -> assertThat(row.value().third()).isEqualTo(Tri.FALSE));
        }
    }
}
