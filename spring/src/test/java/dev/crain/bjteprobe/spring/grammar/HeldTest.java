package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A mutable object that holds a chain hands it. On the fixtures' {@code handoff} application, package
 * {@code fixture.handoff.held}, every chain starts with {@code /a/**}, and puts its HttpSecurity in a list, a map or a
 * holder after making it, which goes to {@code ChainLibrary}, an interface whose one implementation sets
 * {@code /b/**}. A tracer that read only what an object was made with would read each chain as {@code /a/**} alone,
 * complete, so "no {@code /b/**} matcher" would be a wrong TRUE. Each is UNKNOWN [partial], with a
 * {@code TRACE_HANDED} naming the call. The pattern chains hold a list or array of patterns a lambda changes: each
 * reads the patterns as not fixed, UNKNOWN, never TRUE or FALSE.
 */
class HeldTest {
    private static final String CHAINS = """
            with domain spring {
            def anyMatcher(root: Location) = exists trace s where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher"
            def matcherFor(root: Location, pattern: String) = exists trace s
                where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and pattern in s.patterns
            from trace c where c.outcome == "ROOT" and c.grammar == "httpSecurity" and c.method.owner.name == "fixture.handoff.held.HeldConfig"
            select c.method.name, anyMatcher(c.root), matcherFor(c.root, "/a/**"), matcherFor(c.root, "/b/**")
            orderedBy c.method.name
            }
            """;

    /**
     * Per chain: has a matcher; an {@code /a/**} one; a {@code /b/**} one. Read as written, every holder chain's row
     * would be {@code TRUE | TRUE | FALSE}, complete (the last column wrong), and {@code patternArrayDirectChain}'s too
     * (the last two wrong: the lambda replaces {@code /a/**} with {@code /b/**}).
     */
    @ParameterizedTest
    @FixtureSource
    void aMutableObjectThatHoldsTheChainHandsIt(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            String rows = rows(Queries.run("t", CHAINS, scan.scan()).results().getFirst().render());
            String handed = "TRUE | TRUE | UNKNOWN  [partial]";
            String unfixed = "TRUE | UNKNOWN | UNKNOWN";
            assertThat(rows).isEqualTo(String.join("\n",
                    "-- 10 rows, partial",
                    // A list captured by a lambda given to a kept call (requiresChannel).
                    "\"capturedListChain\" | " + handed,
                    // A holder's field written.
                    "\"fieldChain\" | " + handed,
                    // A list filled with add(http) before anything was called on the chain.
                    "\"listChain\" | " + handed,
                    // A map filled with put(.., http).
                    "\"mapChain\" | " + handed,
                    // A holder, in a list, in a map, captured by an anonymous holder: through other holders.
                    "\"nestedChain\" | " + handed,
                    // An array a lambda writes into, given to a customizer lambda's matcher.
                    "\"patternArrayChain\" | " + unfixed,
                    // The same array given to the chain's matcher where it is built (as written, a wrong TRUE | TRUE | FALSE).
                    "\"patternArrayDirectChain\" | " + unfixed,
                    // An array a helper returns, which a lambda writes into (as written, a wrong TRUE | TRUE | FALSE).
                    "\"patternHelperArrayChain\" | " + unfixed,
                    // A list of patterns a lambda adds to, given as toArray(..).
                    "\"patternListChain\" | " + unfixed,
                    // A holder set with a setter.
                    "\"setterChain\" | " + handed));

            Rows<TraceStep<?>> trace = scan.relation(GrammarFacts.TRACE);
            List<String> handedTo = trace.diagnostics().stream()
                    .filter(diagnostic -> diagnostic.code().equals("TRACE_HANDED") && diagnostic.at().render().startsWith("fixture.handoff.held."))
                    .map(Diagnostic::message).map(message -> message.replaceFirst(" hands a value of the chain to ", " -> ")
                            .replaceFirst(", which the tracer doesn't follow; what it does with the chain is not traced$", ""))
                    .distinct().sorted().toList();
            String library = "fixture.handoff.held.ChainLibrary#";
            assertThat(handedTo).contains(
                    "httpSecurity: HTTP.apply(new ChainHolder()) -> " + library + "apply",
                    "httpSecurity: HTTP.configureAll(new ArrayList()) -> " + library + "configureAll",
                    "httpSecurity: HTTP.configureEach(new HashMap()) -> " + library + "configureEach",
                    // The heap is the method's, not the moment's: the calls that fill a holder are given it too.
                    "httpSecurity: HTTP.add(p0(http)) -> java.util.List#add",
                    // The holder the setter is called on is named.
                    "httpSecurity: HTTP is held by new ChainHolder(), and new ChainHolder().setHttp(p0(http)) hands it to "
                            + "fixture.handoff.held.ChainHolder#setHttp");
            assertThat(handedTo).anyMatch(message -> message.startsWith("httpSecurity: HTTP.requiresChannel(fn HeldConfig#lambda$capturedListChain$"));
            assertThat(handedTo).anyMatch(message -> message.startsWith("httpSecurity: HTTP.apply(new 1(this, new HashMap()))"));
            // The pattern chains hand nothing.
            assertThat(handedTo).noneMatch(message -> message.contains("pattern"));
        }
    }

    /**
     * The patterns a lambda changes aren't fixed, wherever they are read: the chain's matcher (above) and an
     * authorization rule's ({@code requestMatchers(paths)}, 2.7: {@code antMatchers(paths)}), each with the reason.
     */
    @ParameterizedTest
    @FixtureSource
    void patternsALambdaChangesAreNotFixed(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            String rules = """
                    with domain spring {
                    from trace s where s.grammar == "httpSecurity" and s.kind == "Match" and s.method.owner.name == "fixture.handoff.held.HeldConfig"
                    select s.method.name, "/a/**" in s.patterns, "/b/**" in s.patterns
                    }
                    """;
            assertThat(rows(Queries.run("t", rules, scan.scan()).results().getFirst().render()))
                    .isEqualTo("-- 1 row, partial\n\"patternArrayChain\" | UNKNOWN | UNKNOWN"); // partial: the scan has handed chains
            List<String> unfixed = scan.relation(GrammarFacts.TRACE).diagnostics().stream()
                    .filter(diagnostic -> diagnostic.code().equals("TRACE_UNFIXED") && diagnostic.at().render().startsWith("fixture.handoff.held."))
                    .map(Diagnostic::message).sorted().toList();
            assertThat(unfixed).anyMatch(message -> message.contains("String[]{0: \"/a/**\"} not fixed: HeldConfig#patternArrayDirectChain captures it in "
                    + "HeldConfig#lambda$patternArrayDirectChain$0(String[]), which stores into its elements"));
            assertThat(unfixed).filteredOn(message -> message.contains("p0(paths) not fixed: HeldConfig#patternArrayChain captures it")).hasSize(2);
        }
    }

    /** The Java DSL reads the held chains as the text does: {@code matcherFor(c.root, "/b/**")} per chain. */
    @ParameterizedTest
    @FixtureSource
    void javaReadsAsTextDoes(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            Var<TraceStep<SecurityEffect>> c = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("c");
            Query<Row2<MethodRef, Tri>> chains = from(c).where(c.get(TraceStep.OUTCOME).eq("ROOT"))
                    .select(c.get(TraceStep.METHOD), HandoffTest.MATCHER_FOR.call(c.get(TraceStep.ROOT), Term.string("/b/**")));
            String text = """
                    with domain spring {
                    def matcherFor(root: Location, pattern: String) = exists trace s
                        where s.grammar == "httpSecurity" and s.root == root and s.kind == "SecurityMatcher" and pattern in s.patterns
                    from trace c
                    where c.grammar == "httpSecurity" and c.outcome == "ROOT"
                    select c.method, matcherFor(c.root, "/b/**")
                    }
                    """;
            assertThat(Queries.parse(chains.toText())).isEqualTo(Queries.parse(text));
            String java = chains.evaluate(scan.scan()).render();
            assertThat(java).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            for (String chain : List.of("listChain", "mapChain", "setterChain", "fieldChain", "capturedListChain", "nestedChain")) {
                assertThat(java.lines().filter(line -> line.startsWith("fixture.handoff.held.HeldConfig#" + chain + "(")).toList())
                        .singleElement().asString().endsWith("| UNKNOWN  [partial]");
            }
        }
    }

    /** The statement's summary (count and completeness) and its rows, without columns, diagnostics or evidence. */
    private static String rows(String rendered) {
        return rendered.lines().filter(line -> line.startsWith("-- ") || line.startsWith("\""))
                .map(line -> line.startsWith("-- ") ? line.replaceFirst(":.*", "") : line).collect(Collectors.joining("\n"));
    }
}
