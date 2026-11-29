package dev.crain.bjteprobe.spring.environment;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Assumptions;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.flow.Proxies;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The assumptions {@code autoconfigured(..)} and {@code notAutoconfigured(..)}, stated per statement or switched on by
 * {@code with} through a configuration, on a probe compiled against each generation's libraries: a
 * {@code @Transactional} service with no {@code @EnableTransactionManagement}, so Boot's TransactionAutoConfiguration
 * alone may enable transactions; an application auto-configuration with a bean; and a bean conditional on
 * TransactionAutoConfiguration's class. With no assumption, each is UNKNOWN.
 */
class AutoconfiguredTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    @ParameterizedTest
    @FixtureSource
    void theAssumptionDecidesAdviceBeansAndConditions(Fixture fixture, @TempDir Path dir) throws IOException {
        scan = probe(fixture, dir);
        String calls = "from method m, m.calls c where m == probe.Caller#run(..) select c.target.name, proxied(c), advice(c)";
        // With no assumption: UNKNOWN where the scan has Boot's TransactionAutoConfiguration (2.7, 3.5); FALSE where it hasn't
        // (4.2's fixture has no spring-boot-transaction), though the deployment might.
        String built = fixture.name().equals("boot-4.2") ? "\"save\" | FALSE | []" : "\"save\" | UNKNOWN | [@Transactional REQUIRED] ?";
        assertThat(rows("with domain spring { " + calls + " }")).containsExactly(built);
        assertThat(rows("""
                assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                with domain spring, assumptions noTx { %s }
                """.formatted(calls))).containsExactly("\"save\" | FALSE | []");
        assertThat(rows("with domain spring { " + calls + " assuming autoconfigured(\"TransactionAutoConfiguration\") }"))
                .containsExactly("\"save\" | TRUE | [@Transactional REQUIRED]");
        // The statement's own assuming overrides the block's for the same classes: the nearest wins. Others add to it.
        assertThat(rows("""
                assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                with domain spring, assumptions noTx { %s assuming autoconfigured("TransactionAutoConfiguration") }
                """.formatted(calls))).containsExactly("\"save\" | TRUE | [@Transactional REQUIRED]");
        assertThat(rows("""
                assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                with domain spring, assumptions noTx { %s assuming notAutoconfigured("DataSourceAutoConfiguration") }
                """.formatted(calls))).containsExactly("\"save\" | FALSE | []");
        // One key per class: a statement's own assumption about a class replaces the block's, whatever else it names and
        // however it spells the class, rather than both staying in force and contradicting each other.
        assertThat(rows("""
                assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                with domain spring, assumptions noTx { %s assuming autoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration") }
                """.formatted(calls))).containsExactly("\"save\" | TRUE | [@Transactional REQUIRED]");
        assertThat(rows("""
                assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                with domain spring, assumptions noTx { %s assuming autoconfigured("%s") }
                """.formatted(calls, txAutoConfiguration(fixture)))).containsExactly("\"save\" | TRUE | [@Transactional REQUIRED]");
        // A block's list loses only the class the statement names: DataSourceAutoConfiguration's part still holds.
        String split = """
                assumptions neither = notAutoconfigured("TransactionAutoConfiguration", "DataSourceAutoConfiguration")
                with domain spring, assumptions neither { %s assuming autoconfigured("TransactionAutoConfiguration") }
                """.formatted(calls);
        assertThat(rows(split)).containsExactly("\"save\" | TRUE | [@Transactional REQUIRED]");
        assertThat(header(split)).isEqualTo("-- 1 row, complete, under callDepth 8, scope App, assumptions neither = notAutoconfigured(\"DataSourceAutoConfiguration\"): "
                + "c.target.name | proxied(c) | advice(c)");
        // In one statement, both sides of one class are one intent stated twice, as are its simple and binary names.
        assertThat(errors("with domain spring { " + calls + " assuming notAutoconfigured(\"TransactionAutoConfiguration\"), "
                + "autoconfigured(\"TransactionAutoConfiguration\", \"DataSourceAutoConfiguration\") }"))
                .containsExactly("DUPLICATE_ASSUMPTION: autoconfiguration of TransactionAutoConfiguration is assumed twice");
        assertThat(errors("with domain spring { " + calls + " assuming autoconfigured(\"TransactionAutoConfiguration\", \""
                + txAutoConfiguration(fixture) + "\") }"))
                .containsExactly("ASSUMPTION_ARGUMENTS: Each auto-configuration is named once, by its simple or its binary name");

        // The header names the configuration in force and what it holds, so the result names its premise; the row itself
        // carries no label.
        String noTxText = """
                assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                with domain spring, assumptions noTx { %s }
                """.formatted(calls);
        assertThat(header(noTxText)).isEqualTo("-- 1 row, complete, under callDepth 8, scope App, assumptions noTx = notAutoconfigured(\"TransactionAutoConfiguration\"): "
                + "c.target.name | proxied(c) | advice(c)");
        assertThat(Queries.run("t", noTxText, scan.scan()).results().getLast().render()).contains("\n\"save\" | FALSE | []\n");
        // The statement's own assuming is in its text, so the header doesn't repeat it; a block's, wholly replaced, is left out.
        assertThat(header("""
                assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                with domain spring, assumptions noTx { %s assuming autoconfigured("TransactionAutoConfiguration") }
                """.formatted(calls))).isEqualTo("-- 1 row, complete, under callDepth 8, scope App: c.target.name | proxied(c) | advice(c)");
        assertThat(header("assumptions noTx = notAutoconfigured(\"TransactionAutoConfiguration\")\n"
                + "with domain spring, assumptions noTx { exists method m, m.calls c where m == probe.Caller#run(..) and proxied(c) }"))
                .isEqualTo("-- FALSE, complete, under callDepth 8, scope App, assumptions noTx = notAutoconfigured(\"TransactionAutoConfiguration\")");

        String beans = "from bean b where b.name == \"probeBean\" or b.name == \"onTx\" select b.name, enabled(b) orderedBy b.name";
        assertThat(rows("with domain spring { " + beans + " }")).containsExactly("\"onTx\" | UNKNOWN", "\"probeBean\" | TRUE");
        assertThat(rows("with domain spring { " + beans + " assuming notAutoconfigured(\"ProbeAutoConfiguration\") }"))
                .containsExactly("\"onTx\" | UNKNOWN", "\"probeBean\" | FALSE");
        assertThat(rows("with domain spring { " + beans + " assuming autoconfigured(\"" + txAutoConfiguration(fixture)
                + "\", \"probeauto.ProbeAutoConfiguration\") }")).containsExactly("\"onTx\" | TRUE", "\"probeBean\" | TRUE");
        // By its simple name, a condition's class is the one the scan has: none on 4.2, whose scan has no TransactionAutoConfiguration.
        assertThat(rows("with domain spring { " + beans + " assuming autoconfigured(\"TransactionAutoConfiguration\") }"))
                .containsExactly(fixture.name().equals("boot-4.2") ? "\"onTx\" | UNKNOWN" : "\"onTx\" | TRUE", "\"probeBean\" | TRUE");

        // The same in Java: a configuration switched on for the block, printed as text declares it.
        Assumptions noTx = Assumptions.named("noTx", ConfigAssumptions.notAutoconfigured("TransactionAutoConfiguration"));
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Query<?> java = Settings.inheritAndOverride().assumptions(noTx).call(() -> from(m, c)
                .where(m.subtypeOf(TypeRef.named("probe.Caller").method("run"))).select(c.get(CodeTypes.CALL_TARGET).get(CodeTypes.METHOD_NAME),
                        Proxies.PROXIED.call(c), Proxies.ADVICE.call(c)));
        String text = """
                assumptions noTx = notAutoconfigured("TransactionAutoConfiguration")
                with domain spring, assumptions noTx { %s }
                """.formatted(calls);
        assertThat(java.document()).isEqualTo(Queries.parse(text));
        assertThat(java.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
        assertThat(java.evaluate(scan.scan()).configurations()).extracting(configured -> configured.render())
                .containsExactly("noTx = notAutoconfigured(\"TransactionAutoConfiguration\")");
        // Nested in Java, two configurations are one list, read in turn, as nested blocks are: both hold.
        Assumptions noDataSource = Assumptions.named("noDataSource", ConfigAssumptions.notAutoconfigured("DataSourceAutoConfiguration"));
        Query<?> nested = Settings.inheritAndOverride().assumptions(noTx).call(() -> Settings.inheritAndOverride().assumptions(noDataSource)
                .call(() -> from(m, c).where(m.subtypeOf(TypeRef.named("probe.Caller").method("run")))
                        .select(c.get(CodeTypes.CALL_TARGET).get(CodeTypes.METHOD_NAME), Proxies.PROXIED.call(c), Proxies.ADVICE.call(c))));
        assertThat(nested.toText()).contains("with domain spring, assumptions [noTx, noDataSource] {");
        assertThat(nested.evaluate(scan.scan()).render()).contains("\"save\" | FALSE | []")
                .contains("-- 1 row, complete, under callDepth 8, scope App, assumptions noTx = notAutoconfigured(\"TransactionAutoConfiguration\"); "
                        + "assumptions noDataSource = notAutoconfigured(\"DataSourceAutoConfiguration\"): ");
    }

    /**
     * The two warnings: a misspelt auto-configuration name would otherwise be accepted and change nothing, and a
     * configuration never switched on would never be checked.
     */
    @ParameterizedTest
    @FixtureSource
    void misspeltAndUnusedAssumptionsWarn(Fixture fixture, @TempDir Path dir) throws IOException {
        scan = probe(fixture, dir);
        String calls = "from method m, m.calls c where m == probe.Caller#run(..) select c.target.name, proxied(c), advice(c)";
        // UNKNOWN_AUTOCONFIGURATION: no registration file on the classpath lists it. The application's own registration counts.
        assertThat(warnings("with domain spring { " + calls + " assuming notAutoconfigured(\"ProbeAutoConfiguration\", \"MessageSourceAutoConfiguration\") }"))
                .isEmpty();
        assertThat(warnings("with domain spring { " + calls + " assuming notAutoconfigured(\"ProbeAutoConfig\") }")).containsExactly(
                "UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named ProbeAutoConfig; did you mean ProbeAutoConfiguration?");
        assertThat(warnings("with domain spring { " + calls + " assuming notAutoconfigured(\"probeauto.ProbeAutoConfig\") }")).containsExactly(
                "UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named probeauto.ProbeAutoConfig; "
                        + "did you mean probeauto.ProbeAutoConfiguration?");
        assertThat(warnings("with domain spring { " + calls + " assuming autoconfigured(\"Nothing\") }")).containsExactly(
                "UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named Nothing; the assumption still stands "
                        + "for the deployment, which may add it, but check the name");
        // 4.2's fixture has no spring-boot-transaction: the name is right, the classpath hasn't it, and it still decides.
        String tx = "with domain spring { " + calls + " assuming notAutoconfigured(\"TransactionAutoConfig\") }";
        if (fixture.name().equals("boot-4.2")) {
            assertThat(warnings("with domain spring { " + calls + " assuming autoconfigured(\"TransactionAutoConfiguration\") }"))
                    .extracting(warning -> warning.substring(0, warning.indexOf(';')))
                    .containsExactly("UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named TransactionAutoConfiguration");
        } else {
            assertThat(warnings(tx)).containsExactly("UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named "
                    + "TransactionAutoConfig; did you mean TransactionAutoConfiguration?");
            assertThat(warnings("with domain spring { " + calls + " assuming autoconfigured(\"TransactionAutoConfiguration\") }")).isEmpty();
        }
        // A configuration warns once where it is declared, however often it is switched on.
        assertThat(warnings("assumptions typo = notAutoconfigured(\"ProbeAutoConfig\")\nwith domain spring, assumptions typo { " + calls
                + " }\nwith domain spring, assumptions typo { " + calls + " }")).hasSize(1);
        // UNUSED_ASSUMPTIONS: declared and never switched on, so never checked: its misspelt assumption isn't seen.
        assertThat(warnings("assumptions bad = notAutoconfigurd(\"X\")\nwith domain spring { " + calls + " }")).containsExactly(
                "UNUSED_ASSUMPTIONS: The assumption configuration bad is declared but no 'with' switches it on, so it is never checked "
                        + "or used: with assumptions bad { ... }");
    }

    /**
     * The lint reads the registration files once per scan, and the closest name once per name, so a statement checked
     * again doesn't re-read every jar: {@code onClasspath} returns the same set on every call. The warnings are the same,
     * checked again and from a second scan of the same classes, which reads its own.
     */
    @ParameterizedTest
    @FixtureSource
    void theLintReadsTheRegistrationFilesOncePerScan(Fixture fixture, @TempDir Path dir) throws IOException {
        scan = probe(fixture, dir);
        java.util.SortedSet<String> names = dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts.onClasspath(scan.scan());
        assertThat(dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts.onClasspath(scan.scan())).isSameAs(names);
        assertThat(names).contains("probeauto.ProbeAutoConfiguration");
        String calls = "from method m, m.calls c where m == probe.Caller#run(..) select c.target.name, proxied(c), advice(c)";
        String text = "with domain spring { " + calls + " assuming notAutoconfigured(\"ProbeAutoConfig\", \"probeauto.MessageSourceAutoConfig\") }";
        List<String> expected = List.of(
                "UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named ProbeAutoConfig; did you mean ProbeAutoConfiguration?",
                "UNKNOWN_AUTOCONFIGURATION: No auto-configuration on the scan's classpath is named probeauto.MessageSourceAutoConfig; "
                        + "the assumption still stands for the deployment, which may add it, but check the name");
        assertThat(warnings(text)).containsExactlyElementsOf(expected);
        assertThat(warnings(text)).containsExactlyElementsOf(expected);
        assertThat(dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts.onClasspath(scan.scan())).isSameAs(names);
        // A second scan of the same input (not closed here: the first owns it) reads its own names.
        FixtureScan first = scan;
        FixtureScan again = FixtureScan.of(first.scan().name() + "-again", first.input());
        try {
            scan = again;
            assertThat(dev.crain.bjteprobe.spring.autoconfig.AutoConfigFacts.onClasspath(again.scan())).isNotSameAs(names).isEqualTo(names);
            assertThat(warnings(text)).containsExactlyElementsOf(expected);
        } finally {
            scan = first;
        }
    }

    /** The checker's warnings, as {@code CODE: message}. */
    private List<String> warnings(String text) {
        return Queries.run("t", text, scan.scan()).warnings().stream().map(problem -> problem.code() + ": " + problem.message()).toList();
    }

    /** The checker's errors, as {@code CODE: message}. */
    private List<String> errors(String text) {
        try {
            Queries.run("t", text, scan.scan());
            return List.of();
        } catch (Queries.QueryException failed) {
            return failed.problems().stream().filter(problem -> problem.isError()).map(problem -> problem.code() + ": " + problem.message()).toList();
        }
    }

    /** The summary line of the last result. */
    private String header(String text) {
        return Queries.run("t", text, scan.scan()).results().getLast().render().lines().filter(line -> line.startsWith("--")).findFirst().orElseThrow();
    }

    private static String txAutoConfiguration(Fixture fixture) {
        return fixture.name().equals("boot-4.2") ? "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration"
                : "org.springframework.boot.autoconfigure.transaction.TransactionAutoConfiguration";
    }

    /** One result's rows, without evidence or what they assume; an UNKNOWN row ends with " ?". */
    private List<String> rows(String text) {
        Result result = Queries.run("t", text, scan.scan()).results().getLast();
        return result.render().lines().filter(line -> !line.startsWith(" ") && !line.startsWith("--") && !line.isBlank()
                && !line.startsWith("from ") && !line.startsWith("where ") && !line.startsWith("select ") && !line.startsWith("orderedBy ")
                && !line.startsWith("assuming ") && !line.startsWith("diagnostic")).map(line -> line.replaceFirst("  assuming .*$", "")
                .replaceFirst("  \\[UNKNOWN]$", " ?")).toList();
    }

    /**
     * Probe classes compiled against {@code fixture}'s main libraries: Svc has a {@code @Transactional} save(), which
     * Caller calls through a field, and nothing enables transaction management; probeauto.ProbeAutoConfiguration, an
     * auto-configuration the application registers (both files: 2.7 reads spring.factories, 3.x and 4.x the imports
     * file), declares probeBean; TxProbeConfig declares onTx, conditional on TransactionAutoConfiguration's class.
     */
    private static FixtureScan probe(Fixture fixture, Path dir) throws IOException {
        Fixture.SourceSet main = fixture.main();
        String txAutoConfiguration = txAutoConfiguration(fixture);
        Map<String, String> sources = Map.of(
                "probe/Svc.java", """
                        package probe;
                        import org.springframework.stereotype.Service;
                        import org.springframework.transaction.annotation.Transactional;
                        @Service
                        public class Svc {
                            @Transactional public void save() { }
                        }
                        """,
                "probe/Caller.java", """
                        package probe;
                        import org.springframework.stereotype.Component;
                        @Component
                        public class Caller {
                            private final Svc svc;
                            public Caller(Svc svc) { this.svc = svc; }
                            public void run() { svc.save(); }
                        }
                        """,
                "probe/TxProbeConfig.java", """
                        package probe;
                        import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
                        import org.springframework.context.annotation.Bean;
                        import org.springframework.context.annotation.Configuration;
                        @Configuration
                        public class TxProbeConfig {
                            @Bean @ConditionalOnClass(name = "%s") Object onTx() { return new Object(); }
                        }
                        """.formatted(txAutoConfiguration),
                "probeauto/ProbeAutoConfiguration.java", """
                        package probeauto;
                        import org.springframework.context.annotation.Bean;
                        import org.springframework.context.annotation.Configuration;
                        @Configuration
                        public class ProbeAutoConfiguration {
                            @Bean Object probeBean() { return new Object(); }
                        }
                        """,
                "probe/ProbeApplication.java", """
                        package probe;
                        import org.springframework.boot.autoconfigure.SpringBootApplication;
                        @SpringBootApplication
                        public class ProbeApplication { }
                        """);
        Path classes = Files.createDirectories(dir.resolve("classes"));
        Path resources = Files.createDirectories(dir.resolve("resources"));
        Files.createDirectories(resources.resolve("META-INF/spring"));
        Files.writeString(resources.resolve("META-INF/spring.factories"),
                "org.springframework.boot.autoconfigure.EnableAutoConfiguration=probeauto.ProbeAutoConfiguration\n");
        Files.writeString(resources.resolve("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"),
                "probeauto.ProbeAutoConfiguration\n");
        String classpath = main.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-g", "-parameters", "-proc:none", "-nowarn", "--release", "17",
                "-classpath", classpath));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = dir.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = javax.tools.ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Inputs.Builder input = Inputs.builder().application(classes).application(resources);
        main.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-autoconfigured-" + fixture.name(), input.librariesComplete(true).build());
    }
}
