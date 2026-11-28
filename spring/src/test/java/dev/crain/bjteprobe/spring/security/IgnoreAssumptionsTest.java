package dev.crain.bjteprobe.spring.security;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Assumptions;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.environment.ConfigAssumptions;
import dev.crain.bjteprobe.spring.grammar.GrammarFacts;
import dev.crain.bjteprobe.spring.grammar.HttpSecurityGrammar;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.web.Handler;
import dev.crain.bjteprobe.spring.web.Handlers;
import dev.crain.bjteprobe.spring.web.WebFunctions;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * An {@code Ignore} step's {@code request} reads the statement's assumptions, as {@code enabled(b)} does. A customizer
 * that surely runs under them is sure; one that surely doesn't contributes nothing, in either reading; one that may run
 * is in the upper reading only. So a raw read of the steps, with no {@code enabled(b)}, doesn't over-claim, and the
 * union is assumption-aware: two {@code @Profile("dev")} customizers that only together take a request do so under
 * {@code profiles("dev")}, and one surely off leaves the other steps' upper reading.
 *
 * <p>A step whose lower reading were "where this step's customizer runs" (the sure ignores and its own customizer's,
 * whatever was assumed) would make the raw read TRUE under {@code profiles("prod")} (a wrong TRUE), leave
 * {@code fixture.findings.ignoredtogether} UNKNOWN under {@code profiles("dev")}, and keep the findings scan's answers
 * UNKNOWN under {@code profiles("prod")} because of a customizer surely off.
 */
class IgnoreAssumptionsTest {
    private static final String LONE = "fixture.findings.loneconditional.LoneConditionalController#ignored()";
    private static final String CHAIN = "fixture.findings.loneconditional.LoneConditionalController#chain()";
    private static final String MAYBE = "fixture.findings.ignoredmaybe.MaybeIgnoredController#status()";
    private static final String TOGETHER = "fixture.findings.ignoredtogether.TogetherIgnoredController#status()";
    private static final String DEV = "assuming profiles(\"dev\")";
    private static final String PROD = "assuming profiles(\"prod\")";

    /** A raw {@code ignoredAll}/{@code ignoredSome}: the Ignore steps read with no {@code enabled(b)}. */
    private static final String RAW = """
            def rawAll(r: RequestPattern) = exists webRoots() w, trace i
                where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and covers(i.request, r)
            def rawSome(r: RequestPattern) = exists webRoots() w, trace i
                where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and overlaps(i.request, r)
            """;

    private static String text(String assuming) {
        return """
                import def webRoots, ignoredAll, ignoredSome from "security-endpoints.query"
                with domain spring {
                %s
                from handler h select h.method, rawAll(h.request), rawSome(h.request), ignoredAll(h.request), ignoredSome(h.request)
                    orderedBy h.method %s
                }
                """.formatted(RAW, assuming);
    }

    /**
     * The lone {@code @Profile("dev")} customizer, scanned alone: the raw read is UNKNOWN, TRUE under
     * {@code profiles("dev")} and FALSE under {@code profiles("prod")}, as {@code ignoredAll}/{@code ignoredSome} are;
     * the same under a {@code with} configuration, and in Java.
     */
    @ParameterizedTest
    @FixtureSource
    void aRawIgnoreReadReadsTheStatementsAssumptions(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = ConditionalCustomizerTest.alone(fixture, dir)) {
            assertThat(line(run(scan, text(PROD)), LONE)).startsWith(LONE + " | FALSE | FALSE | FALSE | FALSE");
            assertThat(line(run(scan, text("")), LONE)).isEqualTo(LONE + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(run(scan, text(DEV)), LONE)).startsWith(LONE + " | TRUE | TRUE | TRUE | TRUE");

            // covers with the step's request on the covered side: oneof(nothing | /lone-ignored/**) is covered by every
            // pattern in its first reading, so it shares a join key with all. Keyed "lone-ignored", the join would skip
            // #chain()'s /lone-chain/status and give FALSE where it is UNKNOWN.
            String covered = """
                    with domain spring {
                    def coveredBy(r: RequestPattern) = exists trace i, handler g
                        where i.grammar == "httpSecurity" and i.kind == "Ignore" and covers(g.request, i.request) and g.request == r
                    from handler h select h.method, coveredBy(h.request) orderedBy h.method
                    }
                    """;
            assertThat(line(run(scan, covered), CHAIN)).isEqualTo(CHAIN + " | UNKNOWN");

            // A with configuration reaches the attribute as a statement's assuming does.
            String configured = """
                    import def webRoots, ignoredAll, ignoredSome from "security-endpoints.query"
                    assumptions prod = profiles("prod")
                    with domain spring, assumptions prod {
                    %s
                    from handler h select h.method, rawAll(h.request), rawSome(h.request), ignoredAll(h.request), ignoredSome(h.request)
                        orderedBy h.method
                    }
                    """.formatted(RAW);
            assertThat(line(run(scan, configured), LONE)).startsWith(LONE + " | FALSE | FALSE | FALSE | FALSE");

            // Java: the step's request, under the statement's assumptions and under a configuration.
            Var<Handler> h = Handlers.HANDLER.as("h");
            var i = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("i");
            java.util.function.Supplier<Query<Row2<MethodRef, Tri>>> covers = () -> from(h, i).where(i.get(TraceStep.KIND).eq("Ignore"))
                    .select(h.get(Handler.METHOD), WebFunctions.COVERS.call(i.get(MatcherRequests.REQUEST), h.get(Handler.REQUEST)));
            assertThat(java(scan, covers.get())).isEqualTo(Tri.UNKNOWN);
            assertThat(java(scan, covers.get().assuming(ConfigAssumptions.profiles("dev")))).isEqualTo(Tri.TRUE);
            assertThat(java(scan, covers.get().assuming(ConfigAssumptions.profiles("prod")))).isEqualTo(Tri.FALSE);
            Assumptions prod = Assumptions.named("prod", ConfigAssumptions.profiles("prod"));
            assertThat(java(scan, Settings.inheritAndOverride().assumptions(prod).call(covers::get))).isEqualTo(Tri.FALSE);
        }
    }

    /**
     * The findings scan, every conditional ignore together, with no assumption, under {@code dev} and under
     * {@code prod}. {@code ignoredAll | ignoredSome}:
     * <ul>
     * <li>{@code LoneConditionalController#ignored()}: UNKNOWN, TRUE under {@code dev}, FALSE under {@code prod} (the
     * lone customizer, surely off there, leaves the other steps' upper reading);</li>
     * <li>{@code MaybeIgnoredController#status()} (GET sure, HEAD under {@code dev}): {@code UNKNOWN | TRUE},
     * {@code TRUE | TRUE}, {@code FALSE | TRUE};</li>
     * <li>{@code TogetherIgnoredController#status()} (GET and HEAD, each under {@code dev}): {@code UNKNOWN | UNKNOWN},
     * {@code TRUE | TRUE}, {@code FALSE | FALSE} (under {@code dev} each step's lower reading has both customizers'
     * ignores, not only its own).</li>
     * </ul>
     * The raw read gives the same, and FALSE under {@code prod}.
     */
    @ParameterizedTest
    @FixtureSource
    void theFindingsScansConditionalIgnoresReadTheAssumptions(Fixture fixture) {
        try (FixtureScan findings = FixtureScan.of(fixture, "findings")) {
            List<String> none = run(findings, text(""));
            List<String> dev = run(findings, text(DEV));
            List<String> prod = run(findings, text(PROD));

            assertThat(line(prod, TOGETHER)).startsWith(TOGETHER + " | FALSE | FALSE | FALSE | FALSE");
            assertThat(line(dev, TOGETHER)).startsWith(TOGETHER + " | TRUE | TRUE | TRUE | TRUE");
            assertThat(line(none, TOGETHER)).isEqualTo(TOGETHER + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");

            assertThat(line(prod, LONE)).startsWith(LONE + " | FALSE | FALSE | FALSE | FALSE");
            assertThat(line(dev, LONE)).startsWith(LONE + " | TRUE | TRUE | TRUE | TRUE");
            assertThat(line(none, LONE)).isEqualTo(LONE + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");

            assertThat(line(prod, MAYBE)).startsWith(MAYBE + " | FALSE | TRUE | FALSE | TRUE");
            assertThat(line(dev, MAYBE)).startsWith(MAYBE + " | TRUE | TRUE | TRUE | TRUE");
            assertThat(line(none, MAYBE)).isEqualTo(MAYBE + " | UNKNOWN | TRUE | UNKNOWN | TRUE");
        }
    }

    /**
     * A customizer surely off contributes nothing only where no other customizer bean may run its code. Here
     * {@code IgnoreX#customize} runs through {@code @Profile("dev") a()}, off under {@code profiles("prod")}, but
     * {@code b()} returns a field the code doesn't show, which may be another {@code IgnoreX}: so whether
     * {@code ignoring()} takes {@code /x/status} is UNKNOWN, never FALSE. {@code WebCustomizers.runs} must not read
     * {@code a()}'s rows as complete and drop the step, which would make the raw read a wrong FALSE.
     */
    @ParameterizedTest
    @FixtureSource
    void anUnreadCustomizerBeanKeepsAnOffCustomizersIgnore(Fixture fixture, @TempDir Path dir) throws java.io.IOException {
        String ignoring = fixture.bootMajor() == 2 ? "antMatchers" : "requestMatchers";
        String source = """
                package probe;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Profile;
                import org.springframework.security.config.annotation.web.builders.WebSecurity;
                import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.RestController;
                @SpringBootApplication
                public class Probe {
                    private final WebSecurityCustomizer held = new IgnoreX();
                    @Bean
                    @Profile("dev")
                    WebSecurityCustomizer a() {
                        return new IgnoreX();
                    }
                    @Bean
                    WebSecurityCustomizer b() {
                        return held;
                    }
                }
                class IgnoreX implements WebSecurityCustomizer {
                    public void customize(WebSecurity web) {
                        web.ignoring().%1$s("/x/**");
                    }
                }
                @RestController
                class XController {
                    @GetMapping("/x/status")
                    String status() {
                        return "up";
                    }
                }
                """.formatted(ignoring);
        try (FixtureScan scan = ConditionalCustomizerTest.probe(fixture, dir, source)) {
            String x = "probe.XController#status()";
            assertThat(line(run(scan, text(PROD)), x)).startsWith(x + " | UNKNOWN | UNKNOWN |");
            assertThat(line(run(scan, text("")), x)).startsWith(x + " | UNKNOWN | UNKNOWN |");
        }
    }

    private static Tri java(FixtureScan scan, Query<Row2<MethodRef, Tri>> query) {
        List<Tri> answers = query.rows(scan.scan()).stream().map(Fact::value).filter(row -> row.first().render().startsWith(LONE)).map(Row2::second)
                .distinct().toList();
        assertThat(answers).as(query.toText()).hasSize(1);
        return answers.getFirst();
    }

    private static List<String> run(FixtureScan scan, String text) {
        return Queries.run("ignores", text, scan.scan(), QueryFile.LIBRARY).results().getLast().render().lines().map(String::strip).toList();
    }

    private static String line(List<String> rows, String method) {
        List<String> matching = rows.stream().filter(row -> row.startsWith(method + " |")).toList();
        assertThat(matching).as("rows for %s in %s", method, rows).hasSize(1);
        return matching.getFirst();
    }
}
