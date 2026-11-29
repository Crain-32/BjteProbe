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
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.spring.FixtureScan;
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
import javax.tools.ToolProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * The {@code ignoreDeadCode} setting: every {@code new O(..)} in any application method is a further path for
 * {@code O}'s fields by default; under {@code ignoreDeadCode}, only one in code an entry point reaches
 * ({@code LiveCode}, in code-query). On {@code fixture.handmade}, {@code RelayMaker#relayFor}, which nothing calls, makes
 * a {@code ParcelRelay} from what its callers pass: by default {@code ParcelRelay#pass}'s {@code targets(c)} is every
 * {@code Carrier}, UNKNOWN; under it, the injected {@code TruckCarrier} alone, TRUE.
 */
class DeadCodeObjectsTest {
    private static final String CARRY = "from method m, m.calls c where m.owner.package == \"fixture.handmade\" and c.target.name == \"carry\" "
            + "select m, targets(c), proxied(c)";
    private static final String BIKE = "fixture.handmade.BikeCarrier#carry(java.lang.String)";
    private static final String TRUCK = "fixture.handmade.TruckCarrier#carry(java.lang.String)";
    private static final String VAN = "fixture.handmade.VanCarrier#carry(java.lang.String)";
    private static final List<String> OFF = List.of(
            "fixture.handmade.ParcelDispatch#send(java.lang.String) | [" + BIKE + ", " + TRUCK + "] | FALSE",
            "fixture.handmade.ParcelEscort#guard(java.lang.String) | [" + TRUCK + "] | FALSE",
            "fixture.handmade.ParcelRelay#pass(java.lang.String) | [" + BIKE + ", " + TRUCK + ", " + VAN + "] | UNKNOWN ?");
    private static final List<String> ON = List.of(
            "fixture.handmade.ParcelDispatch#send(java.lang.String) | [" + BIKE + ", " + TRUCK + "] | FALSE",
            "fixture.handmade.ParcelEscort#guard(java.lang.String) | [" + TRUCK + "] | FALSE",
            "fixture.handmade.ParcelRelay#pass(java.lang.String) | [" + TRUCK + "] | FALSE");

    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /** targets(c), off and on, in text, nested, and in Java; m.callers and flow read the same. */
    @ParameterizedTest
    @FixtureSource
    void aNewInCodeNoEntryPointReachesCountsOnlyByDefault(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        assertThat(rows("with domain spring { " + CARRY + " }")).isEqualTo(OFF);
        assertThat(rows("with domain spring, ignoreDeadCode { " + CARRY + " }")).isEqualTo(ON);
        assertThat(rows("with domain spring, ignoreDeadCode true { " + CARRY + " }")).isEqualTo(ON);
        assertThat(rows("with domain spring, ignoreDeadCode { with ignoreDeadCode false { " + CARRY + " } }")).isEqualTo(OFF);
        assertThat(rows("with ignoreDeadCode { with domain spring { " + CARRY + " } }")).isEqualTo(ON);

        // The header says when it is on, and only then.
        assertThat(result("with domain spring, ignoreDeadCode { " + CARRY + " }").render()).contains("-- 3 rows, complete, under callDepth 8, ignoreDeadCode, scope App:");
        assertThat(result("with domain spring { " + CARRY + " }").render()).contains("-- 3 rows, complete, under callDepth 8, scope App:");
        // By default, the reason for the UNKNOWN names the dead code.
        assertThat(result("with domain spring { " + CARRY + " }").render()).contains("ParcelRelay.carrier is assigned parameter 0 of "
                + "fixture.handmade.RelayMaker#relayFor(fixture.handmade.Carrier), which makes a ParcelRelay itself, with new, and what its callers "
                + "pass isn't followed");

        // Java: the named method, the generic one, and nested off again.
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        java.util.function.Supplier<Query<Row1<List<MethodRef>>>> relay = () -> from(m, c)
                .where(m.subtypeOf(TypeRef.named("fixture.handmade.ParcelRelay").method("pass"))).select(Proxies.TARGETS.call(c));
        assertThat(java(relay.get())).isEqualTo("[" + BIKE + ", " + TRUCK + ", " + VAN + "] UNKNOWN");
        Query<Row1<List<MethodRef>>> on = Settings.inheritAndOverride().ignoreDeadCode(true).call(relay::get);
        assertThat(on.document()).isEqualTo(Queries.parse("with domain spring, ignoreDeadCode { from method m, m.calls c where m == "
                + "fixture.handmade.ParcelRelay#pass(..) select targets(c) }"));
        assertThat(java(on)).isEqualTo("[" + TRUCK + "] TRUE");
        assertThat(java(Settings.inheritAndOverride().with(Schema.IGNORE_DEAD_CODE, true).call(relay::get))).isEqualTo("[" + TRUCK + "] TRUE");
        assertThat(java(Settings.inheritAndOverride().ignoreDeadCode().call(() -> Settings.inheritAndOverride().ignoreDeadCode(false).call(relay::get))))
                .isEqualTo("[" + BIKE + ", " + TRUCK + ", " + VAN + "] UNKNOWN");

        // m.callers under the domain follows targets(c): under ignoreDeadCode, ParcelRelay#pass doesn't reach BikeCarrier#carry.
        String callers = "with domain spring%s { from method m, m.callers c where m == fixture.handmade.BikeCarrier#carry(..) select c.method }";
        assertThat(rows(callers.formatted(""))).containsExactly("fixture.handmade.ParcelDispatch#send(java.lang.String)",
                "fixture.handmade.ParcelRelay#pass(java.lang.String) ?");
        assertThat(rows(callers.formatted(", ignoreDeadCode"))).containsExactly("fixture.handmade.ParcelDispatch#send(java.lang.String)");

        // flow: the relay's parcel may reach VanCarrier#carry by default (UNKNOWN), and doesn't under it.
        String flow = "with domain spring%s { flow String source (from method m, m.parameters p where m == fixture.handmade.ParcelRelay#pass(..) "
                + "select p) sink fixture.handmade.VanCarrier#carry(..) }";
        assertThat(result(flow.formatted("")).render()).contains("-> fixture.handmade.VanCarrier#carry(java.lang.String)");
        assertThat(result(flow.formatted(", ignoreDeadCode")).render()).contains("-- 0 rows").contains("ignoreDeadCode");
    }

    /**
     * What an entry point reaches, on a probe, in every generation: {@code Target} is a bean injected with {@code Port}
     * (one bean, {@code BeanPort}), and made by hand with a new port in eight places. By default every one counts; under
     * {@code ignoreDeadCode}, only {@code DeadMaker}'s drops, which nothing makes or calls. Default methods count as the
     * object's methods.
     */
    @ParameterizedTest
    @FixtureSource
    void whatAnEntryPointReaches(Fixture fixture, @TempDir Path dir) throws IOException {
        Map<String, String> sources = new java.util.TreeMap<>();
        sources.put("probe/App.java", "package probe; @org.springframework.boot.autoconfigure.SpringBootApplication public class App { }");
        sources.put("probe/Port.java", "package probe; public interface Port { void go(); }");
        for (String port : List.of("Fast", "Slow", "Lam", "Wide", "Sub", "Hooked", "Tasked")) {
            sources.put("probe/" + port + ".java", "package probe; public class " + port + " implements Port { public void go() { } }");
        }
        sources.put("probe/BeanPort.java", "package probe; @org.springframework.stereotype.Component public class BeanPort implements Port { public void go() { } }");
        sources.put("probe/Target.java", """
                package probe;
                @org.springframework.stereotype.Component
                public class Target {
                    private final Port port;
                    public Target(Port port) { this.port = port; }
                    public void run() { port.go(); }
                }
                """);
        // A bean's method makes a plain object (so its methods are reached) and calls a static helper.
        sources.put("probe/Desk.java", """
                package probe;
                @org.springframework.stereotype.Component
                public class Desk {
                    public void work() { new Helper().make(); Helpers.viaLambda(); Maker maker = Helpers.maker(); maker.make(); new Thread(new MyTask()).start(); }
                }
                """);
        sources.put("probe/Helper.java", "package probe; public class Helper { public Target make() { return new Target(new Fast()); } }");
        // A lambda's body, reached where it is made; and an override reached through its interface (class hierarchy analysis).
        sources.put("probe/Helpers.java", """
                package probe;
                public final class Helpers {
                    static void viaLambda() { java.util.function.Supplier<Target> s = () -> new Target(new Lam()); s.get(); }
                    static Maker maker() { return null; }
                }
                """);
        sources.put("probe/Maker.java", "package probe; public interface Maker { Target make(); }");
        sources.put("probe/SubMaker.java", "package probe; public class SubMaker implements Maker { public Target make() { return new Target(new Sub()); } }");
        // A default method Spring calls on a bean (InitializingBean), and one the JDK calls on an object a bean makes
        // (Runnable): each is reached, so neither is dropped under the setting.
        sources.put("probe/Hook.java", "package probe; public interface Hook extends org.springframework.beans.factory.InitializingBean { "
                + "default void afterPropertiesSet() { new Target(new Hooked()); } }");
        sources.put("probe/HookBean.java", "package probe; @org.springframework.stereotype.Component public class HookBean implements Hook { }");
        sources.put("probe/Task.java", "package probe; public interface Task extends Runnable { default void run() { new Target(new Tasked()); } }");
        sources.put("probe/MyTask.java", "package probe; public class MyTask implements Task { }");
        // main, an entry point though no bean.
        sources.put("probe/Launcher.java", "package probe; public class Launcher { public static void main(String[] args) { new Target(new Wide()); } }");
        // Nothing makes a DeadMaker or calls it.
        sources.put("probe/DeadMaker.java", "package probe; public class DeadMaker { public Target make() { return new Target(new Slow()); } }");
        scan = compiled(fixture, dir, sources);

        String query = "from method m, m.calls c where m == probe.Target#run() select m, targets(c)";
        assertThat(rows("with domain spring { " + query + " }")).containsExactly(
                "probe.Target#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Hooked#go(), probe.Lam#go(), probe.Slow#go(), probe.Sub#go(), "
                        + "probe.Tasked#go(), probe.Wide#go()]");
        assertThat(rows("with domain spring, ignoreDeadCode { " + query + " }")).containsExactly(
                "probe.Target#run() | [probe.BeanPort#go(), probe.Fast#go(), probe.Hooked#go(), probe.Lam#go(), probe.Sub#go(), probe.Tasked#go(), "
                        + "probe.Wide#go()]");
    }

    /**
     * The {@code ignoreDeadCode} filter applies to creation calls too: a {@code Target} made by reflection
     * ({@code Constructor.newInstance}) in code nothing reaches makes nothing under {@code ignoreDeadCode}, as a
     * {@code new} there does; one a bean's method makes still counts. By default each makes {@code Target}'s port
     * unknown.
     */
    @ParameterizedTest
    @FixtureSource
    void aCreationCallInCodeNoEntryPointReachesCountsOnlyByDefault(Fixture fixture, @TempDir Path dir) throws IOException {
        Map<String, String> sources = new java.util.TreeMap<>();
        sources.put("probe/App.java", "package probe; @org.springframework.boot.autoconfigure.SpringBootApplication public class App { }");
        sources.put("probe/Port.java", "package probe; public interface Port { void go(); }");
        sources.put("probe/Slow.java", "package probe; public class Slow implements Port { public void go() { } }");
        sources.put("probe/BeanPort.java", "package probe; @org.springframework.stereotype.Component public class BeanPort implements Port { public void go() { } }");
        for (String target : List.of("Target", "LiveTarget")) {
            sources.put("probe/" + target + ".java", """
                    package probe;
                    @org.springframework.stereotype.Component
                    public class %s {
                        private final Port port;
                        public %s(Port port) { this.port = port; }
                        public void run() { port.go(); }
                    }
                    """.formatted(target, target));
        }
        // Nothing makes a DeadReflector or calls it; Desk is a bean.
        sources.put("probe/DeadReflector.java", "package probe; public class DeadReflector { public Target make() throws Exception { "
                + "return Target.class.getDeclaredConstructor(Port.class).newInstance(new Slow()); } }");
        sources.put("probe/Desk.java", "package probe; @org.springframework.stereotype.Component public class Desk { public LiveTarget make() "
                + "throws Exception { return LiveTarget.class.getDeclaredConstructor(Port.class).newInstance(new Slow()); } }");
        scan = compiled(fixture, dir, sources);

        String query = "from method m, m.calls c where m.owner.package == \"probe\" and m.name == \"run\" select m, targets(c)";
        List<String> off = rows("with domain spring { " + query + " }");
        assertThat(off).containsExactly("probe.LiveTarget#run() | [probe.BeanPort#go(), probe.Slow#go()] ?",
                "probe.Target#run() | [probe.BeanPort#go(), probe.Slow#go()] ?");
        assertThat(result("with domain spring { " + query + " }").render()).contains("probe.DeadReflector#make() makes a Target with "
                + "Constructor.newInstance");
        assertThat(rows("with domain spring, ignoreDeadCode { " + query + " }")).containsExactly(
                "probe.LiveTarget#run() | [probe.BeanPort#go(), probe.Slow#go()] ?",
                "probe.Target#run() | [probe.BeanPort#go()]");
    }

    private String java(Query<Row1<List<MethodRef>>> query) {
        var rows = query.rows(scan.scan());
        assertThat(rows).hasSize(1);
        return rows.getFirst().value().first().stream().map(CodeTypes::render).toList() + " " + rows.getFirst().truth();
    }

    private Result result(String text) {
        return Queries.run("t", text, scan.scan()).results().getLast();
    }

    private List<String> rows(String text) {
        return result(text).render().lines().filter(line -> !line.startsWith(" ") && !line.startsWith("--") && !line.isBlank()
                && !line.startsWith("from ") && !line.startsWith("where ") && !line.startsWith("select ") && !line.startsWith("with ")
                && !line.startsWith("flow ") && !line.startsWith("diagnostic") && !line.startsWith("}"))
                .map(line -> line.replaceFirst("  \\[UNKNOWN]$", " ?")).toList();
    }

    /** {@code sources} compiled against a generation's main libraries and scanned as an application. */
    private static FixtureScan compiled(Fixture fixture, Path dir, Map<String, String> sources) throws IOException {
        Fixture.SourceSet main = fixture.main();
        Path classes = Files.createDirectories(dir.resolve("classes"));
        String classpath = main.libraries().stream().map(library -> library.path().toString()).collect(Collectors.joining(File.pathSeparator));
        List<String> args = new ArrayList<>(List.of("-d", classes.toString(), "-g", "-parameters", "-proc:none", "-nowarn", "--release",
                Integer.toString(main.release()), "-classpath", classpath));
        for (Map.Entry<String, String> source : sources.entrySet()) {
            Path file = dir.resolve("src").resolve(source.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, source.getValue());
            args.add(file.toString());
        }
        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        int status = ToolProvider.getSystemJavaCompiler().run(null, null, errors, args.toArray(String[]::new));
        assertThat(status).as(errors.toString(StandardCharsets.UTF_8)).isZero();
        Inputs.Builder input = Inputs.builder().application(classes);
        main.libraries().forEach(library -> input.library(library.path()));
        return FixtureScan.of("probe-deadcode-" + fixture.name(), input.librariesComplete(true).build());
    }
}
