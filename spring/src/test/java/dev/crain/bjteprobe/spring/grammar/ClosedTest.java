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
 * Library calls fail closed, and a JDK model applies only where no application override may run. On the fixtures'
 * {@code handoff} application, package {@code fixture.handoff.closed}: every chain sets {@code /a/**}, then hands its
 * pattern to code that, in the JDK or the override, replaces it with {@code /b/**}; the controls' code doesn't.
 *
 * <p>Read as written, every chain but the three controls would be {@code TRUE | TRUE | FALSE}, complete, which is
 * wrong. And a JDK model applied where an application class overrides it can make a chain vanish: in the three
 * {@code immutable*} chains, {@code EndlessCursor}, an application iterator, answers the JDK iterator's
 * {@code hasNext()}, so a tracer that trusted the model would loop without end and give no row, no trace step and no
 * diagnostic.
 */
class ClosedTest {
    static final String CHAINS = """
            with domain spring {
            def anyMatcher(root: Location) = exists trace s where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher"
            def matcherFor(root: Location, pattern: String) = exists trace s
                where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and pattern in s.patterns
            from trace c where c.outcome == "ROOT" and c.grammar == "httpSecurity" and c.method.owner.name == "fixture.handoff.closed.ClosedConfig"
            select c.method.name, anyMatcher(c.root), matcherFor(c.root, "/a/**"), matcherFor(c.root, "/b/**")
            orderedBy c.method.name
            }
            """;

    /** Per chain: has a matcher; an {@code /a/**} one; a {@code /b/**} one. */
    @ParameterizedTest
    @FixtureSource
    void libraryCallsFailClosedAndModelsYieldToOverrides(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            String rows = rows(Queries.run("t", CHAINS, scan.scan()).results().getFirst().render());
            String unknown = "TRUE | UNKNOWN | UNKNOWN";
            String asWritten = "TRUE | TRUE | FALSE";
            assertThat(rows).isEqualTo(String.join("\n",
                    "-- 17 rows, partial",
                    // LinkedHashMap's put, which PathCache inherits, calls its removeEldestEntry.
                    "\"callbackChain\" | " + unknown,
                    // A for-each over new LinkedList<>(src) writes into the holder src holds: a shallow copy.
                    "\"copiedForEachChain\" | " + unknown,
                    // new ArrayList<>(src).get(0)[0] = "/b/**" writes into p.
                    "\"copiedListChain\" | " + unknown,
                    // new HashMap<>(m).get("k")[0] = "/b/**" writes into p.
                    "\"copiedMapChain\" | " + unknown,
                    // Control: a copy of strings, set; the source isn't.
                    "\"copiedStringsChain\" | " + asWritten,
                    // A for-each over List.<String[]>of(p) writes into p.
                    "\"immutableListChain\" | " + unknown,
                    // The same over Map.of("k", p).values().
                    "\"immutableValuesChain\" | " + unknown,
                    // Control: the loop writes p, the matcher is a constant.
                    "\"immutableValuesConstantChain\" | " + asWritten,
                    // ConcurrentHashMap.keySet("/b/**").add("j") puts "/b/**", the view's default value.
                    "\"keySetDefaultChain\" | " + unknown,
                    // Control: PathLogger, made here, only reads.
                    "\"knownSinkChain\" | " + asWritten,
                    // A lambda of PathOp, not KeepPaths, is the receiver.
                    "\"lambdaReceiverChain\" | " + unknown,
                    // A library's consumer may be any: PathLogger, or a library class.
                    "\"librarySinkChain\" | " + unknown,
                    // PathList's get, PathIterable's iterator, PathMap's values run, not the models.
                    "\"overriddenGetChain\" | " + unknown,
                    "\"overriddenIteratorChain\" | " + unknown,
                    "\"overriddenValuesChain\" | " + unknown,
                    // A helper's m.values() on the PathMap it is given.
                    "\"overrideThroughParameterChain\" | " + unknown,
                    // The helper keeps p in the holder and throws it; the handler writes it.
                    "\"thrownKeptChain\" | " + unknown));

            List<String> diagnostics = scan.relation(GrammarFacts.TRACE).diagnostics().stream()
                    .filter(diagnostic -> diagnostic.at().render().startsWith("fixture.handoff.closed."))
                    .map(diagnostic -> diagnostic.code() + ": " + diagnostic.message()).distinct().sorted().toList();
            List<String> reasons = List.of(
                    "an element of new ConcurrentHashMap() not fixed: ClosedConfig#keySetDefaultChain calls ConcurrentHashMap#keySet(Object) on it, "
                            + "which may write into it",
                    "String[]{0: \"/a/**\"}[0] not fixed: ClosedConfig#librarySinkChain passes it to Consumer#accept(Object) (code no model or summary "
                            + "answers may run there), which may write into it",
                    // PathList overrides get, so ArrayList's add, which it inherits, may call back into it: no model answers that add.
                    "String[]{0: \"/a/**\"}[0] not fixed: ClosedConfig#overriddenGetChain calls PathList#add(Object) (code no model or summary answers "
                            + "may run there) on new PathList(String[]{0: \"/a/**\"}), which holds it, which may write into it",
                    "String[]{0: \"/a/**\"}[0] not fixed: ClosedConfig#overriddenIteratorChain passes it to PathIterable#iterator(), which stores into "
                            + "its elements",
                    "String[]{0: \"/a/**\"}[0] not fixed: ClosedConfig#overriddenValuesChain passes it to PathMap#values(), which stores into its elements",
                    // m may be a PathMap (its values() runs) or a PathCache (LinkedHashMap's values(), which may call back into it).
                    "String[]{0: \"/a/**\"}[0] not fixed: ClosedConfig#overrideThroughParameterChain passes it to ClosedHelpers#count(Map), which "
                            + "calls Map#values() (code no model or summary answers may run there) on new PathMap(String[]{0: \"/a/**\"}), which holds it, "
                            + "which may write into it",
                    "String[]{0: \"/a/**\"}[0] not fixed: ClosedConfig#lambdaReceiverChain passes it to PathOp#apply(String[]), which may write into it",
                    "String[]{0: \"/a/**\"}[0] not fixed: ClosedConfig#callbackChain calls PathCache#put(Object, Object) (code no model or summary "
                            + "answers may run there) on new PathCache(String[]{0: \"/a/**\"}), which holds it, which may write into it",
                    "String[]{0: \"/a/**\"}[0] not fixed: ClosedConfig#thrownKeptChain passes it to ClosedHelpers#keepAndThrow(PathsHolder), which "
                            + "throws new KeptThrown(String[]{0: \"/a/**\"}), which holds it, to its caller, whose handler may write into it");
            for (String reason : reasons) {
                assertThat(diagnostics).as(reason).anyMatch(message -> message.startsWith("TRACE_UNFIXED: httpSecurity: HTTP.") && message.contains(reason));
            }
            for (String control : List.of("copiedStringsChain", "immutableValuesConstantChain", "knownSinkChain")) {
                assertThat(diagnostics).noneMatch(message -> message.contains(control));
            }
        }
    }

    /** The Java DSL reads the chains as the text does. */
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
            for (String chain : List.of("immutableValuesChain", "immutableListChain", "overriddenValuesChain", "overriddenIteratorChain",
                    "overriddenGetChain", "overrideThroughParameterChain", "copiedListChain", "copiedMapChain", "copiedForEachChain",
                    "keySetDefaultChain", "thrownKeptChain", "librarySinkChain", "lambdaReceiverChain", "callbackChain")) {
                assertThat(java.lines().filter(line -> line.startsWith("fixture.handoff.closed.ClosedConfig#" + chain + "(")).toList())
                        .as(chain).singleElement().asString().endsWith("| UNKNOWN | UNKNOWN");
            }
            for (String control : List.of("immutableValuesConstantChain", "copiedStringsChain", "knownSinkChain")) {
                assertThat(java.lines().filter(line -> line.startsWith("fixture.handoff.closed.ClosedConfig#" + control + "(")).toList())
                        .as(control).singleElement().asString().endsWith("| TRUE | FALSE");
            }
        }
    }

    private static String rows(String rendered) {
        return rendered.lines().filter(line -> line.startsWith("-- ") || line.startsWith("\""))
                .map(line -> line.startsWith("-- ") ? line.replaceFirst(":.*", "") : line).collect(Collectors.joining("\n"));
    }
}
