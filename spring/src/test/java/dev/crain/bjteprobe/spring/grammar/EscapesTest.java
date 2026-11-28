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
 * A value a lambda or a call may change isn't fixed, and a chain written into an object the method didn't allocate is
 * handed at the write. On the fixtures' {@code handoff} application, package {@code fixture.handoff.escapes}: every
 * chain sets {@code /a/**}, and {@code EscapeChains} (the one {@code EscapeLibrary}) sets {@code /b/**} on what it is
 * given.
 *
 * <p>Read as written, {@code patternElementChain}, {@code patternListElementChain}, {@code givenHolderChain},
 * {@code fieldChain} and {@code staticChain} would be {@code TRUE | TRUE | FALSE}, complete ("an {@code /a/**}
 * matcher", wrong for the two pattern chains, and "no {@code /b/**} matcher", wrong for all five), and
 * {@code lambdaFilledHolderChain}'s lambda's own chain {@code FALSE | FALSE | FALSE}, complete.
 */
class EscapesTest {
    private static final String CHAINS = """
            with domain spring {
            def anyMatcher(root: Location) = exists trace s where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher"
            def matcherFor(root: Location, pattern: String) = exists trace s
                where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and pattern in s.patterns
            from trace c where c.outcome == "ROOT" and c.grammar == "httpSecurity" and c.method.owner.name == "fixture.handoff.escapes.EscapesConfig"
            select c.method.name, anyMatcher(c.root), matcherFor(c.root, "/a/**"), matcherFor(c.root, "/b/**")
            orderedBy c.method.name
            }
            """;

    /** Per chain: has a matcher; an {@code /a/**} one; a {@code /b/**} one. */
    @ParameterizedTest
    @FixtureSource
    void aValueALambdaOrACallMayChangeIsNotFixedAndAWriteHandsTheChain(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            String rows = rows(Queries.run("t", CHAINS, scan.scan()).results().getFirst().render());
            String handed = "TRUE | TRUE | UNKNOWN  [partial]";
            String unfixed = "TRUE | UNKNOWN | UNKNOWN";
            assertThat(rows).isEqualTo(String.join("\n",
                    "-- 11 rows, partial",
                    // Written into a holder a callee made and registered elsewhere.
                    "\"calleeHolderChain\" | " + handed,
                    // List#add hands the chain, and the list collect(toList()) made holds it, so all(..) hands it as well.
                    "\"collectedChain\" | " + handed,
                    // this.http = http.
                    "\"fieldChain\" | " + handed,
                    // holder.setHttp(http) for a holder the method is given: the setter's this.http = http hands it.
                    "\"givenHolderChain\" | " + handed,
                    // The lambda's own chain: it writes the chain into the holder it captured.
                    "\"lambda$lambdaFilledHolderChain$0\" | UNKNOWN | UNKNOWN | UNKNOWN  [partial]",
                    "\"lambdaFilledHolderChain\" | " + handed,
                    // paths[0], which a lambda replaces.
                    "\"patternElementChain\" | " + unfixed,
                    // A lambda that only reads the array: as written, complete.
                    "\"patternElementReadChain\" | TRUE | TRUE | FALSE",
                    // paths.get(0), which a lambda replaces with set.
                    "\"patternListElementChain\" | " + unfixed,
                    // last = http, a static field.
                    "\"staticChain\" | " + handed,
                    // List#add hands the chain, and the synchronized view is the list, which holds it.
                    "\"synchronizedChain\" | " + handed));

            List<String> diagnostics = scan.relation(GrammarFacts.TRACE).diagnostics().stream()
                    .filter(diagnostic -> diagnostic.at().render().startsWith("fixture.handoff.escapes."))
                    .map(diagnostic -> diagnostic.code() + ": " + diagnostic.message()).distinct().sorted().toList();
            String written = ", an object the method didn't allocate; the code that reads it there isn't traced, so what it does with the chain is not";
            assertThat(diagnostics).contains(
                    "TRACE_HANDED: httpSecurity: HTTP is written into EscapesConfig.http of this (p0(http))" + written,
                    "TRACE_HANDED: httpSecurity: HTTP is written into EscapesConfig.last (p0(http))" + written,
                    // In the setter, for givenHolderChain's holder and the lambda's.
                    "TRACE_HANDED: httpSecurity: HTTP is written into EscapeHolder.http of this (p0(http))" + written,
                    "TRACE_HANDED: httpSecurity: HTTP.all(new ArrayList()) hands a value of the chain to fixture.handoff.escapes.EscapeLibrary#all, "
                            + "which the tracer doesn't follow; what it does with the chain is not traced");
            String matcher = fixture.bootMajor() == 2 ? "antMatcher" : "securityMatcher";
            assertThat(diagnostics).anyMatch(message -> message.startsWith("TRACE_UNFIXED: httpSecurity: HTTP." + matcher)
                    && message.contains("String[]{0: \"/a/**\"}[0] not fixed: EscapesConfig#patternElementChain captures it in "
                    + "EscapesConfig#lambda$patternElementChain$0(String[]), which stores into its elements"));
            assertThat(diagnostics).anyMatch(message -> message.contains("an element of new ArrayList() not fixed: EscapesConfig#patternListElementChain "
                    + "captures it in EscapesConfig#lambda$patternListElementChain$0(List), which writes its elements"));
            assertThat(diagnostics).noneMatch(message -> message.contains("patternElementReadChain"));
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
            for (String chain : List.of("patternElementChain", "patternListElementChain")) {
                assertThat(java.lines().filter(line -> line.startsWith("fixture.handoff.escapes.EscapesConfig#" + chain + "(")).toList())
                        .singleElement().asString().endsWith("| UNKNOWN | UNKNOWN");
            }
            for (String chain : List.of("givenHolderChain", "fieldChain", "staticChain")) {
                assertThat(java.lines().filter(line -> line.startsWith("fixture.handoff.escapes.EscapesConfig#" + chain + "(")).toList())
                        .singleElement().asString().endsWith("| TRUE | UNKNOWN  [partial]");
            }
        }
    }

    private static String rows(String rendered) {
        return rendered.lines().filter(line -> line.startsWith("-- ") || line.startsWith("\""))
                .map(line -> line.startsWith("-- ") ? line.replaceFirst(":.*", "") : line).collect(Collectors.joining("\n"));
    }
}
