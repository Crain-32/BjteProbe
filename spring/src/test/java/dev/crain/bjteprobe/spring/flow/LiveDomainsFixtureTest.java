package dev.crain.bjteprobe.spring.flow;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.MethodRef;
import dev.crain.bjteprobe.code.calls.CallSite;
import dev.crain.bjteprobe.codequery.CodeFacts;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.dsl.Query;
import dev.crain.bjteprobe.query.dsl.Row1;
import dev.crain.bjteprobe.query.dsl.Settings;
import dev.crain.bjteprobe.query.dsl.TypeRef;
import dev.crain.bjteprobe.query.dsl.Var;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.QueryFile;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * What a library calls by reflection is its domain's rule, and spring includes the library domains, on
 * {@code fixture.ignores.domains} (every generation; its classes Spring mustn't scan are in
 * {@code fixture.domainsextra}): each class a library makes is live under {@code ignoreDeadCode}. Were they called
 * dead, every port but {@code BeanPort} would drop under the setting (a wrong TRUE), and
 * {@code DomainsIgnoredController#nest()} would read {@code FALSE ×4} (a wrong FALSE); off, nothing moves. This class
 * uses only the query languages.
 */
class LiveDomainsFixtureTest {
    static final String TARGET = "fixture.ignores.domains.Target#run()";
    private static final String QUERY = "from method m, m.calls c where m == fixture.ignores.domains.Target#run() select m, targets(c)";
    /** What no entry point reaches: a dead helper, and one only a dead helper calls. */
    static final List<String> DEAD = List.of("DeadChainPort", "DeadPort");

    /** Every port {@code Target} is given: by a bean (BeanPort), and by each case's {@code Makes.x()}. */
    static List<String> ports(Fixture fixture) {
        List<String> ports = new ArrayList<>(List.of("BeanPort", "ConfigImportPort", "DeadChainPort", "DeadPort", "FormSetterPort", "JsonComponentPort",
                "JsonCreatorPort", "JsonGetterPort", "JsonNestedPort", "JsonSetterPort", "LambdaDefaultPort", "ListBodyPort", "NestedConfigPort",
                "PropsNestedPort", "PropsScanPort", "SpringHandlersPort"));
        if (fixture.bootMajor() != 2) {
            ports.add("RecordAccessorPort");
        }
        return ports.stream().sorted().toList();
    }

    /** targets(c) through the hand-made Target, off and on, in text and Java, alone and in the whole ignores application. */
    @ParameterizedTest
    @FixtureSource
    void whatALibrarySpringBringsInRunsIsLiveUnderIgnoreDeadCode(Fixture fixture, @TempDir Path dir) {
        List<String> ports = ports(fixture);
        List<String> live = ports.stream().filter(port -> !DEAD.contains(port)).toList();
        try (FixtureScan scan = alone(fixture, dir)) {
            String off = render(scan, "with domain spring { " + QUERY + " }");
            assertThat(row(off)).isEqualTo(TARGET + " | " + render(ports));
            assertThat(off).doesNotContain("ignoreDeadCode");

            // Every live port, not BeanPort's alone.
            String on = render(scan, "with domain spring, ignoreDeadCode { " + QUERY + " }");
            assertThat(row(on)).isEqualTo(TARGET + " | " + render(live));
            assertThat(on).contains("-- 1 row, complete, under callDepth 8, ignoreDeadCode");
            assertThat(row(render(scan, "with domain spring.dataflow, ignoreDeadCode { " + QUERY + " }"))).isEqualTo(row(on));
            assertThat(render(scan, "with domain spring { " + QUERY + " }")).isEqualTo(off);

            // Java: the same, and its text renders the same.
            Var<MethodRef> m = CodeFacts.METHOD.as("m");
            Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
            Supplier<Query<Row1<List<MethodRef>>>> query = () -> from(m, c).where(m.subtypeOf(TypeRef.named("fixture.ignores.domains.Target").method("run")))
                    .select(Proxies.TARGETS.call(c));
            assertThat(java(scan, query.get())).isEqualTo(render(ports) + " TRUE");
            Query<Row1<List<MethodRef>>> javaOn = Settings.inheritAndOverride().ignoreDeadCode(true).call(query::get);
            assertThat(java(scan, javaOn)).isEqualTo(render(live) + " TRUE");
            assertThat(javaOn.evaluate(scan.scan()).render()).isEqualTo(render(scan, javaOn.toText()));

            // m.callers reads the same: each port a library runs keeps its caller, Target#run().
            String callers = "with domain spring, ignoreDeadCode { from method m, m.callers c where m == fixture.ignores.domains.%s#go() select c.method }";
            for (String port : live) {
                assertThat(render(scan, callers.formatted(port))).as(port).contains("\n" + TARGET + "\n");
            }
            assertThat(render(scan, callers.formatted("DeadPort"))).contains("-- 0 rows").doesNotContain("\n" + TARGET);
        }
        try (FixtureScan whole = FixtureScan.of(fixture, "ignores")) {
            assertThat(row(render(whole, "with domain spring, ignoreDeadCode { " + QUERY + " }"))).isEqualTo(TARGET + " | " + render(live));
        }
    }

    /** A customizer bean in an imported configuration's nested class runs, so its ignore isn't dead; a helper nothing calls is. */
    @ParameterizedTest
    @FixtureSource
    void aCustomizerInAnImportedConfigurationsNestedClassStillIgnores(Fixture fixture, @TempDir Path dir) {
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
                """;
        String nest = "fixture.ignores.domains.DomainsIgnoredController#nest()";
        String dead = "fixture.ignores.domains.DomainsIgnoredController#dead()";
        try (FixtureScan scan = alone(fixture, dir)) {
            List<String> off = rows(scan, text.formatted(""));
            List<String> on = rows(scan, text.formatted(", ignoreDeadCode"));
            assertThat(line(off, nest)).isEqualTo(nest + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            // Under the setting as off: UNKNOWN, not FALSE ×4.
            assertThat(line(on, nest)).isEqualTo(nest + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(off, dead)).isEqualTo(dead + " | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN");
            assertThat(line(on, dead)).isEqualTo(dead + " | FALSE | FALSE | FALSE | FALSE");
        }
    }

    private static String render(List<String> ports) {
        return ports.stream().map(port -> "fixture.ignores.domains." + port + "#go()").toList().toString();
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

    static String render(FixtureScan scan, String text) {
        return Queries.run("t", text, scan.scan()).results().getLast().render();
    }

    private static List<String> rows(FixtureScan scan, String text) {
        return Queries.run("ignores", text, scan.scan(), QueryFile.LIBRARY).results().getLast().render().lines().map(String::strip).toList();
    }

    private static String line(List<String> rows, String method) {
        List<String> matching = rows.stream().filter(row -> row.startsWith(method + " |")).toList();
        assertThat(matching).as("rows for %s in %s", method, rows).hasSize(1);
        return matching.getFirst();
    }

    /**
     * The ignores application's class, {@code fixture.ignores.domains}, {@code fixture.domainsextra} and the source set's
     * resources (its application.properties, the file it imports, spring.handlers), scanned alone.
     */
    static FixtureScan alone(Fixture fixture, Path dir) {
        Fixture.SourceSet ignores = fixture.sourceSet("ignores");
        Path classes = dir.resolve("classes");
        for (Path root : ignores.classes()) {
            copy(root, root.resolve("fixture/ignores/IgnoresApplication.class"), classes);
            for (String pkg : List.of("fixture/ignores/domains", "fixture/domainsextra")) {
                Path only = root.resolve(pkg);
                if (Files.isDirectory(only)) {
                    try (Stream<Path> files = Files.walk(only)) {
                        files.filter(Files::isRegularFile).forEach(file -> copy(root, file, classes));
                    } catch (IOException e) {
                        throw new UncheckedIOException(e);
                    }
                }
            }
        }
        Inputs.Builder builder = Inputs.builder().application(classes).application(ignores.resources());
        ignores.libraries().forEach(library -> builder.library(library.path()));
        builder.librariesComplete(true);
        return FixtureScan.of(fixture.name() + "-ignores-domains", builder.build());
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
