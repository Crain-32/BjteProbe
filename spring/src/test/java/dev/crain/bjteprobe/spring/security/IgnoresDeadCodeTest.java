package dev.crain.bjteprobe.spring.security;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Schema;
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
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Ignores in code Spring may not run, on {@code fixture.ignores} (an application of its own, every generation):
 * <ul>
 * <li><b>The raw read.</b> {@code security-endpoints.query}'s {@code ignoredAll}/{@code ignoredSome} are the raw read,
 * with no {@code w.method.customizerBean b} and no {@code enabled(b)}. {@code fixture.ignores.unread}:
 * {@code IgnoreX#customize} runs through the {@code @Profile("dev")} bean {@code a()}, and {@code b()} returns a field,
 * which may be another {@code IgnoreX}. Under {@code profiles("prod")} they are {@code UNKNOWN | UNKNOWN}. Reading
 * through {@code customizerBean} would give {@code FALSE | FALSE}, a wrong FALSE: {@code enabled(a)} is FALSE, and
 * {@code m.customizerBean} is {@code [a]}, complete.</li>
 * <li><b>The {@code ignoreDeadCode} switch.</b> {@code fixture.ignores.dead}:
 * {@code IgnoreHelpers.dead(web)}, which nothing calls, ignores {@code /dead-helper/**}. By default it may run (the upper
 * reading only), so whether {@code ignoring()} takes {@code /dead-helper/status} is UNKNOWN; under
 * {@code ignoreDeadCode} it contributes nothing: FALSE. {@code IgnoreHelpers.live(web)}, which an unconditional
 * customizer's lambda calls, is TRUE either way.</li>
 * </ul>
 */
class IgnoresDeadCodeTest {
    private static final String UNREAD = "fixture.ignores.unread.UnreadIgnoredController#status()";
    private static final String DEAD = "fixture.ignores.dead.HelperController#dead()";
    private static final String LIVE = "fixture.ignores.dead.HelperController#live()";

    /** The raw read beside the shipped definitions, which are the same. */
    private static final String RAW = """
            def rawAll(r: RequestPattern) = exists webRoots() w, trace i
                where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and covers(i.request, r)
            def rawSome(r: RequestPattern) = exists webRoots() w, trace i
                where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and overlaps(i.request, r)
            """;

    /** {@code settings} the {@code with} block's, after {@code domain spring}; {@code assuming} the statement's own. */
    private static String text(String settings, String assuming) {
        return """
                import def webRoots, ignoredAll, ignoredSome from "security-endpoints.query"
                with domain spring%s {
                %s
                from handler h select h.method, rawAll(h.request), rawSome(h.request), ignoredAll(h.request), ignoredSome(h.request)
                    orderedBy h.method %s
                }
                """.formatted(settings, RAW, assuming);
    }

    /** The unread customizer bean: the shipped definitions read raw, UNKNOWN under profiles("prod"); not dead code. */
    @ParameterizedTest
    @FixtureSource
    void ignoredAllIsTheRawReadWhereACustomizerBeanIsUnread(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = alone(fixture, dir, "unread")) {
            String prod = "assuming profiles(\"prod\")";
            assertThat(line(run(scan, text("", prod)), UNREAD)).isEqualTo(UNREAD + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(run(scan, text("", "")), UNREAD)).isEqualTo(UNREAD + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            // Under dev, a() runs it for sure; the row carries no assuming label.
            assertThat(line(run(scan, text("", "assuming profiles(\"dev\")")), UNREAD)).isEqualTo(UNREAD + " | TRUE | TRUE | TRUE | TRUE");
            // A customizer bean runs IgnoreX's code: not dead code, so ignoreDeadCode leaves it.
            assertThat(line(run(scan, text(", ignoreDeadCode", prod)), UNREAD)).isEqualTo(UNREAD + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");

            // Java: the raw read under profiles("prod"), and with ignoreDeadCode.
            Supplier<Query<Row2<MethodRef, Tri>>> covers = covers();
            assertThat(java(scan, covers.get().assuming(ConfigAssumptions.profiles("prod")), UNREAD)).isEqualTo(Tri.UNKNOWN);
            assertThat(java(scan, Settings.inheritAndOverride().ignoreDeadCode(true).call(covers).assuming(ConfigAssumptions.profiles("prod")), UNREAD))
                    .isEqualTo(Tri.UNKNOWN);
        }
    }

    /** ignoreDeadCode: an ignore in code no customizer bean is known to run, off and on, nested, in text and Java. */
    @ParameterizedTest
    @FixtureSource
    void anIgnoreNoCustomizerBeanRunsIsDeadOnlyUnderIgnoreDeadCode(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = alone(fixture, dir, "dead")) {
            List<String> off = run(scan, text("", ""));
            assertThat(line(off, DEAD)).isEqualTo(DEAD + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(off, LIVE)).isEqualTo(LIVE + " | TRUE | TRUE | TRUE | TRUE");
            assertThat(header(off)).doesNotContain("ignoreDeadCode");

            List<String> on = run(scan, text(", ignoreDeadCode", ""));
            assertThat(line(on, DEAD)).isEqualTo(DEAD + " | FALSE | FALSE | FALSE | FALSE");
            assertThat(line(on, LIVE)).isEqualTo(LIVE + " | TRUE | TRUE | TRUE | TRUE");
            assertThat(header(on)).contains("under ignoreDeadCode");
            assertThat(run(scan, text(", ignoreDeadCode true", ""))).isEqualTo(on);

            // Nested: switched off again inside, so FALSE comes only where the setting is in force.
            String nested = """
                    import def webRoots, ignoredAll, ignoredSome from "security-endpoints.query"
                    with ignoreDeadCode {
                        with domain spring, ignoreDeadCode false {
                            %s
                            from handler h select h.method, rawAll(h.request), rawSome(h.request), ignoredAll(h.request), ignoredSome(h.request)
                                orderedBy h.method
                        }
                    }
                    """.formatted(RAW);
            assertThat(run(scan, nested)).isEqualTo(off);

            // Java: the named method, the generic one, and nested off again.
            Supplier<Query<Row2<MethodRef, Tri>>> covers = covers();
            assertThat(java(scan, covers.get(), DEAD)).isEqualTo(Tri.UNKNOWN);
            assertThat(java(scan, Settings.inheritAndOverride().ignoreDeadCode(true).call(covers), DEAD)).isEqualTo(Tri.FALSE);
            assertThat(java(scan, Settings.inheritAndOverride().with(Schema.IGNORE_DEAD_CODE, true).call(covers), DEAD)).isEqualTo(Tri.FALSE);
            assertThat(java(scan, Settings.inheritAndOverride().ignoreDeadCode().call(() -> Settings.inheritAndOverride().ignoreDeadCode(false)
                    .call(covers)), DEAD)).isEqualTo(Tri.UNKNOWN);
            assertThat(java(scan, Settings.inheritAndOverride().ignoreDeadCode(true).call(covers), LIVE)).isEqualTo(Tri.TRUE);
            assertThat(Settings.inheritAndOverride().ignoreDeadCode(true).call(covers).toText()).startsWith("with domain spring, ignoreDeadCode {");
        }
    }

    /**
     * Both packages together: the unread bean {@code b()} may be any customizer, so {@code IgnoreHelpers.dead}'s
     * {@code m.customizerBean} is partial with no row, which is also code no customizer bean is known to run: FALSE under
     * {@code ignoreDeadCode}, UNKNOWN by default.
     */
    @ParameterizedTest
    @FixtureSource
    void aPartialCustomizerBeanWithNoRowIsDeadToo(Fixture fixture) {
        try (FixtureScan scan = FixtureScan.of(fixture, "ignores")) {
            assertThat(line(run(scan, text("", "")), DEAD)).isEqualTo(DEAD + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(run(scan, text(", ignoreDeadCode", "")), DEAD)).isEqualTo(DEAD + " | FALSE | FALSE | FALSE | FALSE");
            assertThat(line(run(scan, text(", ignoreDeadCode", "")), LIVE)).isEqualTo(LIVE + " | TRUE | TRUE | TRUE | TRUE");
            assertThat(line(run(scan, text("", "assuming profiles(\"prod\")")), UNREAD)).isEqualTo(UNREAD + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            String partial = Queries.run("ignores", """
                    with domain spring { from method m, m.customizerBean b where m.name == "dead" select m, b }
                    """, scan.scan(), QueryFile.LIBRARY).results().getLast().render();
            assertThat(partial).contains("-- 0 rows, partial");
        }
    }

    /**
     * {@code m.customizerBean} reads only the method Spring calls and the lambdas written in it, so code a customizer
     * reaches through a method reference or a lambda held in a field has no row, though it runs. Under
     * {@code ignoreDeadCode} it isn't dead: an entry point reaches it, so it isn't FALSE under the setting (that would be
     * a wrong FALSE); by default each is UNKNOWN.
     */
    @ParameterizedTest
    @FixtureSource
    void codeACustomizerReachesWithoutACustomizerBeanRowIsNotDead(Fixture fixture, @TempDir Path dir) throws IOException {
        String ignoring = fixture.bootMajor() == 2 ? "antMatchers" : "requestMatchers";
        String source = """
                package probe;
                import java.util.function.Consumer;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                import org.springframework.security.config.annotation.web.builders.WebSecurity;
                import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
                import org.springframework.stereotype.Component;
                import org.springframework.web.bind.annotation.GetMapping;
                import org.springframework.web.bind.annotation.RestController;
                @SpringBootApplication
                public class Probe {
                }
                final class Helpers {
                    static void ref(WebSecurity web) { web.ignoring().%1$s("/ref/**"); }
                    static final Consumer<WebSecurity> STATIC = web -> web.ignoring().%1$s("/static/**");
                    static void dead(WebSecurity web) { web.ignoring().%1$s("/dead/**"); }
                }
                @Component
                class ByReference implements WebSecurityCustomizer {
                    public void customize(WebSecurity web) { Consumer<WebSecurity> c = Helpers::ref; c.accept(web); }
                }
                @Component
                class ByField implements WebSecurityCustomizer {
                    private final Consumer<WebSecurity> held = web -> web.ignoring().%1$s("/field/**");
                    public void customize(WebSecurity web) { held.accept(web); }
                }
                @Component
                class ByStatic implements WebSecurityCustomizer {
                    public void customize(WebSecurity web) { Helpers.STATIC.accept(web); }
                }
                @RestController
                class Endpoints {
                    @GetMapping("/ref/x") String ref() { return "up"; }
                    @GetMapping("/field/x") String field() { return "up"; }
                    @GetMapping("/static/x") String statik() { return "up"; }
                    @GetMapping("/dead/x") String dead() { return "up"; }
                }
                """.formatted(ignoring);
        try (FixtureScan scan = ConditionalCustomizerTest.probe(fixture, dir, source)) {
            List<String> off = run(scan, text("", ""));
            List<String> on = run(scan, text(", ignoreDeadCode", ""));
            for (String endpoint : List.of("probe.Endpoints#ref()", "probe.Endpoints#field()", "probe.Endpoints#statik()")) {
                String before = line(off, endpoint);
                assertThat(before).doesNotContain("FALSE");
                assertThat(line(on, endpoint)).as("reached code isn't dead").isEqualTo(before);
            }
            assertThat(line(off, "probe.Endpoints#dead()")).isEqualTo("probe.Endpoints#dead() | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(on, "probe.Endpoints#dead()")).isEqualTo("probe.Endpoints#dead() | FALSE | FALSE | FALSE | FALSE");
        }
    }

    private static Supplier<Query<Row2<MethodRef, Tri>>> covers() {
        Var<Handler> h = Handlers.HANDLER.as("h");
        var i = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("i");
        return () -> from(h, i).where(i.get(TraceStep.KIND).eq("Ignore"))
                .select(h.get(Handler.METHOD), WebFunctions.COVERS.call(i.get(MatcherRequests.REQUEST), h.get(Handler.REQUEST)));
    }

    private static Tri java(FixtureScan scan, Query<Row2<MethodRef, Tri>> query, String method) {
        List<Tri> answers = query.rows(scan.scan()).stream().map(Fact::value).filter(row -> row.first().render().startsWith(method)).map(Row2::second)
                .distinct().toList();
        assertThat(answers).as(query.toText()).hasSize(1);
        return answers.getFirst();
    }

    private static List<String> run(FixtureScan scan, String text) {
        return Queries.run("ignores", text, scan.scan(), QueryFile.LIBRARY).results().getLast().render().lines().map(String::strip).toList();
    }

    private static String header(List<String> rows) {
        return rows.stream().filter(row -> row.startsWith("-- ")).findFirst().orElseThrow();
    }

    private static String line(List<String> rows, String method) {
        List<String> matching = rows.stream().filter(row -> row.startsWith(method + " |")).toList();
        assertThat(matching).as("rows for %s in %s", method, rows).hasSize(1);
        return matching.getFirst();
    }

    /** The ignores application's class and one of its packages, scanned alone. */
    static FixtureScan alone(Fixture fixture, Path dir, String pkg) {
        Fixture.SourceSet ignores = fixture.sourceSet("ignores");
        Path classes = dir.resolve("classes");
        for (Path root : ignores.classes()) {
            copy(root, root.resolve("fixture/ignores/IgnoresApplication.class"), classes);
            Path only = root.resolve("fixture/ignores/" + pkg);
            if (Files.isDirectory(only)) {
                try (Stream<Path> files = Files.walk(only)) {
                    files.filter(Files::isRegularFile).forEach(file -> copy(root, file, classes));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        Inputs.Builder builder = Inputs.builder().application(classes);
        ignores.libraries().forEach(library -> builder.library(library.path()));
        builder.librariesComplete(true);
        return FixtureScan.of(fixture.name() + "-ignores-" + pkg, builder.build());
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
