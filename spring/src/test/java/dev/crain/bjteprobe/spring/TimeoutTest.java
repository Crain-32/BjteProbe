package dev.crain.bjteprobe.spring;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Dsl;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.code.MethodRef;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The {@code timeout} setting: past it a statement stops at its next check site and keeps the rows it finished, as a
 * partial result with a {@code TIMEOUT} warning; an {@code exists} with no TRUE row is UNKNOWN, never FALSE. None of
 * this depends on the machine's speed: the wall-clock cases run a statement no machine finishes in a second (three
 * methods joined with each other), and the cases that stop at a chosen check site use the test build's injection
 * ({@code ./gradlew :spring:cancelledGoldenTest}, which runs this class with it on).
 */
class TimeoutTest {
    /** Every method with every method with every method: hours of rows, so any timeout stops it. */
    private static final String UNBOUNDED = "from method m, method n, method o where endsWith(o.name, \"#\") select m";

    private static FixtureScan scan;

    @BeforeAll
    static void open() {
        scan = FixtureScan.of(Fixtures.named("boot-4.2"), true);
    }

    @AfterAll
    static void release() {
        Queries.release(scan.scan());
        scan.close();
    }

    @AfterEach
    void noInterruptLeft() {
        if (Cancellation.injectable()) {
            Cancellation.injectAfter(0);
        }
        assertThat(Thread.interrupted()).isFalse();
    }

    private static List<Result> run(String text) {
        return Queries.run("t", text, scan.scan()).results();
    }

    @Test
    void anUnboundedSelectStopsAtItsTimeout() {
        long started = System.nanoTime();
        Result result = run("with timeout 1 { " + UNBOUNDED + " }").getFirst();
        assertThat(System.nanoTime() - started).isLessThan(30_000_000_000L);
        assertThat(result.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(result.settings()).containsEntry("timeout", "1");
        assertThat(result.diagnostics()).anySatisfy(diagnostic -> {
            assertThat(diagnostic.code()).isEqualTo("TIMEOUT");
            assertThat(diagnostic.message()).startsWith("the statement stopped after 1 s, its timeout: the rows after these weren't read");
        });
        // The next statement runs as on a fresh evaluator, under the default, which it doesn't name.
        Result next = run("from method m where m.name == \"greet\" select m").getFirst();
        assertThat(next.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(next.settings()).doesNotContainKey("timeout");
    }

    @Test
    void anExistsWithNoTrueRowByItsTimeoutIsUnknown() {
        Result.Truth result = (Result.Truth) run("with timeout 1 { exists " + UNBOUNDED.substring("from ".length()).replace(" select m", "") + " }")
                .getFirst();
        assertThat(result.answer().value()).isEqualTo(Tri.UNKNOWN);
        assertThat(result.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(result.render()).contains("-- UNKNOWN, partial, under scope App, timeout 1", "exists stopped after 1 s, its timeout, with no TRUE row");
    }

    /** {@code timeout 0} is no limit, and a statement that finishes in time says nothing of its timeout. */
    @Test
    void aStatementThatFinishesNamesNoTimeout() {
        for (String text : List.of("with timeout 0 { from method m where m.name == \"greet\" select m }",
                "with timeout 600 { from method m where m.name == \"greet\" select m }")) {
            Result result = run(text).getFirst();
            assertThat(result.completeness()).isEqualTo(Completeness.COMPLETE);
            assertThat(result.settings()).doesNotContainKey("timeout");
            assertThat(result.diagnostics()).noneMatch(diagnostic -> diagnostic.code().equals("TIMEOUT"));
        }
    }

    @Test
    void theValueIsChecked() {
        var parsed = Queries.parse("t", "with timeout 1 { with timeout \"soon\" { from method m select m } }");
        assertThat(Queries.check(parsed, Schema.installed(), java.util.Optional.empty()).problems()).anySatisfy(problem -> assertThat(problem.code() + ": " + problem.message()).startsWith("TYPE_MISMATCH"));
    }

    /** Java's {@code Settings.timeout} is text's {@code with timeout}: the statement prints to text that parses to its tree. */
    @Test
    void javaSetsItAsTextDoes() {
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Query<?> query = Settings.inheritAndOverride().timeout(Duration.ofMinutes(10)).call(() -> Dsl.from(m)
                .where(m.get(dev.crain.bjteprobe.codequery.CodeTypes.METHOD_NAME).eq("greet")).select(m));
        assertThat(query.toText()).contains("with timeout 600 {");
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(Queries.parse(query.toText())).isEqualTo(Queries.parse("with timeout 600 { from method m where m.name == \"greet\" select m }"));
    }

    /** Text counts whole seconds, so a Java timeout it can't write is refused rather than rounded. */
    @Test
    void javaRefusesATimeoutTextCantWrite() {
        assertThatThrownBy(() -> Settings.inheritAndOverride().timeout(Duration.ofMillis(1500)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("whole number of seconds");
        assertThatThrownBy(() -> Settings.inheritAndOverride().timeout(Duration.ofSeconds(-1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(Settings.inheritAndOverride().timeout(Duration.ZERO).call(() -> Dsl.from(CodeFacts.METHOD.as("m"))
                .select(CodeFacts.METHOD.as("m"))).toText()).contains("with timeout 0 {");
    }

    // ---- At a chosen check site (the test build's injection) ----

    /** The rows a select finished before its timeout are its rows, in order, and nothing after the last. */
    @Test
    void aSelectKeepsTheRowsItFinished() {
        assumeThat(Cancellation.injectable()).as("needs -Dbjteprobe.cancellation.inject=true").isTrue();
        String text = "from method m where m.owner.package == \"fixture.web\" select m orderedBy m.name";
        Result.Table whole = (Result.Table) run(text).getFirst();
        assertThat(whole.rows()).hasSizeGreaterThan(3);
        for (long checks = 1; checks < 2_000; checks += 7) {
            Cancellation.injectTimeoutAfter(checks);
            Result.Table cut = (Result.Table) run(text).getFirst();
            Cancellation.injectAfter(0);
            if (cut.diagnostics().stream().noneMatch(diagnostic -> diagnostic.code().equals("TIMEOUT"))) {
                assertThat(cut.rows()).isEqualTo(whole.rows());
                return;
            }
            assertThat(cut.completeness()).isEqualTo(Completeness.PARTIAL);
            assertThat(cut.settings()).containsEntry("timeout", "60");
            assertThat(whole.rows()).containsAll(cut.rows());
            assertThat(cut.rows()).isSortedAccordingTo(java.util.Comparator.comparing(row -> ((MethodRef) row.value().getFirst()).name()));
        }
    }

    /** A grouped select keeps the groups it saw; each count may be short, so it is UNKNOWN. */
    @Test
    void aCountAtItsTimeoutIsUnknown() {
        assumeThat(Cancellation.injectable()).as("needs -Dbjteprobe.cancellation.inject=true").isTrue();
        String text = "from method m where m.owner.package == \"fixture.web\" select m.owner.simpleName, count() groupedBy m.owner.simpleName";
        run(text);
        Cancellation.injectTimeoutAfter(40);
        Result.Table cut = (Result.Table) run(text).getFirst();
        Cancellation.injectAfter(0);
        assertThat(cut.diagnostics()).anyMatch(diagnostic -> diagnostic.code().equals("TIMEOUT"));
        assertThat(cut.rows()).allSatisfy(row -> {
            assertThat(row.truth()).isEqualTo(Tri.UNKNOWN);
            assertThat(row.evidence()).anySatisfy(evidence -> assertThat(evidence.fact()).contains("stopped at its timeout"));
        });
        String none = "from method m where m.owner.package == \"fixture.web\" select count()";
        Cancellation.injectTimeoutAfter(5);
        Result.Table counted = (Result.Table) run(none).getFirst();
        Cancellation.injectAfter(0);
        assertThat(counted.rows()).singleElement().satisfies(row -> assertThat(row.truth()).isEqualTo(Tri.UNKNOWN));
    }

    /** An exists stopped before its first TRUE row is UNKNOWN; a cancel is still a cancel, with no rows. */
    @Test
    void anExistsStoppedEarlyIsUnknownAndACancelStillCancels() {
        assumeThat(Cancellation.injectable()).as("needs -Dbjteprobe.cancellation.inject=true").isTrue();
        String text = "exists method m where m.name == \"greet\"";
        Cancellation.injectTimeoutAfter(3);
        Result.Truth cut = (Result.Truth) run(text).getFirst();
        Cancellation.injectAfter(0);
        assertThat(cut.answer().value()).isEqualTo(Tri.UNKNOWN);
        Cancellation.injectAfter(3);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> run(text)).isExactlyInstanceOf(Cancellation.Cancelled.class);
        Cancellation.injectAfter(0);
        assertThat(((Result.Truth) run(text).getFirst()).answer().value()).isEqualTo(Tri.TRUE);
    }
}
