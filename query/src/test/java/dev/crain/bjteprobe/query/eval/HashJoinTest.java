package dev.crain.bjteprobe.query.eval;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.TestSchema;
import dev.crain.bjteprobe.query.schema.CoarseKey;
import dev.crain.bjteprobe.query.schema.Schema;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * An equality between the last binding's row and a value known before it is a hash join ({@link Levels}): the rows of
 * other hashes are skipped, and the answer, labels, completeness and diagnostics are those of the nested loop. Each
 * query is compared with the same query whose equality is written {@code (x == y or false)}, which means the same and
 * is no conjunct the evaluator buckets.
 */
class HashJoinTest {
    private final Scan scan = TestSchema.scan();

    /** The last statement of {@code text}, or the body of the first definition when it has one. */
    private Plan.Query plan(String text) {
        Checker.Checked checked = Queries.check(Queries.parse("t", text), Schema.installed(), Optional.of(scan));
        assertThat(checked.problems()).isEmpty();
        return checked.definitions().isEmpty() ? checked.statements().getLast().query() : checked.definitions().values().iterator().next().body();
    }

    /** How the last binding of {@code text}'s statement (or definition) is bucketed, if it is. */
    private Optional<Levels.Bucketing> bucketing(String text) {
        Plan.Query query = plan(text);
        return Levels.of(query.bindings(), query.where()).bucket(query.bindings().size() - 1);
    }

    private Result run(String text) {
        return Queries.run("t", text, scan).results().getLast();
    }

    /** {@code text} where the routes are in scope. */
    private static String routes(String text) {
        return "with domain sample.routes {\n" + text + "\n}";
    }

    /** {@code hashed} and {@code looped} give the same rows, labels, completeness and diagnostics; only the text differs. */
    private void assertSame(String hashed, String looped) {
        assertThat(bucketing(hashed)).as(hashed).hasValueSatisfying(found -> assertThat(found.key()).isEqualTo(Levels.Equality.EQUALITY));
        assertThat(bucketing(looped)).as(looped).isEmpty();
        Result fast = run(hashed);
        Result slow = run(looped);
        switch (fast) {
            case Result.Table table -> {
                Result.Table other = (Result.Table) slow;
                assertThat(table.rows()).isEqualTo(other.rows());
                assertThat(table.completeness()).isEqualTo(other.completeness());
                assertThat(table.diagnostics()).isEqualTo(other.diagnostics());
            }
            case Result.Truth truth -> {
                Result.Truth other = (Result.Truth) slow;
                assertThat(truth.answer()).isEqualTo(other.answer());
                assertThat(truth.completeness()).isEqualTo(other.completeness());
                assertThat(truth.diagnostics()).isEqualTo(other.diagnostics());
            }
        }
    }

    /** One route's text is undetermined: it equals nothing for sure, so its rows are UNKNOWN against every other. */
    @Test
    void anUndeterminedValueMeetsEveryRow() {
        String join = routes("from route r, route s where %s select r.text, s.text");
        assertSame(join.formatted("r.text == s.text"), join.formatted("(r.text == s.text or false)"));
        Result.Table table = (Result.Table) run(join.formatted("r.text == s.text"));
        // Ten routes: each meets itself, and the undetermined one meets every route, both ways (UNKNOWN).
        assertThat(table.rows()).hasSize(9 + 10 + 9);
        assertThat(table.rows()).filteredOn(row -> row.truth() == Tri.UNKNOWN).hasSize(19);
    }

    /** A row whose existence is UNKNOWN, with evidence, keeps its label through the join; a FALSE one stays out. */
    @Test
    void labelsAreThoseOfTheLoop() {
        String join = "from item a, item b where %s select a.name, b.name, b.size";
        assertSame(join.formatted("a.size == b.size"), join.formatted("(a.size == b.size or false)"));
        assertSame(join.formatted("b.size == a.size and a.name != \"b\""), join.formatted("(b.size == a.size or false) and a.name != \"b\""));
        assertSame(join.formatted("a.name == \"c\" and b.name == a.name"), join.formatted("a.name == \"c\" and (b.name == a.name or false)"));
    }

    /** The relation's diagnostics and partial completeness reach the result whether or not a row is skipped. */
    @Test
    void completenessAndDiagnosticsAreThoseOfTheLoop() {
        String join = "from piece a, piece b where %s select a.name, b.name";
        assertSame(join.formatted("a.group == b.group"), join.formatted("(a.group == b.group or false)"));
        assertSame(join.formatted("b.name == \"nothing\""), join.formatted("(b.name == \"nothing\" or false)"));
    }

    /** Bools hash too; only their UNKNOWN is a value that may equal another. */
    @Test
    void boolsAndConstants() {
        String join = "from mark a, mark b where %s select a.klass, b.klass, b.direct";
        assertSame(join.formatted("a.direct == b.direct"), join.formatted("(a.direct == b.direct or false)"));
        assertSame(join.formatted("b.direct == true"), join.formatted("(b.direct == true or false)"));
        assertThat(Levels.Equality.EQUALITY.inner(Tri.UNKNOWN)).isEqualTo(CoarseKey.ANY);
        assertThat(Levels.Equality.EQUALITY.outer(null)).isEqualTo(CoarseKey.ANY);
        assertThat(Levels.Equality.EQUALITY.inner(Tri.TRUE)).isNotEqualTo(CoarseKey.ANY);
    }

    /** A definition's parameter is known before its binding; undetermined, it meets every row. */
    @Test
    void definitionsCompareWithTheirParameters() {
        String def = routes("def same(p: String) = exists route r where %s\nfrom route s select s.text, same(s.text)");
        assertSame(def.formatted("r.text == p"), def.formatted("(r.text == p or false)"));
        String rows = routes("def named(p: String) = from item i where %s select i\nfrom route s, named(s.text) i select s.text, i.name");
        assertSame(rows.formatted("i.name == p"), rows.formatted("(i.name == p or false)"));
    }

    @Test
    void onlyWhatTheLoopWouldDropIsSkipped() {
        // Not an equality the hash decides: != , a match (which matches subtypes), one under or, one after a call.
        assertThat(bucketing(routes("from route r, route s where r.text != s.text select r"))).isEmpty();
        assertThat(bucketing("from klass k, klass j where j == Base and k.name == j.name select k")).isEmpty();
        assertThat(bucketing(routes("from route r, route s where r.text == s.text or r.text == \"/c\" select r"))).isEmpty();
        assertThat(bucketing(routes("from route r, route s where coversAll(r.text, s.text) and r.text == s.text select r")))
                .isEmpty();
        // Both sides read the last binding, or the outer side reads it too.
        assertThat(bucketing(routes("from route r, route s where s.text == s.text select r"))).isEmpty();
        // A pure conjunct before it is fine, and the side can be either.
        assertThat(bucketing(routes("from route r, route s where r.text != \"/c\" and s.text == r.text select r"))).isPresent();
        // Only the last binding is bucketed.
        Plan.Query query = plan(routes("from route r, route s where r.text == \"/c\" and s.text == r.text select r"));
        assertThat(Levels.of(query.bindings(), query.where()).bucket(0)).isEmpty();
    }
}
