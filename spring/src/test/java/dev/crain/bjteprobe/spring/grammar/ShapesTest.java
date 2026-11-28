package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row3;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Four shapes the heap reading must follow, and the map views: {@code List.of} and {@code Set.of}'s fixed-arity
 * overloads given arrays, a collector's functions, a thrown exception, and writes through a map's views. On the
 * fixtures' {@code handoff} application, package {@code fixture.handoff.shapes}: every chain sets {@code /a/**}, then
 * hands its pattern (or itself) to code that may replace it with {@code /b/**}.
 *
 * <p>Read as written, every chain but the three controls would be {@code TRUE | TRUE | FALSE}, complete: "an
 * {@code /a/**} matcher" and "no {@code /b/**} matcher" both read as sure, wrong where that code writes. Without the
 * hand-off at the throw, {@code thrownChain} would be two roots, the method's {@code TRUE | TRUE | FALSE} complete
 * (wrong: the handler adds {@code /b/**} to the same {@code http}) and the handler's.
 */
class ShapesTest {
    static final String CHAINS = """
            with domain spring {
            def anyMatcher(root: Location) = exists trace s where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher"
            def matcherFor(root: Location, pattern: String) = exists trace s
                where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and pattern in s.patterns
            from trace c where c.outcome == "ROOT" and c.grammar == "httpSecurity" and c.method.owner.name == "fixture.handoff.shapes.ShapesConfig"
            select c.method.name, anyMatcher(c.root), matcherFor(c.root, "/a/**"), matcherFor(c.root, "/b/**")
            orderedBy c.method.name
            }
            """;

    /** Per chain: has a matcher; an {@code /a/**} one; a {@code /b/**} one. */
    @ParameterizedTest
    @FixtureSource
    void theFourShapesAndTheMapViewsAreNotFixed(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            String rows = rows(Queries.run("t", CHAINS, scan.scan()).results().getFirst().render());
            String unfixed = "TRUE | UNKNOWN | UNKNOWN";
            String asWritten = "TRUE | TRUE | FALSE";
            assertThat(rows).isEqualTo(String.join("\n",
                    "-- 15 rows, partial",
                    // collectingAndThen's finisher writes an element of the list.
                    "\"collectingAndThenChain\" | " + unfixed,
                    // Control: a collector whose functions only read.
                    "\"collectorReadsChain\" | " + asWritten,
                    // entry.setValue("/b/**") writes into the map: it holds either pattern.
                    "\"entrySetChain\" | " + unfixed,
                    // groupingBy's classifier writes each element.
                    "\"groupingByChain\" | " + unfixed,
                    // keySet().iterator().remove() removes the entry.
                    "\"keySetRemoveChain\" | " + unfixed,
                    // List.of(p, q) is of(E, E): a list of the arrays, given away.
                    "\"listOfArraysChain\" | " + unfixed,
                    // both.get(0)[0] = "/b/**" writes into p.
                    "\"listOfArraysWrittenChain\" | " + unfixed,
                    // Control: List.of(p) is of(E...), a list of p's strings, which nothing can change.
                    "\"listOfVarargsChain\" | " + asWritten,
                    // Control: the views only read.
                    "\"mapViewsReadChain\" | " + asWritten,
                    // Set.of(p, q), given away.
                    "\"setOfArraysChain\" | " + unfixed,
                    // The handler writes into the thrown array.
                    "\"thrownArrayChain\" | " + unfixed,
                    // The chain is thrown, so HANDED at the throw.
                    "\"thrownChain\" | TRUE | TRUE | UNKNOWN  [partial]",
                    // The handler's caught.http: a root of its own, as a chain read back from an escaped holder is (documented).
                    "\"thrownChain\" | TRUE | FALSE | TRUE",
                    // toMap's value mapper writes each element.
                    "\"toMapChain\" | " + unfixed,
                    // values() given away.
                    "\"valuesGivenChain\" | " + unfixed));

            List<String> diagnostics = scan.relation(GrammarFacts.TRACE).diagnostics().stream()
                    .filter(diagnostic -> diagnostic.at().render().startsWith("fixture.handoff.shapes."))
                    .map(diagnostic -> diagnostic.code() + ": " + diagnostic.message()).distinct().sorted().toList();
            assertThat(diagnostics).contains("TRACE_HANDED: httpSecurity: HTTP is thrown, in new ChainThrown(); the code that catches it isn't "
                    + "traced, so what it does with the chain is not");
            List<String> reasons = List.of(
                    "String[]{0: \"/a/**\"}[0] not fixed: ShapesConfig#listOfArraysChain passes List{..}, which holds it, to ShapesLibrary#any(Object), which may write into it",
                    "String[]{0: \"/a/**\"}[0] not fixed: ShapesConfig#listOfArraysWrittenChain stores into its elements",
                    "String[]{0: \"/a/**\"}[0] not fixed: ShapesConfig#setOfArraysChain passes Set{..}, which holds it, to ShapesLibrary#any(Object), which may write into it",
                    "new ShapeHolder().path not fixed: ShapesConfig#toMapChain passes Stream{new ShapeHolder()}, which holds them, to Stream#collect(Collector) with a function that may write into them",
                    "new ShapeHolder().path not fixed: ShapesConfig#groupingByChain passes Stream{new ShapeHolder()}, which holds them, to Stream#collect(Collector) with a function that may write into them",
                    "new ShapeHolder().path not fixed: ShapesConfig#collectingAndThenChain passes Stream{new ShapeHolder()}, which holds them, to Stream#collect(Collector) with a function that may write "
                            + "into them",
                    "String[]{0: \"/a/**\"}[0] not fixed: ShapesConfig#thrownArrayChain throws new PathsThrown(String[]{0: \"/a/**\"}), which holds it, to a handler that may write into it",
                    "an element of new HashMap() not fixed: ShapesConfig#valuesGivenChain passes new HashMap().values(), which holds it, to ShapesLibrary#any(Object), which may write into it",
                    "an element of new HashMap() not fixed: ShapesConfig#keySetRemoveChain calls Iterator#remove() on new HashMap().keySet().iterator(), which holds it, which may write into it");
            for (String reason : reasons) {
                assertThat(diagnostics).as(reason).anyMatch(message -> message.startsWith("TRACE_UNFIXED: httpSecurity: HTTP.") && message.contains(reason));
            }
            for (String control : List.of("collectorReadsChain", "listOfVarargsChain", "mapViewsReadChain")) {
                assertThat(diagnostics).noneMatch(message -> message.contains(control));
            }
        }
    }

    /** The Java DSL reads the chains as the text does: {@code matcherFor(c.root, "/a/**")}, {@code matcherFor(c.root, "/b/**")}. */
    @ParameterizedTest
    @FixtureSource
    void javaReadsAsTextDoes(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            Var<TraceStep<SecurityEffect>> c = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("c");
            Query<Row3<MethodRef, Tri, Tri>> chains = from(c).where(c.get(TraceStep.OUTCOME).eq("ROOT"))
                    .select(c.get(TraceStep.METHOD), HandoffTest.MATCHER_FOR.call(c.get(TraceStep.ROOT), Term.string("/a/**")),
                            HandoffTest.MATCHER_FOR.call(c.get(TraceStep.ROOT), Term.string("/b/**")));
            String text = """
                    with domain spring {
                    def matcherFor(root: Location, pattern: String) = exists trace s
                        where s.grammar == "httpSecurity" and s.root == root and s.kind == "SecurityMatcher" and pattern in s.patterns
                    from trace c
                    where c.grammar == "httpSecurity" and c.outcome == "ROOT"
                    select c.method, matcherFor(c.root, "/a/**"), matcherFor(c.root, "/b/**")
                    }
                    """;
            assertThat(Queries.parse(chains.toText())).isEqualTo(Queries.parse(text));
            String java = chains.evaluate(scan.scan()).render();
            assertThat(java).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            for (String chain : List.of("listOfArraysChain", "setOfArraysChain", "toMapChain", "thrownArrayChain", "entrySetChain", "valuesGivenChain")) {
                assertThat(java.lines().filter(line -> line.startsWith("fixture.handoff.shapes.ShapesConfig#" + chain + "(")).toList())
                        .as(chain).singleElement().asString().endsWith("| UNKNOWN | UNKNOWN");
            }
            assertThat(java.lines().filter(line -> line.startsWith("fixture.handoff.shapes.ShapesConfig#thrownChain("))
                    .map(line -> line.substring(line.indexOf(") | ") + 2))).containsExactlyInAnyOrder("| TRUE | UNKNOWN  [partial]", "| FALSE | TRUE");
            for (String control : List.of("collectorReadsChain", "listOfVarargsChain", "mapViewsReadChain")) {
                assertThat(java.lines().filter(line -> line.startsWith("fixture.handoff.shapes.ShapesConfig#" + control + "(")).toList())
                        .as(control).singleElement().asString().endsWith("| TRUE | FALSE");
            }
        }
    }

    private static String rows(String rendered) {
        return rendered.lines().filter(line -> line.startsWith("-- ") || line.startsWith("\""))
                .map(line -> line.startsWith("-- ") ? line.replaceFirst(":.*", "") : line).collect(Collectors.joining("\n"));
    }
}
