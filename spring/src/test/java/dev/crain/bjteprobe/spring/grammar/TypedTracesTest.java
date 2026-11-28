package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.StableId;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Row3;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Domain;
import dev.crain.bjteprobe.query.schema.EnumType;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Typed traces: the {@code trace} relation's rows keep their grammar's typed effect, and each grammar declares
 * attributes of its steps. Text narrows in the where clause, checked when the query is; Java narrows where it binds a
 * variable, checked by javac.
 */
class TypedTracesTest {
    /**
     * A family of every grammar, to try the mechanism {@link WebSecurityEffect} uses on a parent of grammars that don't
     * share one: an attribute declared on a parent effect type reads on every grammar whose effects extend it. Declared
     * once, for the test JVM, and registered by no domain, so read wherever {@code trace} is.
     */
    static final EffectFamily<Effect> EVERY = EffectFamily.of(Effect.class);
    static final Attr<TraceStep<? extends Effect>, String> EFFECT_NAME = EVERY.attr("effectName", Prim.STRING, Effect::kind);

    /** The problems' codes of {@code text}, checked in the spring domain, where {@code trace} is. */
    private static List<String> codes(String text) {
        return Queries.check(Queries.parse("t", spring(text)), Schema.installed(), Optional.empty()).problems().stream().map(Problem::code).toList();
    }

    private static String message(String text) {
        return Queries.check(Queries.parse("t", spring(text)), Schema.installed(), Optional.empty()).problems().getFirst().message();
    }

    private static String spring(String text) {
        return "with domain spring {\n" + text + "\n}\n";
    }

    /**
     * The grammars' steps are the spring.grammar domain's, as {@code trace} is, and so are the types their attributes
     * declare: a definition names {@code MatcherKind} only inside {@code with domain spring}.
     */
    @Test
    void theGrammarsAreTheSpringGrammarDomains() {
        Schema schema = Schema.installed();
        Domain grammar = Domain.of("spring.grammar");
        assertThat(schema.domainOf(GrammarFacts.TRACE)).contains(grammar);
        assertThat(GrammarFacts.GRAMMARS).allSatisfy(each -> assertThat(schema.domainOf(each.variant())).contains(grammar));
        assertThat(schema.domainsOf(EnumType.of(MatcherKind.class))).containsExactly(grammar);
        assertThat(schema.domainsOf(EnumType.of(SecurityEffect.Api.class))).containsExactly(grammar);
        String matching = "def matching(k: MatcherKind) = from trace s where s.grammar == \"httpSecurity\" and s.matcherKind == k select s";
        assertThat(codes(matching)).isEmpty();
        assertThat(Queries.check(Queries.parse("t", matching), schema, Optional.empty()).problems().stream().map(Problem::code))
                .contains("UNKNOWN_TYPE");
    }

    /**
     * Java narrows at the source: the variable is typed by the grammar's steps, and prints its narrowing as text writes
     * it, in the spring domain, whose trace it reads.
     */
    @Test
    void javaNarrowsAtTheSource() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            Var<TraceStep<SecurityEffect>> s = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s");
            Query<Row3<MethodRef, MatcherKind, String>> matchers = from(s).where(s.get(TraceStep.KIND).eq("Match"))
                    .select(s.get(TraceStep.METHOD), s.get(WebSecurityEffect.MATCHER_KIND), s.get(WebSecurityEffect.HTTP_METHOD));
            String text = """
                    with domain spring {
                        from trace s
                        where s.grammar == "httpSecurity" and s.kind == "Match"
                        select s.method, s.matcherKind, s.httpMethod
                    }
                    """;
            assertThat(matchers.toText()).isEqualTo(text);
            assertThat(Queries.parse(matchers.toText())).isEqualTo(matchers.document());
            assertThat(matchers.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            assertThat(matchers.rows(scan.scan())).extracting(row -> row.value().second()).contains(MatcherKind.REQUEST, MatcherKind.CUSTOM,
                    MatcherKind.PATH_PATTERN, MatcherKind.DISPATCHER_TYPE);
            assertThat(matchers.rows(scan.scan())).extracting(row -> row.value().third()).containsOnlyOnce("POST");

            // A typed constant is written as its name.
            Query<Row2<String, MatcherKind>> request = from(s).where(s.get(WebSecurityEffect.MATCHER_KIND).eq(MatcherKind.REQUEST)
                    .and(s.get(TraceStep.KIND).eq("SecurityMatcher"))).select(s.get(TraceStep.KIND), s.get(WebSecurityEffect.MATCHER_KIND));
            assertThat(request.toText()).contains("where s.grammar == \"httpSecurity\" and s.matcherKind == \"REQUEST\" and s.kind == \"SecurityMatcher\"");
            // 13, with webChain's and api's securityMatchers.
            assertThat(request.rows(scan.scan())).hasSize(13);
        }
    }

    /**
     * An attribute of a parent effect type reads on a variable of one grammar (Term.get takes an attribute of a
     * supertype), and on a union of the parent's grammars, typed by the parent.
     */
    @Test
    void aFamilysAttributeReadsOnEveryMember() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            Var<TraceStep<SecurityEffect>> security = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s");
            assertThat(from(security).select(security.get(EFFECT_NAME)).toText()).contains("select s.effectName");

            Var<TraceStep<? extends Effect>> s = GrammarFacts.TRACE.of(EVERY.union(List.of(HttpSecurityGrammar.GRAMMAR, HttpClientGrammar.GRAMMAR))).as("s");
            Query<Row2<String, String>> both = from(s).where(s.get(TraceStep.KIND).ne("")).select(s.get(TraceStep.GRAMMAR), s.get(EFFECT_NAME));
            String text = """
                    with domain spring {
                        from trace s
                        where (s.grammar == "httpSecurity" or s.grammar == "httpClient") and s.kind != ""
                        select s.grammar, s.effectName
                    }
                    """;
            assertThat(both.toText()).isEqualTo(text);
            assertThat(both.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            assertThat(both.rows(scan.scan())).extracting(row -> row.value().first()).contains("httpSecurity", "httpClient");
            assertThat(both.rows(scan.scan())).allSatisfy(row -> assertThat(row.value().second()).isNotNull());
        }
    }

    /**
     * The web security parent: its attributes are declared once, on {@link WebSecurityEffect}, and read on a variable of
     * the servlet grammar and on the union of the grammars that extend it, which Java builds with a static call on the
     * parent, typed by it. Text writes the union as the {@code or} of grammar ids; a union of one grammar is its
     * narrowing.
     */
    @Test
    void theWebSecurityParentDeclaresTheSharedAttributesAndBuildsTheUnion() {
        assertThat(GrammarFacts.FAMILIES).contains(WebSecurityEffect.family());
        assertThat(Schema.installed().domainOf(HttpSecurityGrammar.GRAMMAR.variant())).contains(Domain.of("spring.grammar"));
        assertThat(WebSecurityEffect.family().members()).containsExactly(HttpSecurityGrammar.GRAMMAR.variant(),
                ServerHttpSecurityGrammar.GRAMMAR.variant());
        assertThat(HttpSecurityGrammar.GRAMMAR.variant().ownAttributes()).extracting(Attr::name).doesNotContain("matcherKind", "patterns", "rule");
        assertThat(HttpSecurityGrammar.GRAMMAR.variant().attribute("matcherKind")).contains(WebSecurityEffect.MATCHER_KIND);
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true)) {
            Var<TraceStep<? extends WebSecurityEffect>> s = GrammarFacts.TRACE.of(WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR)).as("s");
            Query<Row2<String, List<String>>> rules = from(s).where(s.get(TraceStep.KIND).eq("Access"))
                    .select(s.get(WebSecurityEffect.RULE), s.get(WebSecurityEffect.RULE_ARGS));
            String text = """
                    with domain spring {
                        from trace s
                        where s.grammar == "httpSecurity" and s.kind == "Access"
                        select s.rule, s.ruleArgs
                    }
                    """;
            assertThat(rules.toText()).isEqualTo(text);
            assertThat(Queries.parse(rules.toText())).isEqualTo(rules.document());
            assertThat(rules.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            assertThat(rules.rows(scan.scan())).extracting(row -> row.value().first()).contains("permitAll", "hasRole");
        }
    }

    /**
     * A rule's matcher: the index of the Match or AnyRequest step its receiver leads to, past the steps with no effect
     * ({@link TraceStep#subject}); no value for a rule whose receiver leads to another effect or to none, nor on a step
     * that isn't a rule.
     */
    @Test
    void aRuleFindsItsMatcherPastStepsWithNoEffect() {
        SecurityEffect.Access rule = new SecurityEffect.Access("hasRole", List.of(), Optional.empty());
        SecurityEffect.Match match = new SecurityEffect.Match(MatcherKind.REQUEST, Optional.empty(), List.of(), Optional.empty());
        assertThat(WebSecurityEffect.MATCHER.get(step(rule, new TraceStep.Subject<>(4, new SecurityEffect.AnyRequest())))).isEqualTo(4L);
        assertThat(WebSecurityEffect.MATCHER.get(step(new SecurityEffect.Not(rule), new TraceStep.Subject<>(2, match)))).isEqualTo(2L);
        assertThat(WebSecurityEffect.MATCHER.get(step(rule, new TraceStep.Subject<>(1, new SecurityEffect.Authorize(SecurityEffect.Api.MANAGER)))))
                .isNull();
        assertThat(WebSecurityEffect.MATCHER.get(step(rule, null))).isNull();
        assertThat(WebSecurityEffect.MATCHER.get(step(match, new TraceStep.Subject<>(1, new SecurityEffect.AnyRequest())))).isNull();
    }

    private static TraceStep<SecurityEffect> step(SecurityEffect effect, TraceStep.Subject<SecurityEffect> subject) {
        Location at = Location.member("com.acme.Config", "chain()");
        return new TraceStep<>(StableId.of("trace", "probe"), "httpSecurity", MethodRef.of(TypeName.of("com.acme.Config"), "chain", "()V"), at,
                5, 4, 0, "RECOGNISED", "RULE", "hasRole", "", Optional.of(effect), "", at, "", Optional.ofNullable(subject));
    }

    /** Text narrows in the where clause, and the checker says what's missing. */
    @Test
    void textNarrowsInTheWhereClause() {
        assertThat(codes("from trace s where s.grammar == \"httpSecurity\" select s.matcherKind, s.patterns[0]")).isEmpty();
        assertThat(message("from trace s select s.matcherKind")).isEqualTo("s.matcherKind needs to know which grammar s is: narrow s first, with "
                + "'s.grammar == \"httpSecurity\" and ...' in the where clause, or read it on httpSecurity's rows only, with no value on the others: "
                + "s.*httpSecurity.matcherKind (matcherKind is an attribute of httpSecurity, serverHttpSecurity; for several, write "
                + "'s.grammar == \"httpSecurity\" or s.grammar == \"serverHttpSecurity\"')");
        assertThat(codes("from trace s where s.grammar == \"httpClient\" select s.matcherKind")).containsExactly("NO_SUCH_ATTRIBUTE");
        assertThat(codes("from trace s where s.grammar == \"httpSecurity\" or s.grammar == \"httpClient\" select s.matcherKind"))
                .containsExactly("NEEDS_NARROWING");
        assertThat(codes("from trace s where s.grammar == \"httpSecurity\" or s.grammar == \"httpClient\" select s.httpMethod")).isEmpty();
        assertThat(codes("from trace s where s.grammar == \"http-security\" select s")).containsExactly("UNKNOWN_VARIANT");
        assertThat(codes("from trace s where s.grammar == \"httpSecurity\" and s.matcherKind == \"ANTT\" select s")).containsExactly("UNKNOWN_CONSTANT");
        assertThat(codes("from trace s select s.*httpSecurity.matcherKind, s.*httpClient.url")).isEmpty();
        assertThat(codes("from trace s select s.*serverHttpSecurity.matcherKind")).isEmpty();
        assertThat(codes("from trace s select s.*rsocketSecurity.matcherKind")).containsExactly("UNKNOWN_VARIANT");
    }

    /**
     * Java checks eagerly: javac rejects another grammar's attribute on a narrowed variable, and a grammar's attribute
     * on a variable that isn't narrowed. The Java DSL has no where form that leaves the narrowing to the checker.
     */
    @Test
    void aWrongGrammarsAttributeDoesntCompile(@TempDir Path dir) throws IOException {
        String header = """
                import dev.crain.bjteprobe.query.dsl.Var;
                import dev.crain.bjteprobe.spring.grammar.*;
                class Probe {
                    void probe() {
                        Var<TraceStep<SecurityEffect>> s = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("s");
                        Var<TraceStep<?>> any = GrammarFacts.TRACE.as("any");
                """;
        assertThat(compile(dir.resolve("ok"), header + "s.get(HttpSecurityGrammar.API); s.get(WebSecurityEffect.MATCHER_KIND); s.get(TraceStep.KIND); "
                + "any.get(TraceStep.KIND); }}")).isEmpty();
        assertThat(compile(dir.resolve("other"), header + "s.get(HttpClientGrammar.URL); }}")).contains("error");
        assertThat(compile(dir.resolve("unnarrowed"), header + "any.get(HttpSecurityGrammar.API); }}")).contains("error");
        assertThat(compile(dir.resolve("parentUnnarrowed"), header + "any.get(WebSecurityEffect.MATCHER_KIND); }}")).contains("error");

        // The union is a static call on the parent, typed by it: only the parent's attributes read on it, and only a
        // grammar whose effects are web security's is a member.
        String union = header + "Var<TraceStep<? extends WebSecurityEffect>> web = GrammarFacts.TRACE.of(WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR)).as(\"w\");\n";
        assertThat(compile(dir.resolve("union"), union + "web.get(WebSecurityEffect.PATTERNS); web.get(TraceStep.KIND); }}")).isEmpty();
        assertThat(compile(dir.resolve("unionServletOnly"), union + "web.get(HttpSecurityGrammar.API); }}")).contains("error");
        assertThat(compile(dir.resolve("unionClient"), header + "WebSecurityEffect.union(HttpClientGrammar.GRAMMAR); }}")).contains("error");
    }

    /** javac's errors for {@code source}, compiled against the test's class path; empty when it compiles. */
    private static String compile(Path dir, String source) throws IOException {
        Path file = Files.createDirectories(dir).resolve("Probe.java");
        Files.writeString(file, source);
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-d", Files.createDirectories(dir.resolve("classes")).toString(),
                "-classpath", System.getProperty("java.class.path"), "-proc:none", file.toString());
        return status == 0 ? "" : errors.toString(StandardCharsets.UTF_8);
    }
}
