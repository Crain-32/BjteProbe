package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row3;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Build;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Filter;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Nest;
import dev.crain.bjteprobe.spring.grammar.RouterEffect.Route;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The router grammars: two of one family, their steps on fixtures, and the family's attributes in both DSLs. */
class RouterGrammarTest {
    @Test
    void theTwoStacksAreGrammarsOfOneFamily() {
        assertThat(GrammarFacts.GRAMMARS).contains(RouterGrammar.WEBMVC, RouterGrammar.WEBFLUX);
        assertThat(GrammarFacts.FAMILIES).contains(RouterEffect.family());
        assertThat(RouterEffect.family().members()).containsExactly(RouterGrammar.WEBMVC.variant(), RouterGrammar.WEBFLUX.variant());
        assertThat(RouterEffect.family().ownAttributes()).extracting(Attr::name).containsExactly("predicate", "patterns", "httpMethods", "handler");
        assertThat(RouterGrammar.WEBMVC.tracing()).isNotEmpty();
        assertThat(HttpSecurityGrammar.GRAMMAR.tracing()).as("the other grammars trace every method").isEmpty();
    }

    /** The builder: path(..) with a Consumer, nest(..), path(..) with a Supplier, a filter read past, build(). */
    @Test
    void theBuildersStepsAreItsCalls() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-3.5"), true)) {
            Trace<RouterState, RouterEffect> trace = Traces.all(scan.facts(), RouterGrammar.WEBMVC).stream()
                    .filter(each -> each.method().name().equals("orderRoutes")).findFirst().orElseThrow();
            List<String> kinds = trace.steps().stream().map(step -> step.effect().map(RouterEffect::kind).orElse(step.outcome().name())).toList();
            assertThat(kinds).containsExactly("ROOT", "Nest", "Route", "Route", "Route", "Nest", "Route", "Nest", "Route", "Filter", "Build");
            // The Consumer lambda's routes are one level deeper; the Supplier's static route() is a chain of its own.
            assertThat(trace.steps().get(2).depth()).isEqualTo(1);
            assertThat(trace.steps().get(8).outcome()).isEqualTo(Trace.Outcome.ROOT);
            assertThat(trace.steps().get(8).depth()).isEqualTo(1);
            assertThat(trace.partialChains()).isEmpty();
            assertThat(trace.effects()).filteredOn(Route.class::isInstance).hasSize(5);
            assertThat(trace.effects()).filteredOn(Nest.class::isInstance).hasSize(3);
            assertThat(trace.effects()).filteredOn(Filter.class::isInstance).hasSize(1);
            assertThat(trace.effects()).filteredOn(Build.class::isInstance).hasSize(1);
        }
    }

    /** Text and Java read the family's attributes alike, on a union of the two grammars. */
    @Test
    void javaReadsTheRouterStepsAsTextDoes() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-3.5"), true)) {
            Var<TraceStep<? extends RouterEffect>> s = GrammarFacts.TRACE.of(RouterEffect.union(RouterGrammar.WEBMVC, RouterGrammar.WEBFLUX)).as("s");
            Query<Row3<String, List<String>, MethodRef>> routes = from(s).where(s.get(TraceStep.KIND).eq("Route"))
                    .select(s.get(RouterEffect.PREDICATE), s.get(RouterEffect.HTTP_METHODS), s.get(RouterEffect.HANDLER));
            String text = """
                    with domain spring {
                        from trace s
                        where (s.grammar == "webMvcFn" or s.grammar == "webFluxFn") and s.kind == "Route"
                        select s.predicate, s.httpMethods, s.handler
                    }
                    """;
            assertThat(routes.toText()).isEqualTo(text);
            assertThat(Queries.parse(routes.toText())).isEqualTo(routes.document());
            assertThat(routes.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            assertThat(routes.rows(scan.scan())).extracting(row -> row.value().first())
                    .contains("GET(\"/public/routes/{id}\")", "path(\"/internal/**\").negate().and(method(DELETE))");
        }
    }
}
