package dev.crain.bjteprobe.spring.web;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.JvmType;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.FieldRef;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Resolved;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.dataflow.Val;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.grammar.RoutePredicate;
import dev.crain.bjteprobe.spring.grammar.RouterGrammar;
import dev.crain.bjteprobe.spring.grammar.Traces;
import dev.crain.bjteprobe.spring.vocabulary.SpringWebFn;
import dev.crain.bjteprobe.spring.web.FunctionalHandlers.Alt;
import dev.crain.bjteprobe.spring.web.FunctionalHandlers.Denotation;
import dev.crain.bjteprobe.spring.web.Handler.Kind;
import dev.crain.bjteprobe.spring.web.Handler.Stack;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Router functions: the FUNCTIONAL {@code handler} rows of the fixtures' RouterFunction beans, servlet
 * ({@code fixture.routers}) and reactive ({@code fixture.webflux.routers}), at the fixtures' versions (Framework 5.3.31,
 * 6.2.19, 7.1.0); what a predicate denotes; and the vocabulary's version boundaries.
 */
class FunctionalHandlersTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /**
     * Each route's patterns, by the method that handles it and its patterns' text, in row order; each route is one row
     * (a route chained onto a built router, build().andRoute(..), isn't the builder's as well).
     */
    private static Map<String, Handler> routes(FixtureScan scan) {
        Map<String, Handler> routes = new LinkedHashMap<>();
        for (Handler handler : scan.relation(Handlers.HANDLER).values()) {
            if (handler.kind() == Kind.FUNCTIONAL) {
                String key = String.join(",", handler.httpMethods()) + " " + String.join(",", handler.patterns());
                assertThat(routes.put(key, handler)).as("one row for " + key).isNull();
            }
        }
        return routes;
    }

    @ParameterizedTest
    @FixtureSource
    void theServletRoutesAreRowsWithTheirNestsPrefixes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Map<String, Handler> routes = routes(scan);
        List<String> expected = new java.util.ArrayList<>(List.of("GET /orders/{id}", "POST /orders/**", "GET /orders", "GET /orders-text",
                "GET /catalog/items", "GET /public/routes/{id}", "POST,PUT /admin/routes", "DELETE /<?>", "GET /v2/orders", "GET /v2/search",
                // fixture.routedcalls: a handler calling a @Transactional service.
                "POST /routed/orders/{id}",
                // RouterConfig#chainedRoutes: routes chained onto a built router.
                "GET /chained/built", "GET /chained/and-route", "GET /chained/and", "GET /chained/nest/inner", "GET /chained/and-other"));
        if (fixture.bootMajor() == 4) {
            expected.add(3, "GET /orders/latest");
        }
        assertThat(routes.keySet()).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(routes.values()).allSatisfy(route -> {
            assertThat(route.stack()).isEqualTo(Stack.SERVLET);
            assertThat(route.bean().name()).isIn("orderRoutes", "staticRoutes", "routedOrders", "chainedRoutes");
            // Always the PathPattern dialect: MVC's router functions parse with a PathPatternParser whatever MVC matches with.
            assertThat(route.request().alternatives()).allSatisfy(alternative -> assertThat(alternative.dialect().kind())
                    .isEqualTo(PathDialect.Kind.PATH_PATTERN));
            assertThat(route.request().alternatives().getFirst().dialect().trailingSlash()).isEqualTo(fixture.bootMajor() == 2);
        });
        // A method reference names its target; a lambda its own method, whose enclosing method wrote it.
        assertThat(routes.get("GET /orders/{id}").method().render()).isEqualTo("fixture.routers.OrderHandler#get(Lorg/springframework/web/servlet/function/ServerRequest;)Lorg/springframework/web/servlet/function/ServerResponse;");
        assertThat(routes.get("GET /orders-text").method().name()).startsWith("lambda$orderRoutes$");
        assertThat(routes.get("GET /orders-text").type()).isEqualTo(TypeName.of("fixture.routers.RouterConfig"));
        // The conditions a predicate adds, which the request's method and path don't show.
        assertThat(routes.get("POST /orders/**").consumes()).containsExactly("application/json");
        assertThat(routes.get("GET /orders").produces()).containsExactly("application/json");
        assertThat(routes.get("GET /orders-text").produces()).containsExactly("text/plain");
        assertThat(routes.get("GET /v2/search").params()).containsExactly("q=all");
        if (fixture.bootMajor() == 4) {
            assertThat(routes.get("GET /orders/latest").version()).isEqualTo("1.1");
        }
        // A negated path is at most every path: a hole, so the request isn't exact.
        assertThat(routes.get("DELETE /<?>").request().exact()).isFalse();
        assertThat(routes.values().stream().filter(route -> !route.request().exact())).hasSize(1);
    }

    /** A functional GET is GET alone: RequestPredicates' method predicate adds no HEAD, as a mapping's GET does. */
    @ParameterizedTest
    @FixtureSource
    void aFunctionalGetAnswersNoHead(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Handler route = routes(scan).get("GET /public/routes/{id}");
        assertThat(route.request().alternatives().getFirst().methods()).containsExactly("GET");
        RequestPattern head = RequestPattern.of("/public/routes/1", PathDialect.PATH_PATTERN).methods(List.of("HEAD"));
        assertThat(RequestRelations.overlaps(head, route.request()).value()).isEqualTo(Tri.FALSE);
    }

    /** FilterChainSecurityConfig's rules reach the routes as the fixture says: /public/** for sure, POST /admin/** only the POST. */
    @ParameterizedTest
    @FixtureSource
    void theSecurityRulesReachTheRoutes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Map<String, Handler> routes = routes(scan);
        RequestPattern publicRule = RequestPattern.of("/public/**", PathDialect.PATH_PATTERN);
        RequestPattern adminRule = RequestPattern.of("/admin/**", PathDialect.PATH_PATTERN).methods(List.of("POST"));
        assertThat(RequestRelations.covers(publicRule, routes.get("GET /public/routes/{id}").request()).value()).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.covers(adminRule, routes.get("POST,PUT /admin/routes").request()).value()).isEqualTo(Tri.FALSE);
        assertThat(RequestRelations.overlaps(adminRule, routes.get("POST,PUT /admin/routes").request()).value()).isEqualTo(Tri.TRUE);
        // The negated route's path is a hole: whether /public/** covers it isn't known, never a wrong FALSE.
        assertThat(RequestRelations.overlaps(publicRule, routes.get("DELETE /<?>").request()).value()).isEqualTo(Tri.UNKNOWN);
    }

    /**
     * A functional handler's parameters aren't bound by argument resolvers, so {@code binding(p)} is UNKNOWN with no
     * value, saying so, and never the catch-all resolver's answer for a type no resolver takes
     * ({@code MODEL_ATTRIBUTE}, TRUE), which would be wrong.
     */
    @ParameterizedTest
    @FixtureSource
    void aFunctionalHandlersParametersAreNotBound(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        String text = "with domain spring { from handler h, h.method.parameters p where h.kind == \"FUNCTIONAL\" select h.method, p.index, binding(p) }";
        String rows = dev.crain.bjteprobe.query.Queries.run("functional", text, scan.scan()).results().getLast().render();
        assertThat(rows).contains("fixture.routers.OrderHandler#get(").doesNotContain("MODEL_ATTRIBUTE").doesNotContain("| TRUE");
        assertThat(rows.lines().filter(line -> line.startsWith("fixture.")).toList()).isNotEmpty()
                .allSatisfy(line -> assertThat(line).endsWith("| UNKNOWN  [UNKNOWN]"));
        assertThat(rows).contains("because a functional handler isn't invoked through argument resolvers: fixture.routers.OrderHandler#get(");
        // An annotated handler's parameters are bound.
        String annotated = dev.crain.bjteprobe.query.Queries.run("annotated", "with domain spring { from handler h, h.method.parameters p"
                + " where h.kind == \"ANNOTATED\" and binding(p) == \"PATH_VARIABLE\" select h.method }", scan.scan()).results().getLast().render();
        assertThat(annotated).doesNotContain("-- 0 rows");
    }

    /**
     * A route's request is mapped where {@code routerFunctionsMatchable} says WebMvc.fn's {@code RouterFunctionMapping}
     * is a {@code MatchableHandlerMapping} (javap: 6.0.17 to 6.0.23, 6.1.4 to 7.0.11), so an MVC matcher reads it in
     * MVC's dialect only, as an annotated handler's. Framework 6.2.19 (boot-3.5) is; 5.3.31 (boot-2.7) and 7.1.0
     * (boot-4.2) aren't. On 3.5, MVC {@code /public/{*rest}} (Ant reads {@code {*rest}} as one segment) covers
     * {@code GET /public/routes/{id}}; read unmapped, with the Ant fallback, it would be UNKNOWN.
     */
    @ParameterizedTest
    @FixtureSource
    void aRouteIsMappedWhereRouterFunctionMappingIsMatchable(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        boolean matchable = fixture.name().equals("boot-3.5");
        String rows = dev.crain.bjteprobe.query.Queries.run("matchable", "with domain spring { from routerFunctionsMatchable f select f.matchable }",
                scan.scan()).results().getLast().render();
        assertThat(rows).contains("-- 1 row").contains(matchable ? "\nTRUE\n" : "\nFALSE\n");
        Handler route = routes(scan).get("GET /public/routes/{id}");
        assertThat(route.request().mapped()).isEqualTo(matchable);
        if (matchable) {
            RequestPattern mvc = RequestPattern.of("/public/{*rest}", PathDialect.PATH_PATTERN).unmappedAs(RequestPattern.of("/public/{*rest}", PathDialect.ANT));
            assertThat(RequestRelations.covers(mvc, route.request()).value()).isEqualTo(Tri.TRUE);
            assertThat(RequestRelations.covers(mvc, new RequestPattern(route.request().readings(), route.request().unmapped(), false)).value()).as("read unmapped")
                    .isEqualTo(Tri.UNKNOWN);
        }
        // The reactive stack has no MvcRequestMatcher: its routes aren't marked.
        try (FixtureScan reactive = FixtureScan.of(fixture, "reactive")) {
            assertThat(routes(reactive).values()).allSatisfy(each -> assertThat(each.request().mapped()).isFalse());
        }
    }

    /**
     * {@code h.definedIn} is the method whose code declares the route. {@code h.method} is the method that runs, a
     * lambda's own; {@code h.definedIn} is the {@code @Bean} router method for a lambda and a method reference alike,
     * with no walk through {@code h.method.enclosing} (for {@code GET /orders-text} that walk is two hops, through
     * {@code lambda$orderRoutes$1}); for an annotated handler it is the handler method. Java reads the same.
     */
    @ParameterizedTest
    @FixtureSource
    void definedInIsTheMethodThatDeclaresTheRoute(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Map<String, Handler> routes = routes(scan);
        assertThat(render(routes.get("DELETE /<?>").definedIn())).isEqualTo("fixture.routers.RouterConfig#staticRoutes(fixture.routers.OrderHandler)");
        assertThat(render(routes.get("DELETE /<?>").method())).startsWith("fixture.routers.RouterConfig#lambda$staticRoutes$");
        assertThat(render(routes.get("GET /orders-text").definedIn())).isEqualTo("fixture.routers.RouterConfig#orderRoutes(fixture.routers.OrderHandler)");
        assertThat(render(routes.get("GET /orders-text").method())).startsWith("fixture.routers.RouterConfig#lambda$orderRoutes$");
        assertThat(render(routes.get("GET /public/routes/{id}").definedIn())).isEqualTo("fixture.routers.RouterConfig#staticRoutes(fixture.routers.OrderHandler)");
        assertThat(render(routes.get("GET /public/routes/{id}").method())).isEqualTo("fixture.routers.OrderHandler#get(" + serverRequest(fixture) + ")");
        // Every route has one, none a lambda's; an annotated handler's is its method.
        assertThat(routes.values()).allSatisfy(route -> assertThat(render(route.definedIn())).doesNotContain("lambda$"));
        assertThat(scan.relation(Handlers.HANDLER).values()).filteredOn(handler -> handler.kind() == Kind.ANNOTATED).isNotEmpty()
                .allSatisfy(handler -> assertThat(handler.definedIn()).isEqualTo(handler.method()));
        // Text and Java.
        String text = "with domain spring { from handler h where h.kind == \"FUNCTIONAL\" and h.method.synthetic select h.request, h.method, h.definedIn }";
        String rows = dev.crain.bjteprobe.query.Queries.run("definedIn", text, scan.scan()).results().getLast().render();
        assertThat(rows).contains("| fixture.routers.RouterConfig#orderRoutes(fixture.routers.OrderHandler)")
                .contains("| fixture.routers.RouterConfig#staticRoutes(fixture.routers.OrderHandler)");
        var h = Handlers.HANDLER.as("h");
        var java = dev.crain.bjteprobe.query.dsl.Settings.inheritAndOverride().domain("spring").call(() -> dev.crain.bjteprobe.query.dsl.Dsl.from(h)
                .where(h.get(Handler.KIND).eq(Kind.FUNCTIONAL).and(h.get(Handler.METHOD).get(dev.crain.bjteprobe.codequery.CodeTypes.METHOD_SYNTHETIC)))
                .select(h.get(Handler.REQUEST), h.get(Handler.METHOD), h.get(Handler.DEFINED_IN)));
        assertThat(java.evaluate(scan.scan()).render()).isEqualTo(rows);
    }

    private static String render(dev.crain.bjteprobe.code.MethodRef method) {
        return method == null ? "null" : dev.crain.bjteprobe.codequery.CodeTypes.render(method);
    }

    private static String serverRequest(Fixture fixture) {
        return "org.springframework.web.servlet.function.ServerRequest";
    }

    /** WebFlux's routes, in the reactive application: addPathPrefix's /rx-api doesn't apply to them. */
    @ParameterizedTest
    @FixtureSource
    void theReactiveRoutesAreRowsOfTheirOwnScan(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reactive");
        Map<String, Handler> routes = routes(scan);
        assertThat(routes.keySet()).containsExactlyInAnyOrder("GET /rx-orders/{id}", "POST /rx-orders/**", "GET /rx-orders-json", "GET /rx-ping",
                "GET /rx-static/items", "GET /rx-static/search", "DELETE /rx-items/{id}", "GET /rx-chained/built", "GET /rx-chained/and-route",
                "GET /rx-chained/nest/{*rest}");
        assertThat(routes.values()).allSatisfy(route -> assertThat(route.stack()).isEqualTo(Stack.REACTIVE));
        // accept(TEXT_PLAIN).negate() asks for a header, not a path: the request stays exact.
        assertThat(routes.get("DELETE /rx-items/{id}").request().exact()).isTrue();
        assertThat(routes.get("GET /rx-static/search").params()).containsExactly("q=all");
        assertThat(Traces.all(scan.facts(), RouterGrammar.WEBMVC)).isEmpty();
    }

    /** A scan whose methods name no router function traces nothing under the router grammars: they cost it nothing. */
    @Test
    void aScanWithNoRouterFunctionTracesNothing() {
        scan = FixtureScan.of(Fixtures.named("boot-2.7"), "noparams");
        assertThat(Traces.all(scan.facts(), RouterGrammar.WEBMVC)).isEmpty();
        assertThat(Traces.all(scan.facts(), RouterGrammar.WEBFLUX)).isEmpty();
        assertThat(scan.relation(Handlers.HANDLER).values()).noneMatch(handler -> handler.kind() == Kind.FUNCTIONAL);
    }

    /** The vocabulary's boundaries: 7.0's version(..) predicate, 6.2's resource(..). */
    @Test
    void theVocabularyFollowsTheVersions() {
        Map<String, Resolved.How> version = new LinkedHashMap<>();
        Map<String, Integer> resources = new LinkedHashMap<>();
        for (String name : List.of("boot-2.7", "boot-3.5", "boot-4.2")) {
            try (FixtureScan each = FixtureScan.of(Fixtures.named(name), true)) {
                version.put(name, each.scan().vocabulary().resolve(SpringWebFn.MVC.version).how());
                resources.put(name, each.scan().vocabulary().resolve(SpringWebFn.WEBFLUX.builderResources).names().size());
            }
        }
        assertThat(version).containsEntry("boot-2.7", Resolved.How.ABSENT).containsEntry("boot-3.5", Resolved.How.ABSENT)
                .doesNotContainEntry("boot-4.2", Resolved.How.ABSENT);
        assertThat(resources).containsEntry("boot-2.7", 1).containsEntry("boot-3.5", 2).containsEntry("boot-4.2", 2);
    }

    // ---- What a predicate denotes ----

    private static final Location HERE = Location.NOWHERE;

    private static List<Alt> denote(List<RoutePredicate> nests, RoutePredicate predicate) {
        return Denotation.of(nests, predicate, HERE, null);
    }

    private static RoutePredicate path(String pattern) {
        return new RoutePredicate.Path(Val.Const.of(pattern));
    }

    private static RoutePredicate verb(String method, String pattern) {
        return new RoutePredicate.Verb(method, Optional.ofNullable(pattern).map(Val.Const::of));
    }

    private static String text(Alt alt) {
        return alt.methods().map(methods -> String.join(",", methods)).orElse("*") + " " + MappingPaths.text(alt.pathOrAll())
                + (alt.inexact() ? " (inexact)" : "");
    }

    @Test
    void andMeetsMethodsAndPaths() {
        assertThat(denote(List.of(), new RoutePredicate.And(verb("GET", "/a"), new RoutePredicate.Accept(List.of()))).stream().map(
                FunctionalHandlersTest::text)).containsExactly("GET /a");
        // Two different paths at once: at most the first, past its literal start a hole.
        assertThat(denote(List.of(), new RoutePredicate.And(path("/a/b/{id}"), path("/a/**"))).stream().map(FunctionalHandlersTest::text))
                .containsExactly("* /a/b/<?> (inexact)");
        // Two methods no request has at once: the alternative matches nothing.
        assertThat(denote(List.of(), new RoutePredicate.And(verb("GET", "/a"), verb("POST", null)))).isEmpty();
    }

    @Test
    void orIsEachAlternative() {
        assertThat(denote(List.of(), new RoutePredicate.Or(verb("GET", "/a"), verb("POST", "/b"))).stream().map(FunctionalHandlersTest::text))
                .containsExactly("GET /a", "POST /b");
    }

    @Test
    void negateIsExactOnlyForConditionsTheRequestDoesntShow() {
        assertThat(denote(List.of(), new RoutePredicate.Not(path("/internal/**"))).stream().map(FunctionalHandlersTest::text))
                .containsExactly("* /<?> (inexact)");
        Val json = new Val.Static(new FieldRef(TypeName.of("org.springframework.http.MediaType"), "APPLICATION_JSON",
                JvmType.of(TypeName.of("org.springframework.http.MediaType"))));
        assertThat(denote(List.of(), new RoutePredicate.Not(new RoutePredicate.Accept(List.of(json)))).stream().map(FunctionalHandlersTest::text))
                .containsExactly("* /**");
        assertThat(denote(List.of(), new RoutePredicate.Not(new RoutePredicate.Not(path("/a")))).stream().map(FunctionalHandlersTest::text))
                .containsExactly("* /<?> (inexact)");
    }

    @Test
    void anUnreadPredicateIsAtMostEveryRequestNeverNone() {
        Val custom = new Val.Param(1, Optional.of("predicate"));
        List<Alt> alone = denote(List.of(), new RoutePredicate.Unread(custom));
        assertThat(alone.stream().map(FunctionalHandlersTest::text)).containsExactly("* /<?> (inexact)");
        List<Alt> and = denote(List.of(), new RoutePredicate.And(verb("GET", "/api/items/{id}"), new RoutePredicate.Unread(custom)));
        assertThat(and.stream().map(FunctionalHandlersTest::text)).containsExactly("GET /api/items/<?> (inexact)");
        RequestPattern request = RequestPattern.of(and.getFirst().pathOrAll(), PathDialect.PATH_PATTERN).methods(List.of("GET"));
        assertThat(RequestRelations.covers(RequestPattern.of("/api/**", PathDialect.PATH_PATTERN), request).value()).isEqualTo(Tri.TRUE);
        assertThat(RequestRelations.covers(RequestPattern.of("/api/items/1", PathDialect.PATH_PATTERN), request).value()).isEqualTo(Tri.UNKNOWN);
        assertThat(RequestRelations.overlaps(RequestPattern.of("/other/**", PathDialect.PATH_PATTERN), request).value()).isEqualTo(Tri.FALSE);
    }

    @Test
    void aNestsPathPrefixesItsRoutes() {
        assertThat(denote(List.of(path("/api"), path("/v2")), verb("GET", "/items")).stream().map(FunctionalHandlersTest::text))
                .containsExactly("GET /api/v2/items");
        // A route with no path is every path under the nest's; an empty pattern the nest's path itself.
        assertThat(denote(List.of(path("/api")), verb("POST", null)).stream().map(FunctionalHandlersTest::text)).containsExactly("POST /api/**");
        assertThat(denote(List.of(path("/api")), verb("GET", "")).stream().map(FunctionalHandlersTest::text)).containsExactly("GET /api");
        // A nest's method limits its routes' too; a pattern without a leading slash gets one, as initFullPathPattern adds.
        assertThat(denote(List.of(verb("GET", "/api")), path("items")).stream().map(FunctionalHandlersTest::text)).containsExactly("GET /api/items");
        assertThat(denote(List.of(verb("GET", "/api")), verb("POST", "/items"))).isEmpty();
        assertThat(Set.copyOf(denote(List.of(), path("${base}/x")).stream().map(FunctionalHandlersTest::text).toList()))
                .as("a placeholder is text: RequestPredicates.path doesn't resolve it").containsExactly("* /${base}/x");
    }
}
