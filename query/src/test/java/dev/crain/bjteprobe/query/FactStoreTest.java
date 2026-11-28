package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Detected;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import java.util.List;
import dev.crain.bjteprobe.query.TestSchema.Feature;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

/** Strategies, applicability, version assumptions, failures and cycles. */
class FactStoreTest {
    private static String run(String sample, Scan scan) {
        return Queries.run(sample, ParserTest.resource(sample), scan).results().stream().map(Result::render).collect(Collectors.joining("\n"));
    }

    /** A known version gates; an assumed version narrows, and says so when it contradicts the scan. */
    @Test
    void knownVersion() {
        Golden.assertMatches("facts/versions-known.txt", run("facts/versions.query", TestSchema.scan()));
    }

    /** An unknown version runs every strategy that might apply, and their rows say what they assume. */
    @Test
    void unknownVersion() {
        Golden.assertMatches("facts/versions-unknown.txt", run("facts/versions.query", TestSchema.unknownScan()));
        Rows<Feature> rows = Queries.rows(TestSchema.unknownScan(), TestSchema.FEATURE);
        assertThat(rows.strategies()).extracting(Rows.Ran::render)
                .containsExactly("feature.both", "feature.new (UNKNOWN)", "feature.old (UNKNOWN)");
        assertThat(rows.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(rows.facts()).extracting(fact -> fact.value().name() + " " + fact.truth())
                .containsExactly("both TRUE", "new UNKNOWN", "old UNKNOWN");
        assertThat(rows.diagnostics()).extracting(Diagnostic::render)
                .contains("INFO OLD_STYLE: old-style features (if version(\"test-lib\", \"(,2.0)\")) @ -");
    }

    @Test
    void aFailingStrategyGivesADiagnosticAndPartialRows() {
        Rows<Feature> rows = Queries.rows(TestSchema.scan(), TestSchema.BROKEN);
        assertThat(rows.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(rows.values()).extracting(Feature::name).containsExactly("before");
        assertThat(rows.diagnostics()).extracting(Diagnostic::code).containsExactly("STRATEGY_FAILED");
    }

    /** Neither strategy sees the other's rows, both are partial, and nothing half-built is mistaken for complete. */
    @Test
    void relationsThatReadEachOtherArePartial() {
        Scan scan = TestSchema.scan();
        Rows<Feature> ping = Queries.rows(scan, TestSchema.PING);
        Rows<Feature> pong = Queries.rows(scan, TestSchema.PONG);
        assertThat(ping.values()).extracting(Feature::name).containsExactly("ping saw 1");
        assertThat(pong.values()).extracting(Feature::name).containsExactly("pong saw 0");
        assertThat(ping.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(pong.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(pong.diagnostics()).extracting(Diagnostic::code).containsExactly("RELATION_CYCLE");
    }

    @Test
    void aStrategyProducingTwoRelationsRunsOnce() {
        Scan scan = TestSchema.scan();
        int before = TestSchema.PAIR_RUNS.get();
        Result.Table table = (Result.Table) Queries.run("t", "from left l, right r select l.name, r.name", scan).results().getFirst();
        assertThat(table.rows()).extracting(row -> row.value().toString()).containsExactly("[l, r]");
        assertThat(TestSchema.PAIR_RUNS.get() - before).isEqualTo(1);
    }

    /** A strategy that depends on a setting runs once per value of it, and each statement reads the rows for its own value. */
    @Test
    void rowsAreKeptPerValueOfTheSettingsTheirStrategyReads() {
        Scan scan = TestSchema.scan();
        int before = TestSchema.SCOPED_RUNS.get();
        String text = """
                from scoped s select s.name
                with scope All { from scoped s select s.name }
                from scoped s, scoped t where s == t select s.name
                with scope All { exists scoped s where s.name == "c" }
                """;
        java.util.List<Result> results = Queries.run("t", text, scan).results();
        assertThat(((Result.Table) results.get(0)).rows()).extracting(row -> row.value().getFirst()).containsExactly("a", "b");
        assertThat(((Result.Table) results.get(1)).rows()).extracting(row -> row.value().getFirst()).containsExactly("a", "b", "c");
        assertThat(results.get(2).settings()).containsExactly(java.util.Map.entry("scope", "Some"));
        assertThat(results.get(3).settings()).containsExactly(java.util.Map.entry("scope", "All"));
        assertThat(TestSchema.SCOPED_RUNS.get() - before).isEqualTo(2);
        assertThat(Queries.rows(scan, TestSchema.SCOPED).values()).extracting(TestSchema.Item::name).containsExactly("a", "b");
    }

    /**
     * A relation with bodies for test-lib [1.0,2.0) and [3.0,), and a function with one body for both, on scans at,
     * between and without those versions: incomplete unless the library is absent.
     */
    @Test
    void aNameWithNoBodyForTheScansVersionIsIncompleteUnlessTheLibraryIsAbsent() {
        String gadgets = "with domain sample.gadgets {\n    from gadget g select g.name\n}";
        String level = "with domain sample.gadgets {\n    from item i where i.name == \"a\" select i.name, !gadgetLevel(i.size)\n}";

        // Between the bodies: no rows, incomplete, saying which name, library and version; the function is undetermined.
        Result.Table between = (Result.Table) Queries.run("t", gadgets, TestSchema.scan()).results().getFirst();
        assertThat(between.rows()).isEmpty();
        assertThat(between.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(between.diagnostics()).extracting(Diagnostic::render)
                .containsExactly("WARNING NO_BODY: sample.gadgets.gadget has no body for test-lib 2.0 @ -");
        Result.Table undetermined = (Result.Table) Queries.run("t", level, TestSchema.scan()).results().getFirst();
        assertThat(undetermined.rows()).extracting(row -> row.value().get(1) + " " + row.truth()).containsExactly("null UNKNOWN");
        assertThat(undetermined.rows().getFirst().evidence()).extracting(evidence -> evidence.render())
                .containsExactly("sample.gadgets.gadgetLevel has no body for test-lib 2.0 @ -");
        assertThat(undetermined.diagnostics()).extracting(Diagnostic::code).containsExactly("NO_BODY");

        // At a covered version, each body answers.
        Scan old = TestSchema.scan("old", List.of(Detected.exactly(TestSchema.TEST_LIB, Version.parse("1.5"), List.of())));
        Result.Table oldRows = (Result.Table) Queries.run("t", gadgets, old).results().getFirst();
        assertThat(oldRows.rows()).extracting(row -> row.value().getFirst()).containsExactly("old gadget");
        assertThat(oldRows.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(oldRows.diagnostics()).isEmpty();
        assertThat(((Result.Table) Queries.run("t", level, old).results().getFirst()).rows()).extracting(row -> row.value().get(1) + " " + row.truth())
                .containsExactly("10 TRUE");
        Scan current = TestSchema.scan("new", List.of(Detected.exactly(TestSchema.TEST_LIB, Version.parse("3.1"), List.of())));
        assertThat(((Result.Table) Queries.run("t", gadgets, current).results().getFirst()).rows()).extracting(row -> row.value().getFirst())
                .containsExactly("new gadget");

        // Without the library: no rows, and complete; the function has nothing to answer, and the result says so once.
        Scan without = TestSchema.scan("without", List.of());
        Result.Table none = (Result.Table) Queries.run("t", gadgets, without).results().getFirst();
        assertThat(none.rows()).isEmpty();
        assertThat(none.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(none.diagnostics()).isEmpty();
        Result.Table nothing = (Result.Table) Queries.run("t", level, without).results().getFirst();
        assertThat(nothing.rows()).extracting(row -> row.value().get(1) + " " + row.truth()).containsExactly("null UNKNOWN");
        assertThat(nothing.rows().getFirst().evidence()).extracting(evidence -> evidence.render())
                .containsExactly("sample.gadgets.gadgetLevel has nothing to answer: test-lib isn't on the classpath @ -");
        assertThat(nothing.diagnostics()).extracting(Diagnostic::render).containsExactly(
                "WARNING LIBRARY_ABSENT: sample.gadgets.gadgetLevel has nothing to answer: test-lib isn't on the classpath, so it has no value @ -");
        Result.Table everyItem = (Result.Table) Queries.run("t", "with domain sample.gadgets {\n    from item i select i.name, !gadgetLevel(i.size)\n}",
                without).results().getFirst();
        assertThat(everyItem.rows()).hasSize(3);
        assertThat(everyItem.diagnostics()).extracting(Diagnostic::code).containsExactly("LIBRARY_ABSENT");
        // An absent library's call compares as UNKNOWN, unlike a call with no value, which equals nothing: == and !=
        // alike keep the row, UNKNOWN.
        for (String compared : List.of("gadgetLevel(i.size) == 10", "gadgetLevel(i.size) != 10", "gadgetLevel(i.size) > 1")) {
            Result.Table absent = (Result.Table) Queries.run("t", "with domain sample.gadgets {\n    from item i where i.name == \"a\" and " + compared
                    + " select i.name\n}", without).results().getFirst();
            assertThat(absent.rows()).as(compared).extracting(row -> row.value().getFirst() + " " + row.truth()).containsExactly("a UNKNOWN");
        }

        // A range inferred from the code that the bodies cover only part of: the uncovered part is named.
        Scan partly = TestSchema.scan("partly", List.of(Detected.within(TestSchema.TEST_LIB, VersionRange.parse("[1.5,2.5)"), List.of())));
        Result.Table some = (Result.Table) Queries.run("t", gadgets, partly).results().getFirst();
        assertThat(some.rows()).extracting(row -> row.value().getFirst() + " " + row.truth()).containsExactly("old gadget UNKNOWN");
        assertThat(some.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(some.diagnostics()).extracting(Diagnostic::render).contains(
                "WARNING NO_BODY: sample.gadgets.gadget has no body for test-lib [2.0,2.5), part of the scan's [1.5,2.5) @ -");
        assertThat(((Result.Table) Queries.run("t", level, partly).results().getFirst()).rows())
                .extracting(row -> row.value().get(1) + " " + row.truth()).containsExactly("10 UNKNOWN");

        // A scan that can't tell: rows from bodies that may apply, UNKNOWN, and incomplete, since no body may apply.
        Result.Table maybe = (Result.Table) Queries.run("t", gadgets, TestSchema.unknownScan()).results().getFirst();
        assertThat(maybe.rows()).extracting(row -> row.value().getFirst() + " " + row.truth()).containsExactlyInAnyOrder("old gadget UNKNOWN", "new gadget UNKNOWN");
        assertThat(maybe.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(maybe.diagnostics()).extracting(Diagnostic::render).contains("WARNING NO_BODY: sample.gadgets.gadget may have no body: "
                + "it has one for test-lib [1.0,2.0) or [3.0,) only, and the scan can't tell which test-lib it has, if any @ -");
    }

    @Test
    void versionAssumptionsAreChecked() {
        assertThat(problems("from feature f select f assuming version(\"nope\", \"1.0\")")).containsExactly("ASSUMPTION_ARGUMENTS");
        assertThat(problems("from feature f select f assuming version(\"test-lib\", \"[1.0\")")).containsExactly("ASSUMPTION_ARGUMENTS");
        assertThat(problems("from feature f select f assuming version(\"test-lib\")")).containsExactly("ASSUMPTION_ARGUMENTS");
        assertThat(problems("from feature f select f assuming version(\"test-lib\", \"1.0\"), version(\"test-lib\", \"2.0\")"))
                .containsExactly("DUPLICATE_ASSUMPTION");
    }

    @Test
    void existsUnderAnUnknownVersionIsUnknownNotTrue() {
        Result.Truth truth = (Result.Truth) Queries.run("t", "exists feature f where f.name == \"old\"", TestSchema.unknownScan()).results().getFirst();
        assertThat(truth.answer().value()).isEqualTo(Tri.UNKNOWN);
        assertThat(truth.answer().assumptions()).extracting(a -> a.render()).containsExactly("version(\"test-lib\", \"(,2.0)\")");
    }

    private static java.util.List<String> problems(String text) {
        return Queries.check(Queries.parse("t", text), dev.crain.bjteprobe.query.schema.Schema.installed(), java.util.Optional.empty())
                .problems().stream().map(Problem::code).toList();
    }
}
