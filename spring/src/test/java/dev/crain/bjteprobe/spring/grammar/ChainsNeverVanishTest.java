package dev.crain.bjteprobe.spring.grammar;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.CodeIndex;
import dev.crain.bjteprobe.code.MethodInfo;
import dev.crain.bjteprobe.code.TypeInfo;
import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.code.ir.Block;
import dev.crain.bjteprobe.code.ir.Expr;
import dev.crain.bjteprobe.code.ir.Stmt;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.core.Symbol;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.AccessFlag;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * A method whose code writes or reads a chain always gives a trace step or a diagnostic; it never gives nothing. In
 * every source set of every fixture, and in the heap probes ({@code src/test/resources/heap-probes/}, compiled per
 * generation), every application method whose code calls a method of a grammar's root type ({@code HttpSecurity},
 * {@code ServerHttpSecurity}, a client builder, ...) has a {@code trace} step there, or a diagnostic about it. The
 * heap probe's four for-each methods over an immutable container ({@code zMapOfValuesForWriteConst} and the like) guard
 * the case where the class hierarchy reads the JDK iterator's {@code hasNext()} as an application iterator's
 * {@code true}: the code after the loop would never run, and the method's chain would vanish.
 */
class ChainsNeverVanishTest {
    @ParameterizedTest
    @FixtureSource
    void everySourceSetsChainCodeGivesAStepOrADiagnostic(Fixture fixture) {
        for (String sourceSet : fixture.sourceSets().keySet()) {
            try (FixtureScan scan = FixtureScan.of(fixture, sourceSet)) {
                assertThat(silent(scan)).as(fixture.name() + " " + sourceSet).isEmpty();
            }
        }
    }

    @ParameterizedTest
    @FixtureSource
    void theHeapProbesChainCodeGivesAStepOrADiagnostic(Fixture fixture, @TempDir Path dir) throws IOException {
        try (FixtureScan scan = probes(fixture, dir)) {
            List<String> silent = silent(scan);
            assertThat(silent).isEmpty();
            // The probes' methods that set a matcher, in particular the four for-each methods over an immutable container.
            Set<String> traced = located(scan);
            for (String method : List.of("pMapOfValuesForWrite", "zMapOfValuesForRead", "zListOfOneArrayForWrite", "zMapOfValuesForWriteConst")) {
                assertThat(traced).as(method).anyMatch(where -> where.startsWith("probe.Probe#" + method + "("));
            }
            // The probes' own convention: a p* chain's pattern can be changed by the JDK or an override, so "an /a/**
            // matcher" and "no /b/** matcher" are never both sure; an h* chain is handed, so never complete.
            String rows = Queries.run("probes", PROBE_ROWS, scan.scan()).results().getFirst().render();
            List<String> wrong = rows.lines().filter(line -> line.startsWith("\"p") && line.endsWith("| TRUE | TRUE")
                    || line.startsWith("\"h") && !line.endsWith("[partial]") && !line.endsWith("| FALSE | FALSE")).toList();
            assertThat(wrong).isEmpty();
            assertThat(rows.lines().filter(line -> line.startsWith("\"")).count()).isGreaterThan(150);
        }
    }

    /** Per probe chain: an {@code /a/**} matcher; no {@code /b/**} matcher. */
    static final String PROBE_ROWS = """
            with domain spring {
            def matcherFor(root: Location, pattern: String) = exists trace s
                where s.root == root and s.grammar == "httpSecurity" and s.kind == "SecurityMatcher" and pattern in s.patterns
            from trace c where c.outcome == "ROOT" and c.grammar == "httpSecurity" and startsWith(c.method.owner.name, "probe.")
            select c.method.name, matcherFor(c.root, "/a/**"), not matcherFor(c.root, "/b/**")
            orderedBy c.method.name
            }
            """;

    /** The methods with chain code that have no trace step and no diagnostic. */
    static List<String> silent(FixtureScan scan) {
        CodeIndex index = scan.index();
        Set<String> located = located(scan);
        List<String> silent = new ArrayList<>();
        for (TraceGrammar<?, ?> grammar : GrammarFacts.GRAMMARS) {
            List<String> roots = names(scan, grammar.roots().keySet());
            if (roots.isEmpty()) {
                continue;
            }
            List<String> gate = names(scan, grammar.tracing()).stream().map(name -> "L" + name.replace('.', '/') + ";").toList();
            for (TypeInfo type : index.applicationTypes()) {
                for (MethodInfo method : type.methods()) {
                    if (!method.hasCode() || method.is(AccessFlag.BRIDGE) || !grammar.tracing().isEmpty()
                            && gate.stream().noneMatch(method.ref().descriptor()::contains)) {
                        continue;
                    }
                    String where = method.ref().owner().binaryName() + "#" + method.ref().key().render();
                    if (callsRoot(index, method, roots) && located.stream().noneMatch(at -> at.startsWith(where))) {
                        silent.add(grammar.name() + ": " + where);
                    }
                }
            }
        }
        return silent;
    }

    /** Where each trace step and each trace diagnostic is: {@code owner#name(descriptor)...}. */
    private static Set<String> located(FixtureScan scan) {
        Set<String> located = new TreeSet<>();
        scan.rows(GrammarFacts.TRACE).forEach(row -> located.add(row.value().location().render()));
        scan.relation(GrammarFacts.TRACE).diagnostics().forEach(diagnostic -> located.add(diagnostic.at().render()));
        return located;
    }

    private static List<String> names(FixtureScan scan, java.util.Collection<Symbol.TypeSym> types) {
        return types.stream().flatMap(type -> scan.vocabulary().resolve(type).names().stream()).distinct().toList();
    }

    /** Whether {@code method}'s code calls a method of (a subtype of) one of {@code roots}, on any path. */
    private static boolean callsRoot(CodeIndex index, MethodInfo method, List<String> roots) {
        Optional<dev.crain.bjteprobe.code.ir.Body> body = index.body(method.ref());
        if (body.isEmpty()) {
            return false;
        }
        for (Block block : body.get().blocks()) {
            for (Stmt statement : block.statements()) {
                Expr expr = statement instanceof Stmt.Assign assign ? assign.expr() : statement instanceof Stmt.Eval eval ? eval.expr() : null;
                if (expr instanceof Expr.Invoke invoke && invoke.receiver().isPresent()) {
                    TypeName owner = invoke.method().owner();
                    if (roots.stream().anyMatch(root -> owner.binaryName().equals(root) || index.hierarchy().isSubtype(owner, TypeName.of(root)) == Tri.TRUE)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** The heap probes, compiled against the {@code handoff} source set's libraries for this generation. */
    static FixtureScan probes(Fixture fixture, Path dir) throws IOException {
        Fixture.SourceSet handoff = fixture.sourceSet("handoff");
        String matcher = fixture.bootMajor() == 2 ? "antMatcher(" : "securityMatcher(";
        List<String> files = new ArrayList<>();
        List<String> probes = new ArrayList<>(List.of("Probe", "ClosedProbe"));
        if (handoff.release() >= 17) {
            probes.add("Probe17"); // Collectors.teeing, Java 12
        }
        for (String probe : probes) {
            Path file = Files.createDirectories(dir.resolve("src/probe")).resolve(probe + ".java");
            Files.writeString(file, resource("/heap-probes/" + probe + ".java.txt").replace("SM(", matcher));
            files.add(file.toString());
        }
        Path classes = Files.createDirectories(dir.resolve("classes"));
        String classpath = handoff.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-classpath", classpath, "--release",
                Integer.toString(handoff.release()), "-g", "-parameters", "-proc:none", "-nowarn"));
        args.addAll(files);
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        if (ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(new String[0])) != 0) {
            throw new IllegalStateException(errors.toString(StandardCharsets.UTF_8));
        }
        Inputs.Builder input = Inputs.builder().application(classes);
        handoff.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of(fixture.name() + "-heap-probes", input.librariesComplete(true).build());
    }

    private static String resource(String name) throws IOException {
        try (InputStream in = ChainsNeverVanishTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IOException("no resource " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
