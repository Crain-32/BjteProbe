package dev.crain.bjteprobe.spring.web;

import static dev.crain.bjteprobe.query.dsl.Def1.param;
import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.codequery.Parameter;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.dsl.Dsl;
import dev.crain.bjteprobe.query.dsl.Exists2;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.flow.Proxies;
import dev.crain.bjteprobe.spring.grammar.GrammarFacts;
import dev.crain.bjteprobe.spring.grammar.HttpSecurityGrammar;
import dev.crain.bjteprobe.spring.grammar.ServerHttpSecurityGrammar;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.spring.security.MatcherRequests;
import dev.crain.bjteprobe.spring.web.Bindings.Binding;
import dev.crain.bjteprobe.spring.web.Handler.Stack;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The endpoint query files in Java: the main statements of endpoints.query, security-endpoints.query and
 * security-findings.query, written with the Java DSL, give the trees and results of their text. Each text below is the
 * file's statement as written there (checked against the file, whitespace aside), so the two DSLs stay aligned. "The
 * first chain" is here too: {@code Dsl.lt} compares registrations, a partial order.
 */
class EndpointQueriesJavaTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /**
     * "The first chain": whether chain x comes before chain y in Spring's order, with {@code <} on the
     * {@code BeanRegistration} partial order and {@code exists(x)} for "x is PriorityOrdered".
     */
    static final Exists2<Bean, Bean> CHAIN_BEFORE = Def.exists("chainBefore", param("x", Bean.TYPE), param("y", Bean.TYPE), (x, y) -> {
        Var<Bean> z = BeanFacts.BEAN.as("z");
        return from(z).where(z.eq(x).and(Dsl.lt(BeanFacts.PRIORITY_ORDERED.call(x), BeanFacts.PRIORITY_ORDERED.call(y))
                .or(Dsl.exists(BeanFacts.PRIORITY_ORDERED.call(x)).and(Dsl.exists(BeanFacts.ORDER.call(y))))
                .or(Dsl.lt(BeanFacts.ORDER.call(x), BeanFacts.ORDER.call(y)))
                .or(BeanFacts.PRIORITY_ORDERED.call(x).eq(BeanFacts.PRIORITY_ORDERED.call(y)).or(BeanFacts.ORDER.call(x).eq(BeanFacts.ORDER.call(y)))
                        .and(Dsl.lt(BeanFacts.REGISTERED.call(x), BeanFacts.REGISTERED.call(y))))));
    });

    /** The first rule: a matcher before m in its chain covers every request of r. */
    static final Exists2<TraceStep<?>, RequestPattern> EARLIER_RULE_COVERS = Def.exists("earlierRuleCovers",
            param("m", TraceStep.TYPE), param("r", RequestPattern.TYPE), (m, r) -> {
                Var<TraceStep<? extends WebSecurityEffect>> x = webSecurity("x");
                return from(x).where(x.get(TraceStep.ROOT).eq(m.get(TraceStep.ROOT))
                        .and(x.get(TraceStep.KIND).eq("Match").or(x.get(TraceStep.KIND).eq("AnyRequest")))
                        .and(Dsl.lt(x.get(TraceStep.INDEX), m.get(TraceStep.INDEX)))
                        .and(WebFunctions.COVERS.call(x.get(MatcherRequests.REQUEST), r)));
            });

    /** endpoints.query: every endpoint, "any method" apart from a list, and its body type. */
    @ParameterizedTest
    @FixtureSource
    void javaListsEndpointsAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Query<?> endpoints = from(h)
                .select(h.get(Handler.KIND), h.get(Handler.STACK), h.get(Handler.HANDLER_TYPE), h.get(Handler.METHOD),
                        h.get(Handler.PATTERNS), h.get(Handler.HTTP_METHODS), Dsl.size(h.get(Handler.HTTP_METHODS)).eq(0L), h.get(Handler.REQUEST),
                        Responses.WRITES_BODY.call(h), Responses.RESPONSE_TYPE.callOrUnknown(h))
                .orderedBy(h.get(Handler.STACK), h.get(Handler.METHOD), h.get(Handler.SOURCE));
        assertSame("endpoints.query", endpoints, """
                from handler h
                select h.kind, h.stack, h.type, h.method, h.patterns, h.httpMethods, size(h.httpMethods) == 0, h.request, writesBody(h),
                    !responseType(h)
                orderedBy h.stack, h.method, h.source
                """);
        assertThat(endpoints.rows(scan.scan())).isNotEmpty();
    }

    /** endpoints.query: where each route is declared, h.definedIn. */
    @ParameterizedTest
    @FixtureSource
    void javaFindsWhereRoutesAreDeclaredAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Query<?> declared = from(h)
                .where(h.get(Handler.KIND).eq(Handler.Kind.FUNCTIONAL))
                .select(h.get(Handler.METHOD), h.get(Handler.REQUEST), h.get(Handler.DEFINED_IN))
                .orderedBy(h.get(Handler.SOURCE));
        assertSame("endpoints.query", declared, """
                from handler h
                where h.kind == "FUNCTIONAL"
                select h.method, h.request, h.definedIn
                orderedBy h.source
                """);
        assertThat(declared.rows(scan.scan())).isNotEmpty();
    }

    /** endpoints.query: the request body's type, a statement of its own (no optional join). */
    @ParameterizedTest
    @FixtureSource
    void javaFindsRequestBodiesAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Var<Parameter> p = h.get(Handler.METHOD).get(CodeTypes.PARAMETERS).as("p");
        Query<?> bodies = from(h, p)
                .where(Bindings.BINDING.call(p).eq(Binding.REQUEST_BODY))
                .select(h.get(Handler.METHOD), h.get(Handler.REQUEST), p.get(CodeTypes.PARAMETER_INDEX), p.get(CodeTypes.PARAMETER_TYPE))
                .orderedBy(h.get(Handler.METHOD), p.get(CodeTypes.PARAMETER_INDEX));
        assertSame("endpoints.query", bodies, """
                from handler h, h.method.parameters p
                where binding(p) == "REQUEST_BODY"
                select h.method, h.request, p.index, p.type
                orderedBy h.method, p.index
                """);
        assertThat(bodies.rows(scan.scan())).isNotEmpty();
    }

    /** endpoints.query: a handler's calls through a proxy, with the advice around each. */
    @ParameterizedTest
    @FixtureSource
    void javaFollowsProxiedCallsAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Var<CallSite> c = h.get(Handler.METHOD).get(CodeTypes.CALLS).as("c");
        Query<?> proxied = from(h, c)
                .where(c.get(CodeTypes.CALL_TARGET).get(CodeTypes.METHOD_OWNER).get(CodeTypes.ORIGIN).eq("APPLICATION")
                        .and(c.get(CodeTypes.RECEIVER).ne(CallSite.Receiver.THIS)).and(Proxies.PROXIED.call(c)))
                .select(Term.string("PROXIED"), h.get(Handler.METHOD), c.get(CodeTypes.CALL_TARGET), c.get(CodeTypes.RECEIVER),
                        Proxies.TARGETS.call(c), Proxies.ADVICE.call(c))
                .orderedBy(h.get(Handler.METHOD), c.get(CodeTypes.CALL_LOCATION));
        assertSame("endpoints.query", proxied, """
                from handler h, h.method.calls c
                where c.target.owner.origin == "APPLICATION" and c.receiver != "THIS" and proxied(c)
                select "PROXIED", h.method, c.target, c.receiver, targets(c), advice(c)
                orderedBy h.method, c.location
                """);
        assertThat(proxied.rows(scan.scan())).isNotEmpty();
    }

    /** security-endpoints.query: a GET mapping's HEAD, which a GET-only matcher meets without covering. */
    @ParameterizedTest
    @FixtureSource
    void javaFindsHeadAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Var<TraceStep<? extends WebSecurityEffect>> s = webSecurity("s");
        Term<RequestPattern> request = s.get(MatcherRequests.REQUEST);
        Query<?> head = from(h, s)
                .where(s.get(TraceStep.KIND).eq("Match").or(s.get(TraceStep.KIND).eq("SecurityMatcher")).or(s.get(TraceStep.KIND).eq("Ignore"))
                        .and(s.get(TraceStep.GRAMMAR).eq("httpSecurity").and(h.get(Handler.STACK).eq(Stack.SERVLET))
                                .or(s.get(TraceStep.GRAMMAR).eq("serverHttpSecurity").and(h.get(Handler.STACK).eq(Stack.REACTIVE))))
                        .and(s.get(WebSecurityEffect.MATCHER_KIND).ne(MatcherKind.DISPATCHER_TYPE))
                        .and(Dsl.in("HEAD", h.get(Handler.REQUEST).get(RequestPattern.METHODS)))
                        .and(h.get(Handler.REQUEST).get(RequestPattern.EXACT)).and(request.get(RequestPattern.EXACT))
                        .and(WebFunctions.OVERLAPS.call(request, h.get(Handler.REQUEST)))
                        .and(WebFunctions.COVERS.call(request, h.get(Handler.REQUEST)).not()))
                .select(h.get(Handler.METHOD), h.get(Handler.REQUEST), s.get(TraceStep.KIND), request)
                .orderedBy(h.get(Handler.METHOD), s.get(TraceStep.LOCATION));
        assertSame("security-endpoints.query", head, """
                from handler h, trace s
                where (s.grammar == "httpSecurity" or s.grammar == "serverHttpSecurity")
                    and (s.kind == "Match" or s.kind == "SecurityMatcher" or s.kind == "Ignore")
                    and (s.grammar == "httpSecurity" and h.stack == "SERVLET" or s.grammar == "serverHttpSecurity" and h.stack == "REACTIVE")
                    and s.matcherKind != "DISPATCHER_TYPE" and "HEAD" in h.request.methods and h.request.exact and s.request.exact
                    and overlaps(s.request, h.request) and not covers(s.request, h.request)
                select h.method, h.request, s.kind, s.request
                orderedBy h.method, s.location
                """);
        // ignoring().requestMatchers(GET, "/status") meets GET,HEAD /status without covering it, in every generation.
        assertThat(head.rows(scan.scan())).isNotEmpty();
    }

    /**
     * "The first rule" (security-endpoints.query's earlierRuleCovers, a definition with exists and {@code <}), and the
     * finding over it (security-findings.query's "rules an earlier rule covers", here inside each chain, without the
     * chain's bean): 3.5 and 4.2's /accounts/{username}/** covers /accounts/billing/**.
     */
    @ParameterizedTest
    @FixtureSource
    void javaFindsTheFirstRuleAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Handler> h = Handlers.HANDLER.as("h");
        Var<TraceStep<? extends WebSecurityEffect>> m = webSecurity("m");
        Query<?> first = from(h, m)
                .where(m.get(TraceStep.KIND).eq("Match").and(h.get(Handler.STACK).eq(Stack.SERVLET))
                        .and(WebFunctions.OVERLAPS.call(m.get(MatcherRequests.REQUEST), h.get(Handler.REQUEST)))
                        .and(EARLIER_RULE_COVERS.call(m, h.get(Handler.REQUEST)).not()))
                .select(h.get(Handler.METHOD), m.get(TraceStep.METHOD), m.get(MatcherRequests.REQUEST));
        assertSame("security-endpoints.query", EARLIER_RULE_COVERS, """
                def earlierRuleCovers(m: TraceStep, r: RequestPattern) = exists trace x
                    where (x.grammar == "httpSecurity" or x.grammar == "serverHttpSecurity") and x.root == m.root
                        and (x.kind == "Match" or x.kind == "AnyRequest") and x.index < m.index and covers(x.request, r)
                """);
        assertSame(first, """
                def earlierRuleCovers(m: TraceStep, r: RequestPattern) = exists trace x
                    where (x.grammar == "httpSecurity" or x.grammar == "serverHttpSecurity") and x.root == m.root
                        and (x.kind == "Match" or x.kind == "AnyRequest") and x.index < m.index and covers(x.request, r)
                from handler h, trace m
                where (m.grammar == "httpSecurity" or m.grammar == "serverHttpSecurity") and m.kind == "Match" and h.stack == "SERVLET"
                    and overlaps(m.request, h.request) and not earlierRuleCovers(m, h.request)
                select h.method, m.method, m.request
                """);
        assertThat(first.rows(scan.scan())).isNotEmpty();

        Var<TraceStep<? extends WebSecurityEffect>> e = webSecurity("e");
        Var<TraceStep<? extends WebSecurityEffect>> later = webSecurity("m");
        Query<?> shadowed = from(e, later)
                .where(e.get(TraceStep.KIND).eq("Match").and(later.get(TraceStep.ROOT).eq(e.get(TraceStep.ROOT)))
                        .and(later.get(TraceStep.KIND).eq("Match")).and(Dsl.lt(e.get(TraceStep.INDEX), later.get(TraceStep.INDEX)))
                        .and(WebFunctions.COVERS.call(e.get(MatcherRequests.REQUEST), later.get(MatcherRequests.REQUEST))))
                .select(e.get(TraceStep.METHOD), e.get(MatcherRequests.REQUEST), later.get(MatcherRequests.REQUEST));
        assertSame(shadowed, """
                from trace e, trace m
                where (e.grammar == "httpSecurity" or e.grammar == "serverHttpSecurity")
                    and (m.grammar == "httpSecurity" or m.grammar == "serverHttpSecurity") and e.kind == "Match"
                    and m.root == e.root and m.kind == "Match" and e.index < m.index and covers(e.request, m.request)
                select e.method, e.request, m.request
                """);
        List<String> rows = shadowed.rows(scan.scan()).stream().filter(row -> row.truth().isTrue()).map(row -> row.value().toString()).toList();
        if (fixture.name().equals("boot-2.7")) {
            assertThat(rows).noneMatch(row -> row.contains("billing"));
        } else {
            assertThat(rows).anyMatch(row -> row.contains("/accounts/{username}/**") && row.contains("/accounts/billing/**"));
        }
    }

    /**
     * "The first chain" in Java: chainBefore, with {@code <} on registrations, prints as the file's text and gives its
     * result. The narrowed step passes to a definition's TraceStep parameter with no cast (above).
     */
    @ParameterizedTest
    @FixtureSource
    void javaOrdersChainsAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        assertSame("security-endpoints.query", CHAIN_BEFORE, """
                def chainBefore(x: Bean, y: Bean) = exists bean z
                    where z == x and (priorityOrdered(x) < priorityOrdered(y)
                        or exists(priorityOrdered(x)) and exists(order(y))
                        or order(x) < order(y)
                        or (priorityOrdered(x) == priorityOrdered(y) or order(x) == order(y)) and registered(x) < registered(y))
                """);
        Var<Bean> a = BeanFacts.BEAN.as("a");
        Var<Bean> b = BeanFacts.BEAN.as("b");
        Query<?> before = from(a, b).where(a.get(Bean.NAME).eq("apiChain").and(b.get(Bean.NAME).eq("webChain"))
                        .and(Dsl.contains(a.get(Bean.FACTORY_METHOD), "AuthChainsConfig#")).and(Dsl.contains(b.get(Bean.FACTORY_METHOD), "AuthChainsConfig#")))
                .select(a.get(Bean.NAME), b.get(Bean.NAME), CHAIN_BEFORE.call(a, b), CHAIN_BEFORE.call(b, a));
        assertSame(before, """
                def chainBefore(x: Bean, y: Bean) = exists bean z
                    where z == x and (priorityOrdered(x) < priorityOrdered(y)
                        or exists(priorityOrdered(x)) and exists(order(y))
                        or order(x) < order(y)
                        or (priorityOrdered(x) == priorityOrdered(y) or order(x) == order(y)) and registered(x) < registered(y))
                from bean a, bean b
                where a.name == "apiChain" and b.name == "webChain" and contains(a.factoryMethod, "AuthChainsConfig#")
                    and contains(b.factoryMethod, "AuthChainsConfig#")
                select a.name, b.name, chainBefore(a, b), chainBefore(b, a)
                """);
        // AuthChainsConfig#apiChain is @Order(3), webChain @Order(5): TRUE one way and FALSE the other, in every
        // generation.
        assertThat(before.rows(scan.scan())).extracting(row -> row.value().toString())
                .containsExactly("Row4[first=apiChain, second=webChain, third=TRUE, fourth=FALSE]");
    }

    private static Var<TraceStep<? extends WebSecurityEffect>> webSecurity(String name) {
        return GrammarFacts.TRACE.of(WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR, ServerHttpSecurityGrammar.GRAMMAR)).as(name);
    }

    /** The same tree and result as the text inside the domain, and the text is the named file's, whitespace aside. */
    private void assertSame(String file, Query<?> query, String text) {
        // Each definition and the statement on its own: the file has comments between them.
        for (String part : text.split("\n(?=def |from )")) {
            assertThat(normalise(QueryFile.text(file))).contains(normalise(part));
        }
        assertSame(query, text);
    }

    /** A definition prints as the text, and the text is the named file's, whitespace aside. */
    private void assertSame(String file, Exists2<?, ?> definition, String text) {
        assertThat(normalise(QueryFile.text(file))).contains(normalise(text));
        assertThat(normalise(Printer.print(definition.definition()))).isEqualTo(normalise(text));
    }

    private void assertSame(Query<?> query, String text) {
        String wrapped = "with domain spring { " + text + " }";
        assertThat(query.document()).isEqualTo(Queries.parse(wrapped));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", wrapped, scan.scan()).results().getLast().render());
    }

    private static String normalise(String text) {
        return text.replaceAll("\\s+", " ").trim();
    }
}
