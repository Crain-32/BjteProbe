package dev.crain.bjteprobe.spring.flow;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * {@code flow}'s routes and waypoints on each fixture's route application ({@code fixture.route}), as
 * {@code queries/routes.query} asks: a row per route, its {@code route} and {@code legs}, waypoints ({@code through})
 * as methods and as call sites, recursion labelled, the Java DSL alike, and a timeout keeping the routes found.
 */
class RoutesTest {
    private static final TypeRef ORDER = TypeRef.named("fixture.route.Order");
    private static final TypeRef SERVICE = TypeRef.named("fixture.route.OrderService");
    private static final TypeRef REPOSITORY = TypeRef.named("fixture.route.OrderRepository");
    private static final TypeRef CONTROLLER = TypeRef.named("fixture.route.OrderController");
    private static final String READS = "(from method m where m.owner == fixture.route.OrderRepository select m)";

    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            Queries.release(scan.scan());
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void routesQueriesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "route");
        Golden.assertMatches("queries/routes/" + fixture.name() + "-route.txt", QueryFile.run(scan, "routes.query"));
    }

    /** The same file on the main application, which has no fixture.route: every statement finds nothing there. */
    @ParameterizedTest
    @FixtureSource
    void routesQueriesOnTheMainApplicationMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/routes/" + fixture.name() + ".txt", QueryFile.run(scan, "routes.query", java.util.Set.of("LITERAL_CLASS_ABSENT")));
    }

    /** Two routes between the same ends are two rows; recursion is read going round once, and says so. */
    @ParameterizedTest
    @FixtureSource
    void aRowPerRouteAndRecursionLabelled(Fixture fixture) {
        scan = FixtureScan.of(fixture, "route");
        Result all = Queries.run("t", "with domain spring { from (flow fixture.route.Order#total source " + READS
                + " sink fixture.route.OrderController#either(..) return) f select f.route }", scan.scan()).results().getFirst();
        assertThat(((Result.Table) all).rows()).hasSize(2);
        Result recursive = Queries.run("t", "with domain spring { flow fixture.route.Order#total source fixture.route.OrderRepository#findById(..) "
                + "sink fixture.route.OrderController#ping(..) return }", scan.scan()).results().getFirst();
        assertThat(recursive.render()).contains("[RECURSIVE: OrderService#ping ↔ OrderService#pong]");
        Result walk = Queries.run("t", "with domain spring { flow fixture.route.Order#total source fixture.route.OrderRepository#findById(..) "
                + "sink fixture.route.OrderController#walk(..) return }", scan.scan()).results().getFirst();
        assertThat(walk.render()).contains("[RECURSIVE: OrderService#walk]");
    }

    /** Java's through and throughCalls build the tree the text does, print to text that parses to it, and answer alike. */
    @ParameterizedTest
    @FixtureSource
    void javaWaypointsAreTheText(Fixture fixture) {
        scan = FixtureScan.of(fixture, "route");
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Query<Row1<CallSite>> cachedCall = from(m, c).where(m.subtypeOf(CONTROLLER.method("cached"))
                .and(c.get(CodeTypes.CALL_TARGET).subtypeOf(SERVICE.method("cached")))).select(c);
        Query<FlowRow> java = Flow.of(ORDER.field("total")).source(REPOSITORY.method("findById")).through(SERVICE.method("cached"))
                .throughCalls(cachedCall).sinkReturn(CONTROLLER.method("cached")).query();
        String text = "with domain spring { flow fixture.route.Order#total source fixture.route.OrderRepository#findById(..) "
                + "through fixture.route.OrderService#cached(..) "
                + "through (from method m, m.calls c where m == fixture.route.OrderController#cached(..) and c.target == fixture.route.OrderService#cached(..) select c) "
                + "sink fixture.route.OrderController#cached(..) return }";
        assertThat(java.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(java.toText())).isEqualTo(java.document());
        Result answered = java.evaluate(scan.scan());
        assertThat(answered.render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getFirst().render());
        assertThat(((Result.Table) answered).rows()).hasSize(1);
    }

    /**
     * Java's named waypoints and alternatives are the text's: {@code or} at least one, {@code and} in order, each name
     * selected beside the flow's variable, UNKNOWN on a row whose route took the other alternative.
     */
    @ParameterizedTest
    @FixtureSource
    void javaNamedWaypointsAreTheText(Fixture fixture) {
        scan = FixtureScan.of(fixture, "route");
        Waypoint cached = Waypoint.method(SERVICE.method("cached")).as("cached");
        Waypoint walked = Waypoint.method(SERVICE.method("walk")).as("walked");
        Var<MethodRef> h = CodeFacts.METHOD.as("h");
        Query<Row1<MethodRef>> handlers = from(h).where(h.subtypeOf(CONTROLLER.method("cached")).or(h.subtypeOf(CONTROLLER.method("walk"))))
                .select(h);
        Var<FlowRow> f = Flow.of(ORDER.field("total")).source(REPOSITORY.method("findById")).through(cached.or(walked)).sinkReturn(handlers)
                .as("f");
        var java = from(f).select(f.get(FlowRow.END), cached.call(), walked.call());
        String text = "with domain spring { from (flow fixture.route.Order#total source fixture.route.OrderRepository#findById(..) "
                + "through fixture.route.OrderService#cached(..) as cached or through fixture.route.OrderService#walk(..) as walked "
                + "sink (from method h where h == fixture.route.OrderController#cached(..) or h == fixture.route.OrderController#walk(..) select h) "
                + "return) f select f.end, cached, walked }";
        assertThat(java.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(java.toText())).isEqualTo(java.document());
        Result answered = java.evaluate(scan.scan());
        assertThat(answered.render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getFirst().render());
        // OrderController#cached's route, and OrderController#walk's two: straight out of OrderService#walk, and round its
        // recursion once, where the waypoint is first crossed at walk's call of itself.
        assertThat(((Result.Table) answered).rows()).hasSize(3);
        assertThat(answered.render()).contains("f.r.OrderService#walk:42 -> f.r.OrderService#walk(Long, int)");
        assertThat(answered.render()).contains("because the route crossed no call at waypoint walked: it took another alternative")
                .contains("because the route crossed no call at waypoint cached: it took another alternative");

        Waypoint inOrder = Waypoint.method(SERVICE.method("cached")).as("first").and(Waypoint.method(SERVICE.method("cached")));
        assertThat(Flow.of(ORDER.field("total")).through(inOrder).sinkReturn(CONTROLLER.method("cached")).node())
                .isEqualTo(Flow.of(ORDER.field("total")).through(Waypoint.method(SERVICE.method("cached")).as("first"))
                        .through(SERVICE.method("cached")).sinkReturn(CONTROLLER.method("cached")).node());
    }

    /** A timeout keeps the routes found before it, shortest first, partial with TIMEOUT: never fewer rows said complete. */
    @Test
    void aTimeoutKeepsTheRoutesFound() {
        assumeThat(Cancellation.injectable()).as("needs -Dbjteprobe.cancellation.inject=true").isTrue();
        scan = FixtureScan.of(Fixtures.named("boot-4.2"), "route");
        String text = "with domain spring { from (flow fixture.route.Order#total source " + READS
                + " sink (from handler h where writesBody(h) select h.method) return) f select f.end, f.route }";
        Result.Table whole = (Result.Table) Queries.run("t", text, scan.scan()).results().getFirst();
        assertThat(whole.rows()).hasSizeGreaterThan(3);
        boolean cut = false;
        for (long checks = 1; checks < 4_000; checks += 3) {
            Queries.release(scan.scan());
            Cancellation.injectTimeoutAfter(checks);
            Result.Table part = (Result.Table) Queries.run("t", text, scan.scan()).results().getFirst();
            Cancellation.injectAfter(0);
            if (part.diagnostics().stream().noneMatch(diagnostic -> diagnostic.code().equals("TIMEOUT"))) {
                // The check that timed out came before the statement armed its deadline, or after the flow finished.
                assertThat(part.rows()).isEqualTo(whole.rows());
                if (cut) {
                    break;
                }
                continue;
            }
            cut = true;
            assertThat(part.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(whole.rows()).containsAll(part.rows());
        }
        assertThat(cut).isTrue();
    }
}
