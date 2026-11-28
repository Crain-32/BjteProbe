package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/**
 * Definition calls and subqueries run once per statement for each set of values they read, and later calls replay
 * the first. The golden {@code eval/memo.txt} holds what running every call again gives, so memoising must not change it.
 */
class MemoTest {
    private final Scan scan = TestSchema.scan();

    @Test
    void memoisedCallsGiveWhatRunningThemAgainGave() {
        Queries.Ran ran = Queries.run("memo.query", ParserTest.resource("eval/memo.query"), scan);
        assertThat(ran.warnings()).isEmpty();
        Golden.assertMatches("eval/memo.txt", ran.results().stream().map(Result::render).collect(Collectors.joining("\n")));
    }

    /** Ten routes call {@code covering("/a/b")}: its body, which calls {@code coversAll} once per route, runs once. */
    @Test
    void aRepeatedCallRunsItsBodyOnce() {
        int before = TestSchema.COVERS_ALL_CALLS.get();
        Result.Table table = (Result.Table) Queries.run("t", """
                with domain sample.routes {
                    def covering(p: String) = from route r where coversAll(r.text, p) select r.text
                    from route s, covering("/a/b") c select s.text, c
                }""", scan).results().getLast();
        assertThat(TestSchema.COVERS_ALL_CALLS.get() - before).isEqualTo(10);
        assertThat(table.rows()).hasSize(10 * 4);
    }

    /** The replayed call still makes the statement as partial as the first made it, and reports its diagnostics. */
    @Test
    void aReplayedCallKeepsItsCompletenessAndDiagnostics() {
        Result.Table table = (Result.Table) Queries.run("t", """
                def inGroup(g: String) = from piece p where p.group == g select p.name
                from item a, inGroup("b") n select a.name, n""", scan).results().getLast();
        assertThat(table.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(table.diagnostics()).extracting(diagnostic -> diagnostic.code()).containsExactly("PIECES_LOST");
        assertThat(table.rows()).hasSize(3);
    }
}
