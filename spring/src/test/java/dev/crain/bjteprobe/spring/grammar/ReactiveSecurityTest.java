package dev.crain.bjteprobe.spring.grammar;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.dataflow.grammar.Effect;
import dev.crain.bjteprobe.dataflow.grammar.Trace;
import dev.crain.bjteprobe.dataflow.grammar.Trace.Outcome;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row3;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.grammar.WebSecurityEffect.MatcherKind;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The reactive security grammar ({@code serverHttpSecurity}) on the fixtures' WebFlux security configuration, and the
 * union of the two security stacks, which {@link WebSecurityEffect} implements.
 */
class ReactiveSecurityTest {
    private static final String UNION = "(s.grammar == \"httpSecurity\" or s.grammar == \"serverHttpSecurity\")";

    @ParameterizedTest
    @FixtureSource
    void tracesMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            List<Trace<ReactiveSecurityState, ReactiveSecurityEffect>> traces = Traces.reactiveSecurity(scan.facts());
            StringBuilder out = new StringBuilder("# ").append(ServerHttpSecurityGrammar.GRAMMAR.name()).append(": ")
                    .append(Arrays.stream(ReactiveSecurityState.values())
                            .map(state -> state.name() + " " + ServerHttpSecurityGrammar.GRAMMAR.unrecognised(state).render())
                            .collect(Collectors.joining(", ")))
                    .append('\n');
            traces.forEach(trace -> out.append(trace.render()).append('\n'));
            Golden.assertMatches("grammar-reactive/" + fixture.name() + ".txt", out.toString());
            assertThat(traces).hasSize(3);
        }
    }

    /** The reactive queries (security-reactive.query): the grammar's attributes, the union, the web type, the facts. */
    @ParameterizedTest
    @FixtureSource
    void queriesMatchGolden(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Golden.assertMatches("queries/security-reactive/" + fixture.name() + ".txt", QueryFile.run(scan, "security-reactive.query"));
        }
    }

    /**
     * Both idioms give the same effects: 2.7's web chain is an and() chain, 4.2's uses Customizers. The and() chain's
     * {@code frameOptions().disable()} is traced (an opaque nested spec, resolved by {@code disable()}), where the
     * Customizer form's lambda isn't followed, so 2.7 has one more Disable.
     */
    @Test
    void bothIdiomsGiveTheSameEffects() {
        List<String> and = effects("boot-2.7", "webChain");
        List<String> customizer = effects("boot-4.2", "webChain");
        assertThat(and).isEqualTo(Stream.concat(customizer.stream(), Stream.of("Disable")).toList());
        assertThat(effects("boot-2.7", "apiChain")).isEqualTo(effects("boot-3.5", "apiChain")).isEqualTo(effects("boot-4.2", "apiChain"));
        assertThat(effects("boot-4.2", "apiChain")).contains("SecurityMatcher(PATH_PATTERN, [\"/api/**\"])",
                "Match(PATH_PATTERN, HttpMethod.DELETE, [\"/api/**\"])", "Match(CUSTOM, [new InternalNetworkMatcher()])", "AnyRequest",
                "Access(hasIpAddress, [\"10.0.0.0/8\"])", "BearerToken(JWT)", "Configure(csrf)", "Disable",
                "AddFilter(AT, new AuditWebFilter(), SecurityWebFiltersOrder.AUTHENTICATION)");
    }

    /**
     * keepSelf, else a nested opaque frame: an unknown nested spec ({@code hsts()}, {@code frameOptions()}) is opaque in a
     * scope of its own, so its {@code and()} or {@code disable()} closes that scope, back to the headers spec, and the
     * headers spec's {@code and()} returns to ServerHttpSecurity, where {@code build()} is recognised. A setting that
     * returns ServerHttpSecurity keeps it.
     */
    @Test
    void anUnknownNestedSpecClosesItsOwnLevel() {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named("boot-2.7"), true)) {
            Trace<ReactiveSecurityState, ReactiveSecurityEffect> webChain = trace(scan, "webChain");
            List<Trace.Step<ReactiveSecurityState, ReactiveSecurityEffect>> web = webChain.steps();
            List<String> tail = web.subList(web.size() - 8, web.size()).stream()
                    .map(step -> step.state() + "." + step.method() + " " + step.outcome() + step.effect().map(effect -> " " + effect.render()).orElse(""))
                    .toList();
            assertThat(tail).containsExactly("HTTP.headers RECOGNISED Configure(headers)", "SPEC.hsts OPAQUE", "HTTP|SPEC.includeSubdomains OPAQUE",
                    "SPEC.and RESOLVED", "SPEC.frameOptions OPAQUE", "SPEC.disable RESOLVED Disable", "SPEC.and RECOGNISED", "HTTP.build RECOGNISED");
            assertThat(web.get(web.size() - 5).skipped()).extracting(Trace.Step::method).containsExactly("hsts", "includeSubdomains");
            assertThat(webChain.partialChains()).as("a chain that read past calls is partial").isNotEmpty();

            List<Trace.Step<ReactiveSecurityState, ReactiveSecurityEffect>> api = trace(scan, "apiChain").steps();
            Trace.Step<ReactiveSecurityState, ReactiveSecurityEffect> kept = api.stream().filter(step -> step.method().equals("securityContextRepository"))
                    .findFirst().orElseThrow();
            assertThat(kept.outcome()).isEqualTo(Outcome.KEPT);
            assertThat(api.get(kept.index() + 1).state()).isEqualTo("HTTP");
            assertThat(api.get(kept.index() + 1).outcome()).isEqualTo(Outcome.RECOGNISED);
        }
    }

    /**
     * The union of the two stacks, typed by the parent: in Java a static call on {@link WebSecurityEffect}, in text the
     * {@code or} of grammar ids. The parent's attributes read on every row without a qualifier.
     */
    @ParameterizedTest
    @FixtureSource
    void theUnionReadsTheParentsAttributes(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, true)) {
            Var<TraceStep<? extends WebSecurityEffect>> s = GrammarFacts.TRACE
                    .of(WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR, ServerHttpSecurityGrammar.GRAMMAR)).as("s");
            Query<Row3<String, MatcherKind, List<String>>> matchers = from(s).where(s.get(TraceStep.KIND).eq("Match"))
                    .select(s.get(TraceStep.GRAMMAR), s.get(WebSecurityEffect.MATCHER_KIND), s.get(WebSecurityEffect.PATTERNS));
            String text = """
                    with domain spring {
                        from trace s
                        where %s and s.kind == "Match"
                        select s.grammar, s.matcherKind, s.patterns
                    }
                    """.formatted(UNION);
            assertThat(matchers.toText()).isEqualTo(text);
            assertThat(Queries.parse(matchers.toText())).isEqualTo(matchers.document());
            assertThat(matchers.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
            assertThat(matchers.rows(scan.scan())).extracting(row -> row.value().first()).contains("httpSecurity", "serverHttpSecurity");
            assertThat(matchers.rows(scan.scan())).filteredOn(row -> row.value().first().equals("serverHttpSecurity"))
                    .extracting(row -> row.value().second() + " " + row.value().third())
                    .contains("PATH_PATTERN [/api/**]", "PATH_PATTERN [/web/login, /web/public/**]", "CUSTOM null");

            // Rules, tokens and filters read the same way on both stacks; the reactive access(manager) is a tree too.
            String rules = """
                    with domain spring {
                    from trace s
                    where %s and (s.kind == "Match" or s.kind == "Access" or s.kind == "BearerToken" or s.kind == "AddFilter")
                    select s.grammar, s.kind, s.httpMethod, s.rule, s.manager, s.tokenFormat, s.filterPosition, s.filterType
                    }
                    """.formatted(UNION);
            String rendered = Queries.run("t", rules, scan.scan()).results().getLast().render();
            assertThat(rendered).contains("\"serverHttpSecurity\" | \"Match\" | \"DELETE\" | UNKNOWN",
                    "\"serverHttpSecurity\" | \"Access\" | UNKNOWN | \"access\" | \"hasRole(\\\"AUDITOR\\\")\"",
                    "\"serverHttpSecurity\" | \"BearerToken\" | UNKNOWN | UNKNOWN | UNKNOWN | JWT",
                    "\"serverHttpSecurity\" | \"AddFilter\" | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | AT | fixture.reactive.AuditWebFilter");
        }
    }

    /**
     * Text checks lazily: an attribute both stacks share reads bare on the union; one only a stack has needs narrowing,
     * by a later conjunct or a grammar qualifier at the point of use.
     */
    @Test
    void aStacksOwnAttributeNeedsNarrowingOnTheUnion() {
        String union = "from trace s where " + UNION;
        assertThat(codes(union + " select s.matcherKind, s.httpMethod, s.patterns[0], s.rule, s.ruleArgs, s.negatedRule, s.configurer, s.mechanism, "
                + "s.tokenFormat, s.setting, s.settingArgs, s.manager, s.managerOps, s.filterPosition, s.filterType, s.matcherType")).isEmpty();
        assertThat(codes(union + " select s.anchorOrder")).containsExactly("NEEDS_NARROWING");
        assertThat(codes(union + " select s.api")).containsExactly("NEEDS_NARROWING");
        assertThat(codes(union + " select s.*serverHttpSecurity.anchorOrder, s.*httpSecurity.anchorType, s.*httpSecurity.api")).isEmpty();
        assertThat(codes(union + " and s.grammar == \"serverHttpSecurity\" select s.anchorOrder")).isEmpty();
        assertThat(codes("from trace s where s.grammar == \"serverHttpSecurity\" select s.anchorOrder, s.matcherKind, s.tokenFormat")).isEmpty();
        assertThat(codes("from trace s where s.grammar == \"serverHttpSecurity\" select s.api")).containsExactly("NO_SUCH_ATTRIBUTE");
    }

    /**
     * Java checks eagerly: {@code WebSecurityEffect.union(servlet, reactive)} compiles and reads the parent's attributes;
     * a stack's own attribute on it doesn't compile, nor does a union with a grammar whose effects aren't web security's.
     */
    @Test
    void theJavaUnionTakesOnlyWebSecurityGrammars(@TempDir Path dir) throws IOException {
        String header = """
                import dev.crain.bjteprobe.query.dsl.Var;
                import dev.crain.bjteprobe.spring.grammar.*;
                class Probe {
                    void probe() {
                        Var<TraceStep<? extends WebSecurityEffect>> web = GrammarFacts.TRACE.of(
                                WebSecurityEffect.union(HttpSecurityGrammar.GRAMMAR, ServerHttpSecurityGrammar.GRAMMAR)).as("w");
                        Var<TraceStep<ReactiveSecurityEffect>> reactive = GrammarFacts.TRACE.of(ServerHttpSecurityGrammar.GRAMMAR).as("r");
                """;
        assertThat(compile(dir.resolve("ok"), header + "web.get(WebSecurityEffect.MATCHER_KIND); web.get(WebSecurityEffect.TOKEN_FORMAT); "
                + "web.get(WebSecurityEffect.MANAGER); reactive.get(ServerHttpSecurityGrammar.ANCHOR_ORDER); reactive.get(WebSecurityEffect.PATTERNS); "
                + "}}")).isEmpty();
        assertThat(compile(dir.resolve("reactiveOnUnion"), header + "web.get(ServerHttpSecurityGrammar.ANCHOR_ORDER); }}")).contains("error");
        assertThat(compile(dir.resolve("servletOnReactive"), header + "reactive.get(HttpSecurityGrammar.API); }}")).contains("error");
        assertThat(compile(dir.resolve("client"), header + "WebSecurityEffect.union(ServerHttpSecurityGrammar.GRAMMAR, HttpClientGrammar.GRAMMAR); }}"))
                .contains("error");
    }

    private static List<String> effects(String fixture, String method) {
        try (FixtureScan scan = FixtureScan.of(Fixtures.named(fixture), true)) {
            return trace(scan, method).effects().stream().map(Effect::render).toList();
        }
    }

    private static Trace<ReactiveSecurityState, ReactiveSecurityEffect> trace(FixtureScan scan, String method) {
        MethodRef ref = scan.index().type(TypeName.of("fixture.reactive.ReactiveSecurityConfig")).orElseThrow().methods(method).getFirst().ref();
        return Traces.of(scan.facts(), ServerHttpSecurityGrammar.GRAMMAR, ref);
    }

    /** The problems' codes of {@code text}, checked in the spring domain, where {@code trace} is. */
    private static List<String> codes(String text) {
        return Queries.check(Queries.parse("t", "with domain spring {\n" + text + "\n}\n"), Schema.installed(), Optional.empty()).problems().stream()
                .map(Problem::code).toList();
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
