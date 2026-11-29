package dev.crain.bjteprobe.spring.flow;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Row2;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.spring.grammar.GrammarFacts;
import dev.crain.bjteprobe.spring.grammar.HttpSecurityGrammar;
import dev.crain.bjteprobe.spring.grammar.TraceStep;
import dev.crain.bjteprobe.spring.security.MatcherRequests;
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
 * The live-code SPI with spring's generic provider, on {@code fixture.ignores.live} (every generation): classes Spring
 * makes by a class literal, a name, an annotation or a registration file are live under {@code ignoreDeadCode}. Were
 * they called dead, {@code Target#run()}'s {@code targets(c)} would lose their ports, complete (a wrong TRUE), and a
 * customizer made so would have its ignore dropped (a wrong FALSE). With the setting off, nothing moves. This class
 * uses only the query languages.
 */
class LiveCodeFixtureTest {
    static final String TARGET = "fixture.ignores.live.Target#run()";
    /** Every port {@code Target} is given: by a bean (BeanPort), and by each case's {@code Makes.x()}. */
    static final List<String> PORTS = List.of("BeanPort", "CondPort", "ContextPort", "DeadChainPort", "DeadPort", "ExtraPort", "FactoriesPort",
            "InstantiatedPort", "ListenerPort", "ReflectedPort", "RegisteredPort", "SelectedPort", "SpelPort");
    /** What no entry point reaches: a dead helper, and one only a dead helper calls. */
    static final List<String> DEAD = List.of("DeadChainPort", "DeadPort");
    private static final String QUERY = "from method m, m.calls c where m == fixture.ignores.live.Target#run() select m, targets(c)";

    /** targets(c) through the hand-made Target, off and on, in text and Java, alone and in the whole ignores application. */
    @ParameterizedTest
    @FixtureSource
    void aClassSpringMakesByNameIsLiveUnderIgnoreDeadCode(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = alone(fixture, dir)) {
            String off = render(scan, "with domain spring { " + QUERY + " }");
            assertThat(row(off)).isEqualTo(TARGET + " | " + ports(PORTS));
            assertThat(off).doesNotContain("ignoreDeadCode");

            // Every port but the dead ones, though each class is made by Spring, by a name or a literal.
            String on = render(scan, "with domain spring, ignoreDeadCode { " + QUERY + " }");
            assertThat(row(on)).isEqualTo(TARGET + " | " + ports(PORTS.stream().filter(port -> !DEAD.contains(port)).toList()));
            assertThat(on).contains("under callDepth 8, ignoreDeadCode");
            // An area of the domain in scope runs the spring provider too.
            assertThat(row(render(scan, "with domain spring.dataflow, ignoreDeadCode { " + QUERY + " }"))).isEqualTo(row(on));
            // Off again inside, and after: as off.
            assertThat(render(scan, "with ignoreDeadCode { with domain spring, ignoreDeadCode false { " + QUERY + " } }")).isEqualTo(off);
            assertThat(render(scan, "with domain spring { " + QUERY + " }")).isEqualTo(off);

            // Java: the same, and its text renders the same.
            Var<MethodRef> m = CodeFacts.METHOD.as("m");
            Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
            Supplier<Query<Row1<List<MethodRef>>>> query = () -> from(m, c).where(m.subtypeOf(TypeRef.named("fixture.ignores.live.Target").method("run")))
                    .select(Proxies.TARGETS.call(c));
            assertThat(java(scan, query.get())).isEqualTo(ports(PORTS) + " TRUE");
            Query<Row1<List<MethodRef>>> javaOn = Settings.inheritAndOverride().ignoreDeadCode(true).call(query::get);
            assertThat(java(scan, javaOn)).isEqualTo(ports(PORTS.stream().filter(port -> !DEAD.contains(port)).toList()) + " TRUE");
            assertThat(java(scan, Settings.inheritAndOverride().with(Schema.IGNORE_DEAD_CODE, true).call(query::get))).isEqualTo(java(scan, javaOn));
            assertThat(java(scan, Settings.inheritAndOverride().ignoreDeadCode().call(() -> Settings.inheritAndOverride().ignoreDeadCode(false)
                    .call(query::get)))).isEqualTo(ports(PORTS) + " TRUE");
            assertThat(javaOn.evaluate(scan.scan()).render()).isEqualTo(render(scan, javaOn.toText()));

            // m.callers under the domain reads the same: a port Spring makes by name keeps its caller, Target#run().
            String callers = "from method m, m.callers c where m == fixture.ignores.live.%s#go() select c.method";
            for (String port : List.of("SpelPort", "CondPort", "RegisteredPort", "FactoriesPort", "ListenerPort")) {
                assertThat(render(scan, "with domain spring, ignoreDeadCode { " + callers.formatted(port) + " }")).as(port)
                        .contains("\n" + TARGET + "\n");
            }
            assertThat(render(scan, "with domain spring, ignoreDeadCode { " + callers.formatted("DeadPort") + " }")).contains("-- 0 rows").doesNotContain("\n" + TARGET);
        }
        try (FixtureScan whole = FixtureScan.of(fixture, "ignores")) {
            assertThat(row(render(whole, "with domain spring, ignoreDeadCode { " + QUERY + " }")))
                    .isEqualTo(TARGET + " | " + ports(PORTS.stream().filter(port -> !DEAD.contains(port)).toList()));
        }
    }

    /** A customizer Spring makes by name runs, so its ignore isn't dead; one nothing runs is. */
    @ParameterizedTest
    @FixtureSource
    void aCustomizerSpringMakesByNameStillIgnoresUnderIgnoreDeadCode(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = alone(fixture, dir)) {
            List<String> off = ignores(scan, "");
            List<String> on = ignores(scan, ", ignoreDeadCode");
            for (String endpoint : List.of("registered", "selected", "context", "extra", "reflected")) {
                String method = "fixture.ignores.live.LiveIgnoredController#" + endpoint + "()";
                // Under the setting as off: UNKNOWN, not FALSE ×4.
                assertThat(line(off, method)).as(endpoint).isEqualTo(method + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
                assertThat(line(on, method)).as(endpoint).isEqualTo(line(off, method));
            }
            String dead = "fixture.ignores.live.LiveIgnoredController#dead()";
            assertThat(line(off, dead)).isEqualTo(dead + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(on, dead)).isEqualTo(dead + " | FALSE | FALSE | FALSE | FALSE");

            // Java, as IgnoresDeadCodeTest reads it.
            Var<Handler> h = Handlers.HANDLER.as("h");
            var i = GrammarFacts.TRACE.of(HttpSecurityGrammar.GRAMMAR).as("i");
            Supplier<Query<Row2<MethodRef, Tri>>> covers = () -> from(h, i).where(i.get(TraceStep.KIND).eq("Ignore"))
                    .select(h.get(Handler.METHOD), WebFunctions.COVERS.call(i.get(MatcherRequests.REQUEST), h.get(Handler.REQUEST)));
            Query<Row2<MethodRef, Tri>> javaOn = Settings.inheritAndOverride().ignoreDeadCode(true).call(covers);
            assertThat(java(scan, javaOn, "fixture.ignores.live.LiveIgnoredController#registered()")).isEqualTo(Tri.UNKNOWN);
            assertThat(java(scan, javaOn, "fixture.ignores.live.LiveIgnoredController#reflected()")).isEqualTo(Tri.UNKNOWN);
            assertThat(java(scan, javaOn, dead)).isEqualTo(Tri.FALSE);
            assertThat(java(scan, covers.get(), dead)).isEqualTo(Tri.UNKNOWN);
        }
    }

    /**
     * A spring definition called from a statement with no {@code with domain} runs with the domains its body names, so
     * spring's provider runs. Otherwise only {@code main} and static initializers would be entry points, every bean's
     * code would be dead, and a customizer bean's ignore would read FALSE.
     */
    @ParameterizedTest
    @FixtureSource
    void aSpringDefinitionCalledWithNoDomainInScopeStillRunsSpringsProvider(Fixture fixture, @TempDir Path dir) {
        try (FixtureScan scan = alone(fixture, dir)) {
            String text = """
                    import def webRoots from "security-endpoints.query"
                    with domain spring {
                        def ign(m: Method) = exists handler h, webRoots() w, trace i where h.method == m and i.root == w.root
                            and i.grammar == "httpSecurity" and i.kind == "Ignore" and covers(i.request, h.request)
                    }
                    with ignoreDeadCode { from method m where m.owner.name == "fixture.ignores.live.LiveIgnoredController" select m, ign(m) orderedBy m }
                    """;
            List<String> rows = Queries.run("ignores", text, scan.scan(), QueryFile.LIBRARY).results().getLast().render().lines().map(String::strip).toList();
            for (String endpoint : List.of("registered", "selected", "context", "extra", "reflected")) {
                String method = "fixture.ignores.live.LiveIgnoredController#" + endpoint + "()";
                assertThat(line(rows, method)).isEqualTo(method + " | UNKNOWN");
            }
            assertThat(line(rows, "fixture.ignores.live.LiveIgnoredController#dead()")).isEqualTo("fixture.ignores.live.LiveIgnoredController#dead() | FALSE");
        }
    }

    static String ports(List<String> ports) {
        return ports.stream().map(port -> "fixture.ignores.live." + port + "#go()").toList().toString();
    }

    private static String row(String render) {
        List<String> rows = render.lines().filter(line -> line.startsWith(TARGET + " |")).toList();
        assertThat(rows).as(render).hasSize(1);
        return rows.getFirst();
    }

    private static String java(FixtureScan scan, Query<Row1<List<MethodRef>>> query) {
        var rows = query.rows(scan.scan());
        assertThat(rows).hasSize(1);
        return rows.getFirst().value().first().stream().map(CodeTypes::render).toList() + " " + rows.getFirst().truth();
    }

    private static Tri java(FixtureScan scan, Query<Row2<MethodRef, Tri>> query, String method) {
        List<Tri> answers = query.rows(scan.scan()).stream().map(Fact::value).filter(row -> row.first().render().startsWith(method)).map(Row2::second)
                .distinct().toList();
        assertThat(answers).as(query.toText()).hasSize(1);
        return answers.getFirst();
    }

    static String render(FixtureScan scan, String text) {
        return Queries.run("t", text, scan.scan()).results().getLast().render();
    }

    private static List<String> ignores(FixtureScan scan, String settings) {
        String text = """
                import def webRoots, ignoredAll, ignoredSome from "security-endpoints.query"
                with domain spring%s {
                def rawAll(r: RequestPattern) = exists webRoots() w, trace i
                    where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and covers(i.request, r)
                def rawSome(r: RequestPattern) = exists webRoots() w, trace i
                    where i.root == w.root and i.grammar == "httpSecurity" and i.kind == "Ignore" and overlaps(i.request, r)
                from handler h select h.method, rawAll(h.request), rawSome(h.request), ignoredAll(h.request), ignoredSome(h.request)
                    orderedBy h.method
                }
                """.formatted(settings);
        return Queries.run("ignores", text, scan.scan(), QueryFile.LIBRARY).results().getLast().render().lines().map(String::strip).toList();
    }

    private static String line(List<String> rows, String method) {
        List<String> matching = rows.stream().filter(row -> row.startsWith(method + " |")).toList();
        assertThat(matching).as("rows for %s in %s", method, rows).hasSize(1);
        return matching.getFirst();
    }

    /** The ignores application's class, {@code fixture.ignores.live} and the source set's resources (its spring.factories), scanned alone. */
    static FixtureScan alone(Fixture fixture, Path dir) {
        Fixture.SourceSet ignores = fixture.sourceSet("ignores");
        Path classes = dir.resolve("classes");
        for (Path root : ignores.classes()) {
            copy(root, root.resolve("fixture/ignores/IgnoresApplication.class"), classes);
            Path only = root.resolve("fixture/ignores/live");
            if (Files.isDirectory(only)) {
                try (Stream<Path> files = Files.walk(only)) {
                    files.filter(Files::isRegularFile).forEach(file -> copy(root, file, classes));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        Inputs.Builder builder = Inputs.builder().application(classes).application(ignores.resources());
        ignores.libraries().forEach(library -> builder.library(library.path()));
        builder.librariesComplete(true);
        return FixtureScan.of(fixture.name() + "-ignores-live", builder.build());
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
