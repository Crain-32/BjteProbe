package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import static dev.crain.bjteprobe.query.dsl.Def1.param;
import static dev.crain.bjteprobe.query.dsl.Dsl.from;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Def;
import dev.crain.bjteprobe.query.dsl.Dsl;
import dev.crain.bjteprobe.query.dsl.Exists2;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Term;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A chain handed to code the tracer doesn't follow is partial, a kept call's lambda is searched for matcher writers,
 * and {@code anyRequest()} among a chain's own matchers is a matcher of every request. On the fixtures'
 * {@code handoff} application ({@code fixture.handoff}), each chain starts with {@code /a/**}; where code the tracer
 * doesn't read sets {@code /b/**}, reading the chain as {@code /a/**} alone and complete would make "the chain has no
 * {@code /b/**} matcher" a wrong TRUE. It is UNKNOWN [partial] instead, or the matcher is read.
 */
class HandoffTest {
    private static final String CHAINS = """
            with domain spring {
            def anyMatcher(root: Location) = exists trace s where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher"
            def matcherFor(root: Location, pattern: String) = exists trace s
                where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and pattern in s.patterns
            def everyRequest(root: Location) = exists trace s
                where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and s.matcherKind == "ANY_REQUEST"
            from trace c where c.outcome == "ROOT" and c.grammar == "httpSecurity" and c.method.owner.name == "fixture.handoff.HandoffConfig"
            select c.method.name, anyMatcher(c.root), matcherFor(c.root, "/a/**"), matcherFor(c.root, "/b/**"), everyRequest(c.root)
            orderedBy c.method.name
            }
            """;

    /**
     * Per chain: has a matcher; has an {@code /a/**} one; has a {@code /b/**} one; has an every-request one. Reading
     * only the code the chain's method shows would make every row complete, the {@code /b/**} column FALSE for
     * {@code interfaceChain}, {@code channelAndChain} and {@code capturedChain}, and the first column FALSE for
     * {@code authorizationServerChain}: wrong. Leaving {@code anyRequest()} unread would make {@code anyRequestChain}
     * partial ({@code TRACE_UNREAD_MATCHER}).
     */
    @ParameterizedTest
    @FixtureSource
    void aChainHandedOnIsPartialAndAKeptLambdaIsSearched(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            String rows = rows(Queries.run("t", CHAINS, scan.scan()).results().getFirst().render());
            String partial = "UNKNOWN  [partial]";
            boolean channelAnd = fixture.bootMajor() < 4;
            boolean security7 = fixture.bootMajor() >= 4;
            List<String> expected = new java.util.ArrayList<>();
            // anyRequest() among the chain's matchers: /a/** and every request, complete.
            expected.add("\"anyRequestChain\" | TRUE | TRUE | FALSE | TRUE");
            // (a) or (b, c): Security 7 has no applyDefaultSecurity; its lambda form is searched, and the matcher it sets read.
            expected.add(security7 ? "\"authorizationServerChain\" | TRUE | UNKNOWN | UNKNOWN | FALSE"
                    : "\"authorizationServerChain\" | UNKNOWN | UNKNOWN | UNKNOWN | " + partial);
            // (b, c): the lambda captured the HttpSecurity: both matchers are read (the second replaces the first in Security).
            expected.add("\"capturedChain\" | TRUE | TRUE | TRUE | FALSE");
            if (channelAnd) {
                // (b): the channel registry's and() returns the HttpSecurity; the matcher set on it is read.
                expected.add("\"channelAndChain\" | TRUE | TRUE | TRUE | FALSE");
            }
            // A kept lambda that can't reach the matcher: complete. (A row marks [partial] once, on its last column.)
            expected.add("\"channelOnlyChain\" | TRUE | TRUE | FALSE | FALSE");
            // (a): handed through an interface.
            expected.add("\"interfaceChain\" | TRUE | TRUE | UNKNOWN | " + partial);
            assertThat(rows).isEqualTo("-- " + expected.size() + " rows, partial\n" + String.join("\n", expected));

            Rows<TraceStep<?>> trace = scan.relation(GrammarFacts.TRACE);
            // fixture.handoff.held's are HeldTest's, fixture.handoff.escapes's EscapesTest's, fixture.handoff.shapes's
            // ShapesTest's.
            List<String> handed = trace.diagnostics().stream().filter(diagnostic -> diagnostic.code().equals("TRACE_HANDED")
                            && !diagnostic.at().render().startsWith("fixture.handoff.held.")
                            && !diagnostic.at().render().startsWith("fixture.handoff.escapes.")
                            && !diagnostic.at().render().startsWith("fixture.handoff.shapes.")
                            && !diagnostic.at().render().startsWith("fixture.handoff.fielded."))
                    .map(Diagnostic::message).sorted().toList();
            List<String> wanted = new java.util.ArrayList<>(List.of(
                    "httpSecurity: HTTP.customize(p0(http)) hands a value of the chain to fixture.handoff.ChainCustomizer#customize, which the tracer "
                            + "doesn't follow; what it does with the chain is not traced"));
            if (!security7) {
                wanted.addFirst("httpSecurity: HTTP.applyDefaultSecurity(p0(http)) hands a value of the chain to org.springframework.security.oauth2.server."
                        + "authorization.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration#applyDefaultSecurity, which the tracer "
                        + "doesn't follow; what it does with the chain is not traced");
            }
            assertThat(handed).isEqualTo(wanted);
            // The lambdas searched: the channel registry's and() returns to the HttpSecurity, read past requiresChannel.
            if (channelAnd) {
                assertThat(trace.diagnostics()).extracting(Diagnostic::message).anyMatch(message -> message.startsWith(
                        "httpSecurity: HTTP|CONFIGURER.and reads past requiresChannel, which the grammar doesn't recognise")
                        && message.endsWith("so its SecurityMatcher steps are complete"));
            }
            assertThat(trace.diagnostics()).extracting(Diagnostic::code).doesNotContain("TRACE_UNREAD_MATCHER");
        }
    }

    /** {@code matcherFor(root, pattern)}, as the text writes it. */
    static final Exists2<Location, String> MATCHER_FOR = Def.exists("matcherFor", param("root", Builtins.LOCATION), param("pattern", Prim.STRING),
            (root, pattern) -> {
                Var<TraceStep<SecurityEffect>> s = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s");
                return from(s).where(s.get(TraceStep.ROOT).eq(root).and(s.get(TraceStep.KIND).eq("SecurityMatcher"))
                        .and(Dsl.in(pattern, s.get(WebSecurityEffect.PATTERNS))));
            });

    /**
     * The Java DSL says the same: each chain's {@code /b/**} matcher, and the every-request matchers, read in Java give
     * the text's rows, completeness and text.
     */
    @ParameterizedTest
    @FixtureSource
    void javaReadsAsTextDoes(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            Var<TraceStep<SecurityEffect>> c = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("c");
            Query<Row2<MethodRef, Tri>> chains = from(c).where(c.get(TraceStep.OUTCOME).eq("ROOT"))
                    .select(c.get(TraceStep.METHOD), MATCHER_FOR.call(c.get(TraceStep.ROOT), Term.string("/b/**")));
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
            assertThat(chains.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            assertThat(chains.evaluate(scan.scan()).render()).contains("fixture.handoff.HandoffConfig#interfaceChain(", "| UNKNOWN  [partial]");

            Var<TraceStep<SecurityEffect>> s = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s");
            Query<Row2<MethodRef, java.util.List<String>>> every = from(s).where(s.get(TraceStep.KIND).eq("SecurityMatcher")
                    .and(s.get(WebSecurityEffect.MATCHER_KIND).eq(MatcherKind.ANY_REQUEST))).select(s.get(TraceStep.METHOD), s.get(WebSecurityEffect.PATTERNS));
            String everyText = """
                    with domain spring {
                    from trace s
                    where s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and s.matcherKind == "ANY_REQUEST"
                    select s.method, s.patterns
                    }
                    """;
            assertThat(Queries.parse(every.toText())).isEqualTo(Queries.parse(everyText));
            // Partial: the handed chains may have matchers of any kind the trace doesn't see.
            assertThat(rows(every.evaluate(scan.scan()).render())).startsWith("-- 1 row, partial");
            assertThat(every.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", everyText, scan.scan()).results().getLast().render());
            assertThat(every.evaluate(scan.scan()).render()).contains("fixture.handoff.HandoffConfig#anyRequestChain(");
        }
    }

    /** The statement's summary (count and completeness) and its rows, without columns, diagnostics or evidence. */
    private static String rows(String rendered) {
        return rendered.lines().filter(line -> line.startsWith("-- ") || line.startsWith("\""))
                .map(line -> line.startsWith("-- ") ? line.replaceFirst(":.*", "") : line).collect(Collectors.joining("\n"));
    }

    /**
     * A chain's rules in a customizer held in a static field: the tracer follows the customizing call into a lambda or
     * method reference written there, not a field's value, so the chain is handed to the customizer, partial, and
     * TRACE_HANDED names the customizer and why, not the call (which the tracer does follow).
     */
    @ParameterizedTest
    @FixtureSource
    void aCustomizerInAStaticFieldIsNamed(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "handoff")) {
            List<String> handed = scan.relation(GrammarFacts.TRACE).diagnostics().stream()
                    .filter(diagnostic -> diagnostic.code().equals("TRACE_HANDED") && diagnostic.at().render().startsWith("fixture.handoff.fielded."))
                    .map(Diagnostic::message).distinct().toList();
            assertThat(handed).containsExactly("httpSecurity: HTTP.authorizeHttpRequests(FieldedRulesConfig.RULES) hands the chain to the customizer it "
                    + "is given, FieldedRulesConfig.RULES, a static field's value, which the tracer doesn't follow (it follows a lambda or method "
                    + "reference written there); what the customizer does with the chain is not traced");
        }
    }
}
