package dev.crain.bjteprobe.spring.flow;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A flow through a chain of 1000 calls ({@code fixture.deep}'s generated {@code Chain#deep}) answers as one through a
 * chain of 3 ({@code Chain#shallow}) does: on the test's thread, and through the Java API on a caller's thread whose
 * stack holds far fewer summaries than the chain is long. Summaries nest no deeper than the thread's stack holds, and
 * the search starts again from where it got to, so the stack never ends the statement.
 */
class DeepChainFlowTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            Queries.release(scan.scan());
            scan.close();
        }
    }

    private static String flow(String endpoint) {
        return "with domain spring { from (flow fixture.deep.Account#secret source fixture.deep.AccountRepository#findById(..) "
                + "sink fixture.deep.DeepController#" + endpoint + "(..) return) f select f.start, f.kind }";
    }

    /** The two chains' rows, rendered with the endpoint's name made the same, and each statement's completeness. */
    private List<String> deepAndShallow() {
        Result deep = Queries.run("t", flow("deep"), scan.scan()).results().getFirst();
        Result shallow = Queries.run("t", flow("shallow"), scan.scan()).results().getFirst();
        // A plain statement after them reads as usual.
        Result after = Queries.run("t", "from method m where m.owner == fixture.deep.Chain and m.name == \"d999\" select m",
                scan.scan()).results().getFirst();
        assertThat(((Result.Table) after).rows()).hasSize(1);
        return List.of(deep.completeness() + " " + ((Result.Table) deep).rows().size(),
                shallow.completeness() + " " + ((Result.Table) shallow).rows().size(),
                body(deep).replace("#deep", "#ENDPOINT"), body(shallow).replace("#shallow", "#ENDPOINT"));
    }

    /**
     * A result's text without its statement, whose sink differs, and with the chain's last method, where the evidence
     * says the value was read, named alike.
     */
    private static String body(Result result) {
        String text = result.render();
        return text.substring(text.indexOf("\n-- ")).replaceAll("@Chain#[ds]\\d+@L\\d+", "@Chain#LAST");
    }

    @ParameterizedTest
    @FixtureSource
    void aChainOf1000CallsAnswersAsAChainOf3(Fixture fixture) {
        scan = FixtureScan.of(fixture, "deep");
        List<String> read = deepAndShallow();
        assertThat(read.get(0)).isEqualTo(Completeness.COMPLETE + " 1");
        assertThat(read.get(1)).isEqualTo(Completeness.COMPLETE + " 1");
        assertThat(read.get(2)).isEqualTo(read.get(3));
    }

    /**
     * A recursion cycle whose summaries don't settle ({@code Loop}'s 8 methods) leaves the calls inside it unanswered:
     * a flow the source's result may reach only through them is partial, with {@code SUMMARY_CYCLE}, never a complete
     * empty answer, also where the route must cross a method of the cycle. Other flows stay complete.
     */
    @ParameterizedTest
    @FixtureSource
    void aFlowThroughACycleThatDoesntSettleIsPartial(Fixture fixture) {
        scan = FixtureScan.of(fixture, "deep");

        String waypoint = flow("loop").replace(" sink ", " through fixture.deep.Loop#l3(..) sink ");
        Result through = Queries.run("t", waypoint, scan.scan()).results().getFirst();
        Result loop = Queries.run("t", flow("loop"), scan.scan()).results().getFirst();
        Result shallow = Queries.run("t", flow("shallow"), scan.scan()).results().getFirst();

        for (Result result : List.of(through, loop)) {
            assertThat(result.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(result.render()).contains("SUMMARY_CYCLE");
        }
        assertThat(shallow.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(shallow.render()).doesNotContain("SUMMARY_CYCLE");
    }

    /** The same through the Java API, on a thread of the caller's with a 512 KiB stack. */
    @ParameterizedTest
    @FixtureSource
    void onACallersThreadWithASmallStack(Fixture fixture) throws InterruptedException {
        scan = FixtureScan.of(fixture, "deep");
        AtomicReference<Object> outcome = new AtomicReference<>();
        Thread small = new Thread(null, () -> {
            try {
                outcome.set(deepAndShallow());
            } catch (Throwable failed) {
                outcome.set(failed);
            }
        }, "caller with a 512 KiB stack", 512L << 10);
        small.start();
        small.join();
        if (outcome.get() instanceof Throwable failed) {
            throw new AssertionError(failed);
        }
        @SuppressWarnings("unchecked")
        List<String> read = (List<String>) outcome.get();
        assertThat(read.get(0)).isEqualTo(Completeness.COMPLETE + " 1");
        assertThat(read.get(1)).isEqualTo(Completeness.COMPLETE + " 1");
        assertThat(read.get(2)).isEqualTo(read.get(3));
    }
}
