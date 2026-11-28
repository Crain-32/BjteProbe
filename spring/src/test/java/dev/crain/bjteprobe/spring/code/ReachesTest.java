package dev.crain.bjteprobe.spring.code;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeFunctions;
import dev.crain.bjteprobe.codequery.Reachability;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.vocabulary.SpringFramework;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The code built-in's {@code reaches(a, b)} on each fixture's reach application ({@code fixture.reach}), as
 * {@code queries/reaches.query} asks it: through the class hierarchy outside every domain, and through
 * {@code targets(c)} under the spring domain ({@code SpringCallDispatch}).
 */
class ReachesTest {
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
    void reachesQueriesMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reach");
        Golden.assertMatches("queries/reaches/" + fixture.name() + "-reach.txt", QueryFile.run(scan, "reaches.query"));
    }

    /** The same file on the main application: its first statements read fixture.proxies, and the rest find nothing there. */
    @ParameterizedTest
    @FixtureSource
    void reachesQueriesOnTheMainApplicationMatchGolden(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Golden.assertMatches("queries/reaches/" + fixture.name() + ".txt", QueryFile.run(scan, "reaches.query"));
    }

    /** Java's {@code REACHES.call} is text's {@code reaches(..)}: the query prints to text that parses to its tree, and answers alike. */
    @ParameterizedTest
    @FixtureSource
    void javaCallsItAsTextDoes(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reach");
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Query<Row2<MethodRef, Tri>> query = from(m)
                .where(m.subtypeOf(TypeRef.named("fixture.reach.ReachController").method("fetch")))
                .select(m, CodeFunctions.REACHES.call(m, TypeRef.of(SpringFramework.REST_TEMPLATE).method("getForObject")));
        String text = "from method m where m == fixture.reach.ReachController#fetch(..) select m, reaches(m, RestTemplate#getForObject(..))";
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(Queries.parse(query.toText())).isEqualTo(query.document());
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getFirst().render());
        Var<MethodRef> n = CodeFacts.METHOD.as("n");
        Query<?> bound = Settings.inheritAndOverride().domain("spring").call(() -> from(m, n)
                .where(m.subtypeOf(TypeRef.named("fixture.reach.ReachController").method("notify")).and(CodeFunctions.REACHES.call(m, n)))
                .select(n));
        assertThat(Queries.parse(bound.toText())).isEqualTo(bound.document());
        assertThat(bound.toText()).contains("reaches(m, n)");
    }

    /**
     * Listing what a method reaches is a join: the start is walked once, and each method tested against what it
     * reached, not walked once per pair. A later statement with the same dispatch walks it no more.
     */
    @ParameterizedTest
    @FixtureSource
    void aJoinWalksEachStartOnce(Fixture fixture) {
        scan = FixtureScan.of(fixture, "reach");
        long before = Reachability.walks();
        List<Result> results = Queries.run("t", """
                from method m, method n where m == fixture.reach.ReachController#fetch(..) and reaches(m, n) select n
                from method m, method n where m == fixture.reach.ReachController#fetch(..) and reaches(m, n) select n
                """, scan.scan()).results();
        assertThat(((Result.Table) results.getFirst()).rows()).hasSizeGreaterThanOrEqualTo(2);
        assertThat(Reachability.walks() - before).isEqualTo(1);
        // Under the spring domain the dispatch differs, so the start is walked once more, and once only.
        Queries.run("t", """
                with domain spring {
                    from method m, method n where m == fixture.reach.ReachController#fetch(..) and reaches(m, n) select n
                    from method m, method n where m == fixture.reach.ReachController#fetch(..) and reaches(m, n) select n
                }
                """, scan.scan());
        assertThat(Reachability.walks() - before).isEqualTo(2);
    }
}
