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
 * Spring's choice of injected bean, read in Spring's two passes (a strict generic match, then its fallback), in five
 * shapes: raw generics, ties, {@code @Resource} by name, collections Spring injects as null, and wildcard generics
 * ({@code fixture.beanrules}, every generation, each checked against that generation's real Spring).
 */
class BeanRulesTest {
    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /**
     * {@code candidates(i)} at each of the fixture's points: RawUser.box isn't the @Primary raw bean rawRawBox, which
     * Spring matches only in its fallback pass; TieUser has no single choice on 2.7 (Spring 5.3 fails to start); RsUser's
     * rsBeta and named, and its setter setRsBeta, follow @Resource's by-name rule, not @Autowired's; CoUser's iterable and
     * byNumber, and sorted on 2.7, get nothing (Spring injects null); WildUser.bin is wildIntBin alone, the one bean whose
     * type arguments fit the wildcard's bound.
     */
    @ParameterizedTest
    @FixtureSource
    void candidatesFollowEachVersionsRules(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        boolean old = fixture.name().equals("boot-2.7");
        assertThat(rows("with domain spring { from injection i where i.bean.class.package == \"fixture.beanrules\" "
                + "select i.bean.name, i.member, i.index, candidates(i) }")).containsExactlyInAnyOrder(
                "\"coUser\" | \"byNumber\" | -1 | []",
                "\"coUser\" | \"iterable\" | -1 | []",
                "\"coUser\" | \"list\" | -1 | [coApple, coBanana]",
                "\"coUser\" | \"sorted\" | -1 | " + (old ? "[]" : "[coApple, coBanana]"),
                "\"emUser\" | \"ghost\" | -1 | []",
                "\"emUser\" | \"port\" | -1 | []",
                "\"rawUser\" | \"box\" | -1 | [rawAppleBox]",
                "\"rawUser\" | \"pearBox\" | -1 | [rawRawBox]",
                "\"rsUser\" | \"named\" | -1 | [rsBeta]",
                "\"rsUser\" | \"other\" | -1 | [rsAlpha]",
                "\"rsUser\" | \"rsBeta\" | -1 | [rsBeta]",
                "\"rsUser\" | \"setRsBeta\" | 0 | [rsBeta]",
                "\"tieUser\" | \"<init>\" | 0 | " + (old ? "[tieA, tieB, tieC] ?" : "[tieC]"),
                "\"wildUser\" | \"bin\" | -1 | [wildIntBin]");
        String why = render("with domain spring { from injection i where i.bean.class.package == \"fixture.beanrules\" select i.member, candidates(i) }");
        assertThat(why).contains("bean rawRawBox is a raw fixture.beanrules.RawBox, which Spring matches only in its fallback pass, and its strict "
                        + "pass finds rawAppleBox",
                "no bean is a fixture.beanrules.RawBox<fixture.beanrules.RawPear> by its type arguments, so Spring's fallback pass takes rawRawBox",
                "bean wildStrBin isn't a fixture.beanrules.WildBin<? extends java.lang.Number>: its type arguments differ",
                "Spring injects rsBeta into RsUser.rsBeta by name: @Resource looks its name, rsBeta, up as a bean name first",
                "no bean is named other, so Spring injects RsUser.other by type (@Resource's fallback)",
                "Spring doesn't unwrap CoUser.iterable's type java.lang.Iterable<fixture.beanrules.CoFruit>",
                "Spring doesn't unwrap CoUser.byNumber's type java.util.Map<java.lang.Integer, fixture.beanrules.CoFruit>");
        if (old) {
            assertThat(why).contains("Spring 5.3 fails to start on equal priorities: tieA and tieB share @Priority(5)");
        }

        // The same in Java, for one point.
        Var<Injection> i = BeanFacts.INJECTION.as("i");
        Query<Row1<List<Bean>>> query = from(i).where(i.get(Injection.BEAN).get(Bean.NAME).eq("rawUser").and(i.get(Injection.MEMBER).eq("box")))
                .select(Autowiring.CANDIDATES.call(i));
        String text = "with domain spring { from injection i where i.bean.name == \"rawUser\" and i.member == \"box\" select candidates(i) }";
        assertThat(query.document()).isEqualTo(Queries.parse(text));
        assertThat(query.rows(scan.scan())).extracting(row -> row.value().first().stream().map(Bean::name).toList() + " " + row.truth())
                .containsExactly("[rawAppleBox] TRUE");
    }

    /**
     * {@code targets(c)} through the same points: each call reaches the bean Spring injects, the @Resource setter
     * included; EmUser#go and EmUser#boo, where Spring injects nothing, reach nothing rather than the class hierarchy's
     * list.
     */
    @ParameterizedTest
    @FixtureSource
    void targetsFollowEachVersionsRules(Fixture fixture) {
        scan = FixtureScan.of(fixture, true);
        boolean old = fixture.name().equals("boot-2.7");
        String text = "with domain spring { from method m, m.calls c where m.owner.package == \"fixture.beanrules\" "
                + "and c.target.owner.package == \"fixture.beanrules\" and c.kind != \"NEW\" select m, targets(c) }";
        String p = "fixture.beanrules.";
        String s = "(java.lang.String)";
        assertThat(rows(text)).containsExactlyInAnyOrder(
                p + "EmUser#boo" + s + " | [] ?",
                p + "EmUser#go" + s + " | [] ?",
                p + "RawUser#open" + s + " | [" + p + "RawAppleBox#open" + s + "]",
                p + "RawUser#openPear" + s + " | [" + p + "RawRawBox#open" + s + "]",
                p + "RsUser#open" + s + " | [" + p + "RsBeta#open" + s + "]",
                p + "RsUser#openNamed" + s + " | [" + p + "RsBeta#open" + s + "]",
                p + "RsUser#openOther" + s + " | [" + p + "RsAlpha#open" + s + "]",
                p + "RsUser#openSetter" + s + " | [" + p + "RsBeta#open" + s + "]",
                p + "TieUser#go" + s + " | " + (old ? "[" + p + "TieA#go" + s + ", " + p + "TieB#go" + s + ", " + p + "TieC#go" + s + "] ?"
                        : "[" + p + "TieC#go" + s + "]"),
                p + "WildUser#dump" + s + " | [" + p + "WildIntBin#dump" + s + "]");
        assertThat(render(text)).contains("Spring injects nothing into EmUser.port: it is qualified @Qualifier(\"emNone\"): no bean matches; "
                        + "the field stays null, so the call runs nothing, unless a bean the scan doesn't read (a library's) fits",
                "Spring injects nothing into EmUser.ghost: no application bean is a fixture.beanrules.EmGhost");

        // The same in Java: EmUser#go reaches nothing, UNKNOWN.
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Query<Row1<List<MethodRef>>> go = from(m, c).where(m.subtypeOf(TypeRef.named("fixture.beanrules.EmUser").method("go")))
                .select(Proxies.TARGETS.call(c));
        assertThat(go.document()).isEqualTo(Queries.parse("with domain spring { from method m, m.calls c where m == fixture.beanrules.EmUser#go(..) "
                + "select targets(c) }"));
        assertThat(go.rows(scan.scan())).extracting(row -> row.value().first() + " " + row.truth()).containsExactly("[] UNKNOWN");
    }

    /**
     * What isn't modelled is UNKNOWN, saying why, and the rules' edges, on a probe compiled against boot-4.2 (Framework 7.1)
     * and boot-2.7 (5.3): @Resource's lookup and type aren't read, so not answered by @Autowired's rules; an explicit name
     * no bean has, or a bean not of the type, makes Spring fail to start; @Resource Object apple is the bean named apple,
     * not every bean; a @Value point is injected a value, not a bean. A Deque, [apple, pear], UNKNOWN on both (5.3 unwraps
     * every Collection interface, 6.1 on its fallback, but Spring then converts to a Deque, which fails); a SortedMap with a bean of that type, [shelf] (6.1 on: Spring's
     * direct match comes before its fallback).
     */
    @Test
    void whatIsntModelledIsUnknown(@TempDir Path dir) throws IOException {
        scan = ProxiesTest.compiled(Fixtures.named("boot-4.2"), dir.resolve("new"), probe("jakarta"), "");
        assertThat(rows("with domain spring { from injection i where i.bean.name == \"user\" select i.member, candidates(i) }")).containsExactlyInAnyOrder(
                "\"apple\" | [apple]",
                "\"deque\" | [apple, pear] ?",
                "\"gate\" | [alpha]",
                "\"jndi\" | [] ?",
                "\"missing\" | [] ?",
                "\"prop\" | [] ?",
                "\"sorted\" | [shelf]",
                "\"typed\" | [] ?",
                "\"wrongType\" | [] ?");
        String why = render("with domain spring { from injection i where i.bean.name == \"user\" select i.member, candidates(i) }");
        assertThat(why).contains("@Resource(lookup = \"java:comp/env/gate\") is looked up in JNDI",
                "no application bean is named nobody: Spring fails to start unless a bean the scan doesn't read has that name",
                "@Resource(type = probe.Beta.class) names the type to look up, which isn't read",
                "the bean named fruitShelf isn't a probe.Gate: Spring fails to start",
                "is injected with @Value(\"${probe.prop:hi}\"): Spring injects the value of its expression, not a bean");
        scan.close();
        scan = ProxiesTest.compiled(Fixtures.named("boot-2.7"), dir.resolve("old"), probe("javax"), "");
        assertThat(rows("with domain spring { from injection i where i.bean.name == \"user\" and (i.member == \"deque\" or i.member == \"sorted\" "
                + "or i.member == \"gate\") select i.member, candidates(i) }")).containsExactlyInAnyOrder(
                "\"deque\" | [apple, pear] ?",
                "\"gate\" | [alpha]",
                "\"sorted\" | [shelf]");
    }

    /**
     * Further edge shapes, each checked in real Spring 5.3.31 and 7.1.0: a @Bean method's bounded type variable, not read
     * as unbounded (Spring fails to start); a Deque, not simply unwrapped (Spring can't convert to it); 6.2's name
     * shortcut (Spring injects the bean named fruits); a qualified List with no qualified element (Spring injects the
     * qualified List bean); static fields (Spring fails to start, or leaves the field alone); a SortedSet bean that isn't a
     * candidate, which doesn't block 6.1's fallback (Spring collects).
     */
    @Test
    void boundedGenericsDequesNamedCollectionsAndStaticFieldsFollowSpring(@TempDir Path dir) throws IOException {
        scan = ProxiesTest.compiled(Fixtures.named("boot-4.2"), dir.resolve("new"), edgeShapes("jakarta"), "");
        String query = "with domain spring { from injection i where i.bean.class.package == \"probe\" select i.bean.name, i.member, candidates(i) }";
        assertThat(rows(query)).containsExactlyInAnyOrder(
                "\"gvUser\" | \"box\" | [gvAppleBox, gvBounded] ?",
                "\"dqUser\" | \"fruits\" | [dqApple] ?",
                "\"lsUser\" | \"fruits\" | [fruits]",
                "\"lsUser\" | \"fruitMap\" | [fruitMap]",
                "\"lsUser\" | \"fruitArray\" | [fruitArray] ?",
                "\"lqUser\" | \"chosen\" | [specials]",
                "\"rsUser\" | \"rsOne\" | [] ?",
                "\"asUser\" | \"port\" | [] ?",
                "\"sgUser\" | \"fruits\" | [sgApple]");
        assertThat(render(query)).contains("is a static field: @Resource isn't supported there, so Spring fails to start",
                "is a static field, which Spring doesn't inject", "then converts them to a java.util.Deque",
                "Spring injects fruits itself into LsUser.fruits: it is named fruits");
        scan.close();
        scan = ProxiesTest.compiled(Fixtures.named("boot-2.7"), dir.resolve("old"), edgeShapes("javax"), "");
        assertThat(rows("with domain spring { from injection i where i.bean.name == \"lsUser\" or i.bean.name == \"lqUser\" "
                + "select i.bean.name, i.member, candidates(i) }")).containsExactlyInAnyOrder(
                "\"lsUser\" | \"fruits\" | [lsApple]",
                "\"lsUser\" | \"fruitMap\" | [lsApple]",
                "\"lsUser\" | \"fruitArray\" | [lsApple]",
                "\"lqUser\" | \"chosen\" | [specials]");
    }

    private static Map<String, String> edgeShapes(String annotationPackage) {
        String imports = """
                package probe;
                import java.util.*;
                import org.springframework.beans.factory.annotation.Autowired;
                import org.springframework.beans.factory.annotation.Qualifier;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.stereotype.Component;
                """ + "import " + annotationPackage + ".annotation.Resource;\n";
        Map<String, String> s = new TreeMap<>();
        s.put("probe/ProbeApplication.java", imports + "@org.springframework.boot.autoconfigure.SpringBootApplication public class ProbeApplication { }");
        s.put("probe/All.java", imports + """
                class GvApple { }
                interface GvBox<T> { void open(); }
                @Component class GvAppleBox implements GvBox<GvApple> { public void open() { } }
                class GvAnyBox<T> implements GvBox<T> { public void open() { } }
                @Configuration(proxyBeanMethods = false) class GvConfig { @Bean <T extends GvApple> GvBox<T> gvBounded() { return new GvAnyBox<>(); } }
                @Component class GvUser { @Autowired GvBox<GvApple> box; void use() { box.open(); } }
                interface DqFruit { void eat(); }
                @Component class DqApple implements DqFruit { public void eat() { } }
                @Component class DqUser { @Autowired(required = false) Deque<DqFruit> fruits; }
                interface LsFruit { void eat(); }
                @Component class LsApple implements LsFruit { public void eat() { } }
                class LsPear implements LsFruit { public void eat() { } }
                @Configuration(proxyBeanMethods = false) class LsConfig {
                    @Bean List<LsFruit> fruits() { return List.of(new LsPear()); }
                    @Bean Map<String, LsFruit> fruitMap() { return Map.of("p", new LsPear()); }
                    @Bean LsFruit[] fruitArray() { return new LsFruit[] { new LsPear() }; }
                }
                @Component class LsUser { @Autowired List<LsFruit> fruits; @Autowired Map<String, LsFruit> fruitMap; @Autowired LsFruit[] fruitArray; }
                interface LqFruit { void eat(); }
                @Component class LqApple implements LqFruit { public void eat() { } }
                class LqPear implements LqFruit { public void eat() { } }
                @Configuration(proxyBeanMethods = false) class LqConfig { @Bean @Qualifier("special") List<LqFruit> specials() { return List.of(new LqPear()); } }
                @Component class LqUser { @Autowired @Qualifier("special") List<LqFruit> chosen; }
                interface RsPort { void go(); }
                @Component("rsOne") class RsOne implements RsPort { public void go() { } }
                @Component class RsUser { @Resource static RsPort rsOne; }
                interface AsPort { void go(); }
                @Component("asOne") class AsOne implements AsPort { public void go() { } }
                @Component class AsUser { @Autowired static AsPort port; }
                interface SgFruit extends Comparable<SgFruit> { void eat(); default int compareTo(SgFruit o) { return 0; } }
                @Component class SgApple implements SgFruit { public void eat() { } }
                @Configuration(proxyBeanMethods = false) class SgConfig { @Bean SortedSet<String> sgNames() { return new TreeSet<>(); } }
                @Component class SgUser { @Autowired(required = false) SortedSet<SgFruit> fruits; }
                """);
        return s;
    }

    private static Map<String, String> probe(String annotationPackage) {
        Map<String, String> s = new TreeMap<>();
        String imports = """
                import java.util.*;
                import org.springframework.beans.factory.annotation.Autowired;
                import org.springframework.beans.factory.annotation.Value;
                import org.springframework.context.annotation.Bean;
                import org.springframework.context.annotation.Configuration;
                import org.springframework.context.annotation.Primary;
                import org.springframework.stereotype.Component;
                """ + "import " + annotationPackage + ".annotation.Resource;\n";
        Map<String, String> bodies = new TreeMap<>();
        bodies.put("ProbeApplication", "@org.springframework.boot.autoconfigure.SpringBootApplication public class ProbeApplication { }");
        bodies.put("Gate", "public interface Gate { void open(); }");
        bodies.put("Alpha", "@Primary @Component(\"alpha\") public class Alpha implements Gate { public void open() { } }");
        bodies.put("Beta", "@Component(\"beta\") public class Beta implements Gate { public void open() { } }");
        bodies.put("Fruit", "public interface Fruit { }");
        bodies.put("Apple", "@Component(\"apple\") public class Apple implements Fruit { }");
        bodies.put("Pear", "@Component(\"pear\") public class Pear implements Fruit { }");
        bodies.put("Shelf", "public class Shelf extends TreeMap<String, Fruit> { }");
        bodies.put("Shelves", "@Configuration public class Shelves { @Bean public Shelf shelf() { return new Shelf(); } "
                + "@Bean public List<Fruit> fruitShelf() { return new ArrayList<>(); } }");
        bodies.put("User", """
                @Component("user")
                public class User {
                    @Resource Gate gate;
                    @Resource(lookup = "java:comp/env/gate") Gate jndi;
                    @Resource(name = "nobody") Gate missing;
                    @Resource(type = Beta.class) Gate typed;
                    @Resource(name = "fruitShelf") Gate wrongType;
                    @Resource Object apple;
                    @Value("${probe.prop:hi}") String prop;
                    @Autowired(required = false) Deque<Fruit> deque;
                    @Autowired(required = false) SortedMap<String, Fruit> sorted;
                }
                """);
        bodies.forEach((name, body) -> s.put("probe/" + name + ".java", "package probe;\n" + imports + body));
        return s;
    }

    private String render(String text) {
        return Queries.run("t", text, scan.scan()).results().getLast().render();
    }

    private List<String> rows(String text) {
        Result result = Queries.run("t", text, scan.scan()).results().getLast();
        return result.render().lines().filter(line -> !line.startsWith(" ") && !line.startsWith("--") && !line.isBlank()
                && !line.startsWith("from ") && !line.startsWith("where ") && !line.startsWith("select ") && !line.startsWith("assuming ")
                && !line.startsWith("with ") && !line.startsWith("}")).map(line -> line.replaceFirst("  \\[AMBIGUOUS]$", "")
                .replaceFirst("  \\[UNKNOWN]$", " ?")).toList();
    }
}
