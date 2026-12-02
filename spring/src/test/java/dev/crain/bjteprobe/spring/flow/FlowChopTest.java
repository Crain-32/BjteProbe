package dev.crain.bjteprobe.spring.flow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.dataflow.FlowSearch;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * {@code flow} analyses as the top level only the methods between its ends (the chop on the call graph): a sourced flow
 * analyses fewer methods than the application has, and one whose source nothing calls analyses none and is complete.
 * The answers are those of a search over every method (the goldens).
 */
class FlowChopTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            Queries.release(scan.scan());
            scan.close();
        }
    }

    private Result run(String flow) {
        return Queries.run("t", "with domain spring { " + flow + " }", scan.scan()).results().getLast();
    }

    @ParameterizedTest
    @FixtureSource
    void aSourcedFlowAnalysesItsChopOnly(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        // The call graph under the domain reads targets(c), whose call-site index analyses every method once.
        long before = FlowSearch.indexedByThisThread();
        run("from method m, m.calls c where m == fixture.proxies.OrderService#place(..) select targets(c)");
        long every = FlowSearch.indexedByThisThread() - before;

        before = FlowSearch.indexedByThisThread();
        Result sourced = run("flow fixture.proxies.Order#total source fixture.proxies.OrderRepository#findAll(..) "
                + "sink (from handler h where writesBody(h) select h.method) return");
        long chop = FlowSearch.indexedByThisThread() - before;

        assertThat(sourced.render()).contains("fixture.proxies.OrderController#list");
        assertThat(chop).isPositive().isLessThan(every);
    }

    @ParameterizedTest
    @FixtureSource
    void aSourceNothingCallsAnalysesNothing(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        run("from method m, m.calls c where m == fixture.proxies.OrderService#place(..) select targets(c)");

        long before = FlowSearch.indexedByThisThread();
        Result result = run("flow fixture.proxies.Order#total source fixture.proxies.OrderController#list(..)");

        assertThat(FlowSearch.indexedByThisThread() - before).isZero();
        assertThat(result.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(result.render()).contains("-- 0 rows, complete");
    }
}
