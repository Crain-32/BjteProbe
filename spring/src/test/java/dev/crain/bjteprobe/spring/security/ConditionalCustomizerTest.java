package dev.crain.bjteprobe.spring.security;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * An {@code ignoring()} customizer, and a chain, that Spring may not register are read with {@code enabled(b)}.
 * {@code fixture.findings.loneconditional} has a {@code @Profile("dev")} {@code WebSecurityCustomizer} ignoring
 * {@code /lone-ignored/**} and a {@code @Profile("dev")} chain whose securityMatcher is {@code /lone-chain/**}. Scanned
 * alone (the findings application's class and that package), the customizer is the only one, so no ignore is sure.
 * {@code ignoredAll}, {@code ignoredSome}, {@code chainCovers} and {@code chainMeets} are UNKNOWN for their endpoint;
 * TRUE under {@code profiles("dev")}; FALSE under {@code profiles("prod")}, where neither runs. Reading the steps with no
 * {@code enabled} check would give TRUE: a wrong TRUE, since neither runs without the profile.
 */
class ConditionalCustomizerTest {
    private static final String IGNORE = "fixture.findings.loneconditional.LoneConditionalController#ignored()";
    private static final String CHAIN = "fixture.findings.loneconditional.LoneConditionalController#chain()";

    private static String text(String assuming) {
        return """
                import def ignoredAll, ignoredSome, chainCovers, chainMeets from "security-endpoints.query"
                import def chainRoots from "security-rules.query"
                with domain spring {
                from handler h select h.method, ignoredAll(h.request), ignoredSome(h.request) orderedBy h.method %1$s
                from handler h, chainRoots() c select h.method, chainCovers(c, h.request), chainMeets(c, h.request) orderedBy h.method %1$s
                }
                """.formatted(assuming);
    }

    @ParameterizedTest
    @FixtureSource
    void aLoneConditionalIgnoreOrChainIsUnknown(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = alone(fixture, dir)) {
            List<String> ignored = rows(scan, "", 0);
            List<String> chains = rows(scan, "", 1);
            assertThat(line(ignored, IGNORE)).endsWith("| UNKNOWN | UNKNOWN");
            assertThat(line(chains, CHAIN)).endsWith("| UNKNOWN | UNKNOWN");
            // What no ignore or chain that may run takes stays FALSE.
            assertThat(line(ignored, CHAIN)).endsWith("| FALSE | FALSE");
            assertThat(line(chains, IGNORE)).endsWith("| FALSE | FALSE");

            // A row an assumption settled says so after its cells, where the statement reads a fact that rests on it
            // (enabled(b), as chainCovers asks). ignoredAll and ignoredSome are the raw read, an attribute's value, so
            // their row carries no label: the statement and the header name the premise.
            assertThat(line(rows(scan, "assuming profiles(\"dev\")", 0), IGNORE)).endsWith("| TRUE | TRUE");
            assertThat(line(rows(scan, "assuming profiles(\"dev\")", 1), CHAIN)).endsWith("| TRUE | TRUE  assuming profiles(\"dev\")");
            assertThat(line(rows(scan, "assuming profiles(\"prod\")", 0), IGNORE)).contains("| FALSE | FALSE");
            assertThat(line(rows(scan, "assuming profiles(\"prod\")", 1), CHAIN)).contains("| FALSE | FALSE");
        }
    }

    /**
     * {@code m.customizerBean} binds each way Spring is given a WebSecurity customizer to its bean: a {@code @Bean}
     * method's lambda (a helper it calls is read in the lambda's trace), its method reference, a lambda a static factory
     * makes for it, the class of the object it returns, a component whose class inherits {@code customize} from an
     * abstract base or overrides it, and 5.x's adapter ({@code configure(WebSecurity)}). Code Spring doesn't call as a
     * customizer has no bean: a base {@code customize} its subclass overrides, another method of a customizer class, and
     * on 2.7 a {@code @Bean} customizer's lambda written in an adapter class binds that bean only, not the adapter. A
     * {@code @Profile("dev")} customizer's {@code enabled(b)} is UNKNOWN, the rest TRUE. Matching only the {@code @Bean}
     * method's lambdas and the object's class would leave the factory's lambda with no bean (its ignores dropped: a wrong
     * FALSE), and bind {@code unused}, the overridden base and the adapter's {@code adapterDev} lambda to a TRUE bean (a
     * wrong TRUE).
     */
    @ParameterizedTest
    @FixtureSource
    void everyWayToRegisterACustomizerHasItsBean(Fixture fixture, @TempDir Path dir) throws IOException {
        String ignoring = fixture.bootMajor() == 2 ? "antMatchers" : "requestMatchers";
        String adapter = fixture.bootMajor() == 2 ? """
                @Configuration
                class AdapterConfig extends org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter {
                    @Override
                    public void configure(WebSecurity web) {
                        web.ignoring().antMatchers("/adapter/**");
                    }
                    @Bean
                    @Profile("dev")
                    WebSecurityCustomizer adapterDev() {
                        return web -> web.ignoring().antMatchers("/adapter-dev/**");
                    }
                }
                """ : "";
        String source = """
                package probe;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.context.annotation.Profile;
                import org.springframework.stereotype.Component;
                import org.springframework.security.config.annotation.web.builders.WebSecurity;
                import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
                @SpringBootApplication
                public class Probe {
                    @Bean
                    WebSecurityCustomizer viaLambda() {
                        return web -> helper(web);
                    }
                    static void helper(WebSecurity web) {
                        web.ignoring().%1$s("/lambda/**");
                    }
                    @Bean
                    WebSecurityCustomizer viaReference() {
                        return this::ignoreReference;
                    }
                    void ignoreReference(WebSecurity web) {
                        web.ignoring().%1$s("/reference/**");
                    }
                    @Bean
                    WebSecurityCustomizer viaFactory() {
                        return ignore("/factory/**");
                    }
                    static WebSecurityCustomizer ignore(String path) {
                        return web -> web.ignoring().%1$s(path);
                    }
                    @Bean
                    WebSecurityCustomizer viaClass() {
                        return new ClassCustomizer();
                    }
                    @Bean
                    @Profile("dev")
                    WebSecurityCustomizer devOnly() {
                        return web -> web.ignoring().%1$s("/dev/**");
                    }
                }
                class ClassCustomizer implements WebSecurityCustomizer {
                    public void customize(WebSecurity web) {
                        web.ignoring().%1$s("/class/**");
                    }
                    void unused(WebSecurity web) {
                        web.ignoring().%1$s("/unused/**");
                    }
                }
                abstract class BaseCustomizer implements WebSecurityCustomizer {
                    public void customize(WebSecurity web) {
                        web.ignoring().%1$s("/base/**");
                    }
                }
                @Component
                class InheritingCustomizer extends BaseCustomizer {
                }
                abstract class OverriddenBase implements WebSecurityCustomizer {
                    public void customize(WebSecurity web) {
                        web.ignoring().%1$s("/overridden/**");
                    }
                }
                @Component
                class OverridingCustomizer extends OverriddenBase {
                    @Override
                    public void customize(WebSecurity web) {
                        web.ignoring().%1$s("/overriding/**");
                    }
                }
                %2$s
                """.formatted(ignoring, adapter);
        String web = "(org.springframework.security.config.annotation.web.builders.WebSecurity)";
        try (FixtureScan scan = probe(fixture, dir, source)) {
            String query = """
                    import def webRoots from "security-endpoints.query"
                    with domain spring {
                    from webRoots() w, w.method.customizerBean b select w.method, b.name, enabled(b) orderedBy w.method
                    }
                    """;
            String rendered = Queries.run("shapes", query, scan.scan(), QueryFile.LIBRARY).results().getFirst().render();
            List<String> bound = rendered.lines().filter(line -> line.startsWith("probe.")).map(String::strip).toList();
            List<String> expected = new java.util.ArrayList<>(List.of(
                    "probe.BaseCustomizer#customize" + web + " | \"inheritingCustomizer\" | TRUE",
                    "probe.ClassCustomizer#customize" + web + " | \"viaClass\" | TRUE",
                    "probe.OverridingCustomizer#customize" + web + " | \"overridingCustomizer\" | TRUE",
                    "probe.Probe#ignoreReference" + web + " | \"viaReference\" | TRUE",
                    "probe.Probe#lambda$devOnly$0" + web + " | \"devOnly\" | UNKNOWN",
                    "probe.Probe#lambda$ignore$0(java.lang.String, org.springframework.security.config.annotation.web.builders.WebSecurity)" + " | \"viaFactory\" | TRUE",
                    "probe.Probe#lambda$viaLambda$0" + web + " | \"viaLambda\" | TRUE"));
            if (fixture.bootMajor() == 2) {
                expected.addAll(0, List.of("probe.AdapterConfig#configure" + web + " | \"adapterConfig\" | TRUE",
                        "probe.AdapterConfig#lambda$adapterDev$0" + web + " | \"adapterDev\" | UNKNOWN"));
            }
            assertThat(bound).as(rendered).containsExactlyElementsOf(expected);
            assertThat(rendered).as(rendered).contains("complete");
        }
    }

    /**
     * A customizer bean whose object the code doesn't show (a {@code @Bean} method returning a field) may own any root
     * no bean is known to own, so those roots' bean rows are partial: an {@code exists} over them is UNKNOWN, never
     * FALSE, and the diagnostic names the bean.
     */
    @ParameterizedTest
    @FixtureSource
    void aCustomizerTheCodeDoesntShowLeavesItsRootUnknown(Fixture fixture, @TempDir Path dir) throws IOException {
        String ignoring = fixture.bootMajor() == 2 ? "antMatchers" : "requestMatchers";
        String source = """
                package probe;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                import org.springframework.context.annotation.Bean;
                import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
                @SpringBootApplication
                public class Probe {
                    private final WebSecurityCustomizer held = web -> web.ignoring().%1$s("/held/**");
                    @Bean
                    WebSecurityCustomizer viaField() {
                        return held;
                    }
                }
                """.formatted(ignoring);
        try (FixtureScan scan = probe(fixture, dir, source)) {
            String query = """
                    import def webRoots from "security-endpoints.query"
                    with domain spring {
                    def runs(w: TraceStep) = exists w.method.customizerBean b where enabled(b)
                    from webRoots() w select w.method, runs(w)
                    }
                    """;
            String rendered = Queries.run("field", query, scan.scan(), QueryFile.LIBRARY).results().getFirst().render();
            assertThat(rendered.lines().filter(line -> line.startsWith("probe.")).map(String::strip).toList()).as(rendered)
                    .singleElement().satisfies(line -> assertThat(line).startsWith("probe.Probe#lambda$new$0").contains("| UNKNOWN"));
            assertThat(rendered).contains("CUSTOMIZER_UNREAD").contains("viaField");
        }
    }

    /** A scan of {@code source} (package {@code probe}) compiled against the findings source set's libraries. */
    static FixtureScan probe(Fixture fixture, Path dir, String source) throws IOException {
        Fixture.SourceSet findings = fixture.sourceSet("findings");
        Path file = Files.createDirectories(dir.resolve("src/probe")).resolve("Probe.java");
        Files.writeString(file, source);
        Path classes = Files.createDirectories(dir.resolve("probe-classes"));
        String classpath = findings.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, "-d", classes.toString(), "-classpath", classpath, "--release",
                Integer.toString(findings.release()), "-g", "-parameters", "-proc:none", "-nowarn", file.toString());
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Inputs.Builder input = Inputs.builder().application(classes);
        findings.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-customizers-" + fixture.name(), input.librariesComplete(true).build());
    }

    /**
     * In the findings application, {@code fixture.findings.ignoredmaybe} ignores GET {@code /maybe-ignored/status} for
     * sure and HEAD under {@code @Profile("dev")}: UNKNOWN, and TRUE under {@code profiles("dev")}. Every step reads the
     * statement's assumptions, under which the HEAD customizer is sure; a conditional step that read only the sure
     * ignores would stay UNKNOWN whatever was assumed. {@link IgnoreAssumptionsTest} has the other cases of this reading.
     */
    @ParameterizedTest
    @FixtureSource
    void anAssumptionDecidesAConditionalIgnore(Fixture fixture) {
        try (FixtureScan findings = FixtureScan.of(fixture, "findings")) {
            String text = """
                    import def ignoredAll from "security-endpoints.query"
                    with domain spring {
                    from handler h select h.method, ignoredAll(h.request) orderedBy h.method
                    from handler h select h.method, ignoredAll(h.request) orderedBy h.method assuming profiles("dev")
                    }
                    """;
            var results = Queries.run("maybe", text, findings.scan(), QueryFile.LIBRARY).results();
            String method = "fixture.findings.ignoredmaybe.MaybeIgnoredController#status()";
            assertThat(line(results.get(0).render().lines().toList(), method)).contains("| UNKNOWN");
            // The raw read: no assuming label on the row.
            assertThat(line(results.get(1).render().lines().toList(), method)).endsWith("| TRUE");
        }
    }

    /** The rows of the statement at {@code index}, one line each. */
    private static List<String> rows(FixtureScan scan, String assuming, int index) {
        return Queries.run("lone", text(assuming), scan.scan(), QueryFile.LIBRARY).results().get(index).render().lines().toList();
    }

    private static String line(List<String> rows, String method) {
        List<String> matching = rows.stream().filter(row -> row.startsWith(method + " |")).toList();
        assertThat(matching).as("rows for %s in %s", method, rows).hasSize(1);
        return matching.getFirst().strip();
    }

    /** The findings application's class and {@code fixture.findings.loneconditional}, with the findings libraries. */
    static FixtureScan alone(Fixture fixture, Path dir) {
        Fixture.SourceSet findings = fixture.sourceSet("findings");
        Path classes = dir.resolve("classes");
        for (Path root : findings.classes()) {
            copy(root, root.resolve("fixture/findings/FindingsApplication.class"), classes);
            Path lone = root.resolve("fixture/findings/loneconditional");
            if (Files.isDirectory(lone)) {
                try (Stream<Path> files = Files.walk(lone)) {
                    files.filter(Files::isRegularFile).forEach(file -> copy(root, file, classes));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        Inputs.Builder builder = Inputs.builder().application(classes);
        findings.libraries().forEach(library -> builder.library(library.path()));
        builder.librariesComplete(true);
        return FixtureScan.of(fixture.name() + "-loneconditional", builder.build());
    }

    private static void copy(Path root, Path file, Path to) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        try {
            Path target = to.resolve(root.relativize(file).toString());
            Files.createDirectories(target.getParent());
            Files.copy(file, target);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
