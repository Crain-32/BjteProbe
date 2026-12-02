package dev.crain.bjteprobe.spring.flow;

import static dev.crain.bjteprobe.query.dsl.Dsl.from;
import static org.assertj.core.api.Assertions.assertThat;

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
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.spring.beans.Autowiring;
import dev.crain.bjteprobe.spring.beans.Bean;
import dev.crain.bjteprobe.spring.beans.BeanFacts;
import dev.crain.bjteprobe.spring.beans.Injection;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Spring's choice of the bean it injects ({@link Autowiring}), which {@code targets(c)}, {@code m.callers} and
 * {@code flow} read on a bean's own injection points and on a hand-made object's injected argument; and the objects of
 * a bean class made by reflection or the bean factory.
 */
class AutowiringTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /**
     * fixture.qualified, every generation: each call reaches Spring's choice, TRUE, with the @Qualifier read (Dial's as
     * its version makes it). HaulEscort#guard reaches DroneHauler and TruckHauler, never BikeHauler; m.callers of
     * BikeHauler#carry is empty, NightDesk's hand-made one included; QualDock#run reaches BeanDock alone; Auditor,
     * Lookout, Panel, Dial and Junction each reach one candidate, not both. Except Well#draw: UNKNOWN, since the
     * @Qualifier on the class of the @Bean method's object (not its declared type) isn't read.
     */
    @ParameterizedTest
    @FixtureSource
    void springsChoiceOfInjectedBeanDecidesTheCall(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        String dial = fixture.name().equals("boot-2.7") ? "LowGauge" : "HighGauge";
        assertThat(rows("with domain spring { from method m, m.calls c where m.owner.package == \"fixture.qualified\" "
                + "and c.target.owner.package == \"fixture.qualified\" and c.kind != \"NEW\" select m, targets(c) }")).containsExactly(
                "fixture.qualified.Auditor#audit(java.lang.String) | [fixture.qualified.MainLedger#record(java.lang.String)]",
                "fixture.qualified.Dial#show(java.lang.String) | [fixture.qualified." + dial + "#read(java.lang.String)]",
                "fixture.qualified.HaulEscort#guard(java.lang.String) | [fixture.qualified.DroneHauler#carry(java.lang.String), "
                        + "fixture.qualified.TruckHauler#carry(java.lang.String)]",
                "fixture.qualified.Junction#open(java.lang.String) | [fixture.qualified.FastLane#pass(java.lang.String)]",
                "fixture.qualified.Lookout#watch(java.lang.String) | [fixture.qualified.FlareSignal#send(java.lang.String)]",
                "fixture.qualified.Panel#show(java.lang.String) | [fixture.qualified.LowGauge#read(java.lang.String)]",
                "fixture.qualified.QualDock#run(java.lang.String) | [fixture.qualified.BeanDock#moor(java.lang.String)]",
                // not modelled: the qualifier is on the class of the @Bean method's object, not its declared type
                "fixture.qualified.Well#draw(java.lang.String) | [fixture.qualified.QuietPump#pump(java.lang.String)] ?");
        String why = Queries.run("t", "with domain spring { from method m, m.calls c where m == fixture.qualified.Well#draw(..) select targets(c) }",
                scan.scan()).results().getLast().render();
        assertThat(why).contains("because whether bean hush carries @Qualifier(\"quiet\") depends on whether Spring reads its declared type Pump "
                + "or its object's class QuietPump, which isn't read");

        // In Java: HaulEscort#guard reaches the truck and the drone, TRUE, and never BikeHauler.
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Query<Row1<List<MethodRef>>> guard = from(m, c).where(m.subtypeOf(TypeRef.named("fixture.qualified.HaulEscort").method("guard")))
                .select(Proxies.TARGETS.call(c));
        assertThat(guard.document()).isEqualTo(Queries.parse("with domain spring { from method m, m.calls c where m == "
                + "fixture.qualified.HaulEscort#guard(..) select targets(c) }"));
        assertThat(guard.rows(scan.scan())).extracting(row -> row.value().first().stream().map(target -> target.owner().simpleName()).toList()
                + " " + row.truth() + " " + row.ambiguous()).containsExactly("[DroneHauler, TruckHauler] TRUE false");
        Var<CallSite> caller = m.get(CodeTypes.CALLERS).as("c");
        Query<Row1<MethodRef>> bike = Settings.inheritAndOverride().domain("spring").call(() -> from(m, caller)
                .where(m.subtypeOf(TypeRef.named("fixture.qualified.BikeHauler").method("carry"))).select(caller.get(CodeTypes.CALL_METHOD)));
        assertThat(bike.rows(scan.scan())).isEmpty();
        assertThat(rows("with domain spring { flow String source (from method m, m.parameters p where m == fixture.qualified.Auditor#audit(..) "
                + "select p) sink fixture.qualified.BackupLedger#record(..) }")).isEmpty();
    }

    /**
     * candidates(i), in text and Java, every generation: the beans Spring injects at each point (a List: every one; an
     * Optional: the choice; an ObjectProvider: UNKNOWN, saying why), and the version's steps.
     */
    @ParameterizedTest
    @FixtureSource
    void candidatesIsSpringsChoiceAtAnInjectionPoint(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        Var<Injection> i = BeanFacts.INJECTION.as("i");
        Query<Row1<List<Bean>>> query = from(i).where(i.get(Injection.BEAN).get(Bean.NAME).eq("registry")).select(Autowiring.CANDIDATES.call(i));
        String text = "with domain spring { from injection i where i.bean.name == \"registry\" select candidates(i) }";
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(query.evaluate(scan.scan()).render()).isEqualTo(Queries.run("t", text, scan.scan()).results().getLast().render());
        assertThat(query.rows(scan.scan())).extracting(row -> row.value().first().stream().map(Bean::name).toList() + " " + row.truth())
                .containsExactly("[backupLedger, mainLedger] TRUE", "[mainLedger] TRUE", "[highGauge, lowGauge] UNKNOWN");
        assertThat(rows("with domain spring { from injection i where i.bean.name == \"dial\" select candidates(i) }"))
                .containsExactly(fixture.name().equals("boot-2.7") ? "[lowGauge]" : "[highGauge]");
        assertThat(rows("with domain spring { from autowireRule r select r.step }")).containsExactly(fixture.name().equals("boot-2.7")
                // 5.3's tie rule (PRIORITY_FIRST_TIE), and how candidates are found and unwrapped, by version.
                ? new String[] {"PRIMARY", "PRIORITY_FIRST_TIE", "DEPENDENCY_NAME", "STRICT_GENERICS_FIRST", "RESOURCE_BY_NAME", "MULTIPLE_ARRAY",
                        "MULTIPLE_STRING_MAP", "MULTIPLE_COLLECTION_INTERFACES"}
                : new String[] {"NOT_DEFAULT_ONLY_QUALIFIED", "METHOD_QUALIFIERS_IF_UNQUALIFIED", "NAME_SHORTCUT", "PRIMARY", "NON_FALLBACK", "DEPENDENCY_NAME", "QUALIFIER_NAME", "PRIORITY",
                        "DEFAULT_CANDIDATE", "STRICT_GENERICS_FIRST", "RESOURCE_BY_NAME", "MULTIPLE_ARRAY", "MULTIPLE_STRING_MAP",
                        // 6.1's optional method with a @Nullable parameter.
                        "NULLABLE_ARGUMENT_KEEPS_CALL", "MULTIPLE_STANDARD_COLLECTIONS", "MULTIPLE_FALLBACK"});
    }

    /**
     * fixture.reflective, every generation: each worker's call on its Tool is UNKNOWN, the reason naming the call. Its
     * bean is Hammer, but Workshop also makes each worker with a Wrench, or with what Spring injects then, where the NEW
     * index doesn't look, so [Hammer#use] alone would be a wrong TRUE.
     */
    @ParameterizedTest
    @FixtureSource
    void anObjectMadeByReflectionOrTheBeanFactoryIsUnknown(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        String both = " | [fixture.reflective.Hammer#use(java.lang.String), fixture.reflective.Wrench#use(java.lang.String)] ?";
        assertThat(rows("with domain spring { from method m, m.calls c where m.owner.package == \"fixture.reflective\" and c.target.name == \"use\" "
                + "select m, targets(c) }")).containsExactly("fixture.reflective.ArgsWorker#work(java.lang.String)" + both,
                "fixture.reflective.CreatedWorker#work(java.lang.String)" + both, "fixture.reflective.ProvidedWorker#work(java.lang.String)" + both,
                "fixture.reflective.ReflectWorker#work(java.lang.String)" + both, "fixture.reflective.UtilWorker#work(java.lang.String)" + both);
        String why = Queries.run("t", "with domain spring { from method m, m.calls c where m.owner.package == \"fixture.reflective\" and "
                + "c.target.name == \"use\" select targets(c) }", scan.scan()).results().getLast().render();
        assertThat(why).contains(
                "because fixture.reflective.Workshop#reflect() makes a ReflectWorker with Constructor.newInstance, whose constructor arguments aren't read",
                "because fixture.reflective.Workshop#create() makes a CreatedWorker with AutowireCapableBeanFactory.createBean",
                "because fixture.reflective.Workshop#withArgs() makes a ArgsWorker with BeanFactory.getBean, given explicit constructor arguments",
                "because fixture.reflective.Workshop#provided() makes a ProvidedWorker with ObjectProvider.getObject, given explicit constructor arguments",
                "because fixture.reflective.Workshop#util() makes a UtilWorker with BeanUtils.instantiateClass");
        assertThat(rows("with domain spring { flow String source (from method m, m.parameters p where m == fixture.reflective.ReflectWorker#work(..) "
                + "select p) sink fixture.reflective.Wrench#use(..) }")).hasSize(1).allMatch(row -> row.endsWith("?"));
    }

    /**
     * The rest, on a probe compiled against boot-4.2 (Framework 7.1): a decorator, a @Primary under a profile, two
     * @Primary candidates, @Fallback, @Qualifier on a @Fallback bean's name and autowireCandidate = false, each read as
     * Spring reads it rather than as every candidate of the type.
     */
    @Test
    void theRestOfSpringsChoiceOnAProbe(@TempDir Path dir) throws IOException {
        Map<String, String> sources = new TreeMap<>();
        String imports = """
                import org.springframework.beans.factory.annotation.Qualifier;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.context.annotation.Fallback;
                import org.springframework.context.annotation.Primary;
                import org.springframework.context.annotation.Profile;
                import org.springframework.stereotype.Component;
                """;
        sources.put("probe/Port.java", "package probe; public interface Port { void go(); }");
        for (String name : List.of("A", "B", "C")) {
            sources.put("probe/" + name + "Port.java", "package probe; public class " + name + "Port implements Port { public void go() { } }");
        }
        sources.put("probe/Ports.java", "package probe;\n" + imports + """
                @Configuration
                public class Ports {
                    // @Fallback: the other is injected (6.2 on).
                    @Bean @Fallback public APort fallen() { return new APort(); }
                    @Bean public BPort regular() { return new BPort(); }
                    // autowireCandidate = false: never injected by type.
                    @Bean(autowireCandidate = false) public CPort hidden() { return new CPort(); }
                }
                """);
        sources.put("probe/Users.java", "package probe;\n" + imports + """
                @Component
                public class Users {
                    private final Port port;
                    private final Port named;
                    public Users(Port port, @Qualifier("fallen") Port named) { this.port = port; this.named = named; }
                    public void run() { port.go(); }
                    public void alias() { named.go(); }
                }
                """);
        // A decorator: Spring doesn't inject a bean into itself while another fits.
        sources.put("probe/Lamp.java", "package probe; public interface Lamp { void shine(); }");
        sources.put("probe/BulbLamp.java", "package probe;\n" + imports
                + "@Component public class BulbLamp implements Lamp { public void shine() { } }");
        sources.put("probe/DimLamp.java", "package probe;\n" + imports + """
                @Primary @Component
                public class DimLamp implements Lamp {
                    private final Lamp inner;
                    public DimLamp(Lamp inner) { this.inner = inner; }
                    public void shine() { inner.shine(); }
                }
                """);
        // Two @Primary candidates: Spring fails to start; UNKNOWN, saying so.
        sources.put("probe/Horn.java", "package probe; public interface Horn { void blow(); }");
        sources.put("probe/LoudHorn.java", "package probe;\n" + imports + "@Primary @Component public class LoudHorn implements Horn { public void blow() { } }");
        sources.put("probe/SoftHorn.java", "package probe;\n" + imports + "@Primary @Component public class SoftHorn implements Horn { public void blow() { } }");
        sources.put("probe/Ship.java", "package probe;\n" + imports + """
                @Component
                public class Ship {
                    private final Horn horn;
                    public Ship(Horn horn) { this.horn = horn; }
                    public void sail() { horn.blow(); }
                }
                """);
        // A @Primary bean under a profile: the other where it is off, it where it is on: a branch, TRUE [AMBIGUOUS].
        sources.put("probe/Bell.java", "package probe; public interface Bell { void ring(); }");
        sources.put("probe/ChurchBell.java", "package probe;\n" + imports + "@Component public class ChurchBell implements Bell { public void ring() { } }");
        sources.put("probe/DoorBell.java", "package probe;\n" + imports
                + "@Primary @Profile(\"door\") @Component public class DoorBell implements Bell { public void ring() { } }");
        sources.put("probe/House.java", "package probe;\n" + imports + """
                @Component
                public class House {
                    private final Bell bell;
                    public House(Bell bell) { this.bell = bell; }
                    public void visit() { bell.ring(); }
                }
                """);
        sources.put("probe/ProbeApplication.java", """
                package probe;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                @SpringBootApplication
                public class ProbeApplication { }
                """);
        scan = ProxiesTest.compiled(Fixtures.named("boot-4.2"), dir, sources, "");
        assertThat(rows("with domain spring { from method m, m.calls c where m.owner.package == \"probe\" and c.target.owner.package == \"probe\" "
                + "and c.kind != \"NEW\" select m, targets(c) }")).containsExactly(
                // a decorator: not injected into itself
                "probe.DimLamp#shine() | [probe.BulbLamp#shine()]",
                // DoorBell is @Primary under @Profile("door"): ChurchBell without it, DoorBell with it
                "probe.House#visit() | [probe.ChurchBell#ring(), probe.DoorBell#ring()]",
                // two @Primary Horns: Spring fails to start
                "probe.Ship#sail() | [probe.LoudHorn#blow(), probe.SoftHorn#blow()] ?",
                // the @Fallback one loses; hidden is autowireCandidate = false
                "probe.Users#run() | [probe.BPort#go()]",
                // @Qualifier("fallen") matches the @Fallback bean by its name
                "probe.Users#alias() | [probe.APort#go()]");
        Result result = Queries.run("t", "with domain spring { from method m, m.calls c where m.owner.package == \"probe\" "
                + "and c.target.owner.package == \"probe\" and c.kind != \"NEW\" select m, targets(c) }", scan.scan()).results().getLast();
        assertThat(result.render()).contains("because the bean dimLamp itself isn't injected into parameter 0 of probe.DimLamp#new(probe.Lamp) (a self reference)",
                "more than one @Primary bean (loudHorn, softHorn) could be injected into parameter 0 of probe.Ship#new(probe.Horn)",
                "the only one among fallen, regular that isn't @Fallback",
                "bean hidden is @Bean(autowireCandidate = false), never injected by type",
                "[probe.ChurchBell#ring(), probe.DoorBell#ring()]  [AMBIGUOUS]");
        assertThat(rows("with domain spring { from method m, m.calls c where m == probe.House#visit(..) select targets(c) assuming profiles(\"door\") }"))
                .containsExactly("[probe.DoorBell#ring()]");
    }

    /**
     * Class.newInstance() of a class the dataflow doesn't follow to a literal may make any class: every bean field is then
     * UNKNOWN, saying so, rather than [BeanKit#fit], TRUE.
     */
    @Test
    void aCreationOfAClassNotFollowedMakesEveryBeanFieldUnknown(@TempDir Path dir) throws IOException {
        Map<String, String> sources = new TreeMap<>();
        String imports = "import org.springframework.stereotype.Component;\n";
        sources.put("probe/Kit.java", "package probe; public interface Kit { void fit(); }");
        sources.put("probe/BeanKit.java", "package probe;\n" + imports + "@Component public class BeanKit implements Kit { public void fit() { } }");
        sources.put("probe/LooseKit.java", "package probe; public class LooseKit implements Kit { public void fit() { } }");
        sources.put("probe/Fitter.java", "package probe;\n" + imports + """
                @Component
                public class Fitter {
                    private final Kit kit;
                    public Fitter(Kit kit) { this.kit = kit; }
                    public void fit() { kit.fit(); }
                }
                """);
        sources.put("probe/Maker.java", """
                package probe;
                public class Maker {
                    @SuppressWarnings("deprecation")
                    public Object any(Class<?> type) throws Exception { return type.newInstance(); }
                }
                """);
        sources.put("probe/ProbeApplication.java", """
                package probe;
                import org.springframework.boot.autoconfigure.SpringBootApplication;
                @SpringBootApplication
                public class ProbeApplication { }
                """);
        scan = ProxiesTest.compiled(Fixtures.named("boot-4.2"), dir, sources, "");
        assertThat(rows("with domain spring { from method m, m.calls c where m == probe.Fitter#fit(..) select targets(c) }"))
                .containsExactly("[probe.BeanKit#fit(), probe.LooseKit#fit()] ?");
        assertThat(Queries.run("t", "with domain spring { from method m, m.calls c where m == probe.Fitter#fit(..) select targets(c) }", scan.scan())
                .results().getLast().render()).contains("because probe.Maker#any(java.lang.Class) makes an object of a class the analysis doesn't "
                        + "follow (it may be a Fitter) with Class.newInstance, whose constructor arguments aren't read, so how it sets Fitter.kit isn't known");
    }

    /**
     * Subtler shapes of Spring's choice, on probes compiled against boot-4.2 (Framework 7.1) and, for the method's
     * qualifiers, boot-2.7 (5.3), each checked against real Spring.
     * <ol>
     *   <li>{@code @Priority} on a {@code @Bean} bean's object class but not its declared type: Spring reads the declared type
     *       until the bean is made, so UNKNOWN (not [QuietPump], TRUE);</li>
     *   <li>a setter's own {@code @Qualifier("a2")} and its parameter's {@code @Qualifier("b2")}: 6.2 on reads the
     *       parameter's alone, so the {@code @Primary} XPin (not [YPin]); 5.3 requires both: [YPin];</li>
     *   <li>a custom qualifier whose {@code value} is an {@code @AliasFor} of its meta-{@code @Qualifier}'s: Spring reads
     *       the meta-annotation raw, with no value, so only the bean named xd (not the @Primary BigDrum);</li>
     *   <li>a static {@code @Primary @Bean} method of the class it is injected into isn't a self reference (not LoudHorn);</li>
     *   <li>{@code getBean(Worker.class, args)} makes a ToolWorker, a Worker bean (not [Hammer], TRUE);</li>
     *   <li>{@code getBean("named", args)} makes the bean named so (not [Hammer], TRUE);</li>
     *   <li>a {@code List<Lamp>} never holds the bean it is injected into (not [bulbLamp, dimLamp]).</li>
     * </ol>
     */
    @Test
    void priorityQualifierAndGetBeanShapesFollowSpring(@TempDir Path dir) throws IOException {
        scan = ProxiesTest.compiled(Fixtures.named("boot-4.2"), dir.resolve("seven"), probeSources("jakarta"), "");
        String calls = "with domain spring { from method m, m.calls c where m.owner.package == \"probe\" and c.target.owner.package == \"probe\" "
                + "and c.kind != \"NEW\" select m, targets(c) }";
        assertThat(rows(calls)).containsExactly(
                "probe.Band#play() | [probe.XDrum#hit()]",
                "probe.Desk2#run() | [probe.XPin#go()]",
                "probe.NamedWorker#work() | [probe.Hammer#use(), probe.Wrench#use()] ?",
                "probe.Ship#sail() | [probe.SoftHorn#blow()]",
                "probe.ToolWorker#work() | [probe.Hammer#use(), probe.Wrench#use()] ?",
                "probe.Well#draw() | [probe.LoudPump#go(), probe.QuietPump#go()] ?");
        String why = Queries.run("t", calls, scan.scan()).results().getLast().render();
        assertThat(why).contains("bean quiet's @Priority is read on its declared type Pump until the bean is made, then on its object's class QuietPump",
                "probe.Shop#byInterface() makes a Worker with BeanFactory.getBean", "probe.Shop#byName() makes a NamedWorker with BeanFactory.getBean");
        assertThat(rows("with domain spring { from injection i where i.bean.name == \"dimLamp\" select candidates(i) }"))
                .containsExactly("[bulbLamp]");
        scan.close();
        Map<String, String> old = probeSources("javax");
        old.remove("probe/Kind.java");
        old.remove("probe/Band.java");
        scan = ProxiesTest.compiled(Fixtures.named("boot-2.7"), dir.resolve("old"), old, "");
        assertThat(rows("with domain spring { from method m, m.calls c where m == probe.Desk2#run(..) select targets(c) }"))
                .containsExactly("[probe.YPin#go()]");
    }

    private static Map<String, String> probeSources(String annotationPackage) {
        Map<String, String> s = new TreeMap<>();
        String imports = """
                import java.util.List;
                import org.springframework.beans.factory.annotation.Autowired;
                import org.springframework.beans.factory.annotation.Qualifier;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.context.annotation.Primary;
                import org.springframework.stereotype.Component;
                """;
        Map<String, String> bodies = new TreeMap<>();
        bodies.put("ProbeApplication", "@org.springframework.boot.autoconfigure.SpringBootApplication public class ProbeApplication { }");
        bodies.put("Pump", "public interface Pump { void go(); }");
        bodies.put("QuietPump", "@" + annotationPackage + ".annotation.Priority(1) public class QuietPump implements Pump { public void go() { } }");
        bodies.put("LoudPump", "@" + annotationPackage + ".annotation.Priority(5) @Component public class LoudPump implements Pump { public void go() { } }");
        bodies.put("PumpConfig", "@Configuration public class PumpConfig { @Bean public Pump quiet() { return new QuietPump(); } }");
        bodies.put("Well", "@Component public class Well { private final Pump p; public Well(Pump p) { this.p = p; } public void draw() { p.go(); } }");
        bodies.put("Pin", "public interface Pin { void go(); }");
        bodies.put("XPin", "@Primary @Component(\"xpin\") @Qualifier(\"b2\") public class XPin implements Pin { public void go() { } }");
        bodies.put("YPin", "@Component(\"b2\") @Qualifier(\"a2\") public class YPin implements Pin { public void go() { } }");
        bodies.put("Desk2", "@Component public class Desk2 { private Pin pin; @Autowired @Qualifier(\"a2\") public void setPin(@Qualifier(\"b2\") Pin p) "
                + "{ this.pin = p; } public void run() { pin.go(); } }");
        bodies.put("Kind", "import java.lang.annotation.*; import org.springframework.core.annotation.AliasFor; "
                + "@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.TYPE, ElementType.METHOD}) @Retention(RetentionPolicy.RUNTIME) @Qualifier "
                + "public @interface Kind { @AliasFor(annotation = Qualifier.class) String value() default \"\"; }");
        bodies.put("Drum", "public interface Drum { void hit(); }");
        bodies.put("BigDrum", "@Primary @Component(\"bigDrum\") @Qualifier(\"xd\") public class BigDrum implements Drum { public void hit() { } }");
        bodies.put("XDrum", "@Component(\"xd\") public class XDrum implements Drum { public void hit() { } }");
        bodies.put("Band", "@Component public class Band { @Autowired @Kind(\"xd\") private Drum drum; public void play() { drum.hit(); } }");
        bodies.put("Horn", "public interface Horn { void blow(); }");
        bodies.put("LoudHorn", "@Component public class LoudHorn implements Horn { public void blow() { } }");
        bodies.put("SoftHorn", "public class SoftHorn implements Horn { public void blow() { } }");
        bodies.put("Ship", "@Configuration public class Ship { @Autowired private Horn horn; @Bean @Primary public static Horn softHorn() "
                + "{ return new SoftHorn(); } public void sail() { horn.blow(); } }");
        bodies.put("Tool", "public interface Tool { void use(); }");
        bodies.put("Hammer", "@Component public class Hammer implements Tool { public void use() { } }");
        bodies.put("Wrench", "public class Wrench implements Tool { public void use() { } }");
        bodies.put("Worker", "public interface Worker { void work(); }");
        bodies.put("ToolWorker", "@Component @org.springframework.context.annotation.Scope(\"prototype\") public class ToolWorker implements Worker { "
                + "private final Tool tool; public ToolWorker(Tool tool) { this.tool = tool; } public void work() { tool.use(); } }");
        bodies.put("NamedWorker", "@Component(\"named\") @org.springframework.context.annotation.Scope(\"prototype\") public class NamedWorker { "
                + "private final Tool tool; public NamedWorker(Tool tool) { this.tool = tool; } public void work() { tool.use(); } }");
        bodies.put("Shop", "@Component public class Shop { private final org.springframework.beans.factory.BeanFactory bf; "
                + "public Shop(org.springframework.beans.factory.BeanFactory bf) { this.bf = bf; } "
                + "public Object byInterface() { return bf.getBean(Worker.class, new Wrench()); } "
                + "public Object byName() { return bf.getBean(\"named\", new Wrench()); } }");
        bodies.put("Lamp", "public interface Lamp { void shine(); }");
        bodies.put("BulbLamp", "@Component public class BulbLamp implements Lamp { public void shine() { } }");
        bodies.put("DimLamp", "@Component public class DimLamp implements Lamp { private final List<Lamp> all; public DimLamp(List<Lamp> all) "
                + "{ this.all = all; } public void shine() { } }");
        bodies.forEach((name, body) -> s.put("probe/" + name + ".java", "package probe;\n" + imports + body));
        return s;
    }

    private List<String> rows(String text) {
        Result result = Queries.run("t", text, scan.scan()).results().getLast();
        return result.render().lines().filter(line -> !line.startsWith(" ") && !line.startsWith("--") && !line.isBlank()
                && !line.startsWith("from ") && !line.startsWith("where ") && !line.startsWith("select ") && !line.startsWith("assuming ")
                && !line.startsWith("flow ") && !line.startsWith("source ") && !line.startsWith("sink ") && !line.startsWith("exists")
                && !line.startsWith("diagnostic")).map(line -> line.replaceFirst("  assuming .*$", "").replaceFirst("  \\[AMBIGUOUS]$", "")
                .replaceFirst("  \\[UNKNOWN]$", " ?")).toList();
    }
}
