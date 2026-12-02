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
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;

/**
 * Spring's choice of injected bean, and {@code targets(c)} through it, in collection, optional, provider, setter,
 * superclass and generic shapes, on {@code fixture.beanparity} (its own application, every generation). Each class's
 * comment says what that generation's real Spring does (each shape was run alone in Spring 5.3.31, 6.2.19 and 7.1.0).
 */
class BeanParityTest {
    private static final String P = "fixture.beanparity.";
    private static final String S = "(java.lang.String)";
    private static final String CANDIDATES = "with domain spring { from injection i where i.bean.class.package == \"fixture.beanparity\" "
            + "select i.bean.name, i.member, i.index, candidates(i) }";
    private static final String TARGETS = "with domain spring { from method m, m.calls c where m.owner.package == \"fixture.beanparity\" "
            + "and c.target.owner.package == \"fixture.beanparity\" and c.kind != \"NEW\" select m, targets(c) }";

    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            scan.close();
        }
    }

    /**
     * An Optional's collection, map or array is unwrapped, and a bounded wildcard element read by its bound: Spring injects
     * both fruits into each.
     */
    @ParameterizedTest
    @FixtureSource
    void anOptionalsCollectionIsEveryCandidate(Fixture fixture) {
        scan = FixtureScan.of(fixture, "beanparity");
        assertThat(rows(CANDIDATES)).contains(
                "\"optUser\" | \"list\" | -1 | [bpApple, bpPear]",
                "\"optUser\" | \"set\" | -1 | [bpApple, bpPear]",
                "\"optUser\" | \"map\" | -1 | [bpApple, bpPear]",
                "\"optUser\" | \"array\" | -1 | [bpApple, bpPear]",
                "\"optUser\" | \"bounded\" | -1 | [bpApple, bpPear]",
                "\"optUser\" | \"boundedMap\" | -1 | [bpApple, bpPear]");
        assertThat(candidates("optUser", "list")).isEqualTo("[bpApple, bpPear] TRUE");
    }

    /**
     * A SortedSet or NavigableSet of beans that aren't Comparable makes Spring fail to start (ClassCastException,
     * in every generation, required or not); one of several Comparable beans lists them, UNKNOWN, since their compareTo
     * (which may fail on one another, or find two equal and keep one) isn't read.
     */
    @ParameterizedTest
    @FixtureSource
    void aSortedSetOfBeansThatArentComparableFailsToStart(Fixture fixture) {
        scan = FixtureScan.of(fixture, "beanparity");
        assertThat(rows(CANDIDATES)).contains(
                "\"sortUser\" | \"sorted\" | -1 | [] ?",
                "\"sortUser\" | \"navigable\" | -1 | [] ?",
                "\"sortUser\" | \"citrus\" | -1 | [bpLemon, bpLime] ?");
        assertThat(render(CANDIDATES)).contains("Spring collects bpApple, bpPear for SortUser.sorted, then converts them to a TreeSet for its "
                + "java.util.SortedSet (CollectionFactory), and bean bpApple's BpApple isn't Comparable: Spring fails to start (ClassCastException)");
        assertThat(candidates("sortUser", "navigable")).isEqualTo("[] UNKNOWN");
    }

    /**
     * The {@code @Resource} and {@code @Inject} family each version processes. 5.3 (2.7) reads only javax, 7.1 (4.2) only
     * jakarta: the other family's field or setter is no injection point, and stays null, so calls through it reach
     * nothing. 6.2 (3.5) reads both.
     */
    @ParameterizedTest
    @FixtureSource
    void theOtherFamilysResourceIsNoInjectionPoint(Fixture fixture) {
        scan = FixtureScan.of(fixture, "beanparity");
        boolean both = fixture.name().equals("boot-3.5");
        List<String> candidates = rows("with domain spring { from injection i where i.bean.name == \"resUser\" select i.member, i.index, candidates(i) }");
        List<String> targets = rows("with domain spring { from method m, m.calls c where m.owner.name == \"fixture.beanparity.ResUser\" "
                + "and c.kind != \"NEW\" and c.target.owner.package == \"fixture.beanparity\" select m, targets(c) }");
        if (both) {
            assertThat(candidates).containsExactlyInAnyOrder("\"resB\" | -1 | [resB]", "\"named\" | -1 | [resB]", "\"other\" | -1 | [resA]",
                    "\"injected\" | -1 | [resA]", "\"setResB\" | 0 | [resB]");
            assertThat(targets).containsExactlyInAnyOrder(
                    P + "ResUser#open" + S + " | [" + P + "ResB#open" + S + "]",
                    P + "ResUser#openNamed" + S + " | [" + P + "ResB#open" + S + "]",
                    P + "ResUser#openOther" + S + " | [" + P + "ResA#open" + S + "]",
                    P + "ResUser#openInjected" + S + " | [" + P + "ResA#open" + S + "]",
                    P + "ResUser#openSetter" + S + " | [" + P + "ResB#open" + S + "]");
            return;
        }
        assertThat(candidates).isEmpty();
        assertThat(targets).containsExactlyInAnyOrder(
                P + "ResUser#open" + S + " | [] ?",
                P + "ResUser#openNamed" + S + " | [] ?",
                P + "ResUser#openOther" + S + " | [] ?",
                P + "ResUser#openInjected" + S + " | [] ?",
                P + "ResUser#openSetter" + S + " | [] ?");
        String other = fixture.name().equals("boot-2.7") ? "jakarta" : "javax";
        String processed = fixture.name().equals("boot-2.7") ? "javax" : "jakarta";
        assertThat(render(TARGETS)).contains("Spring injects nothing into ResUser.resB: its @" + other + ".annotation.Resource isn't processed by "
                        + "this Framework version, whose CommonAnnotationBeanPostProcessor reads only @" + processed + ".annotation.Resource",
                "its @" + other + ".inject.Inject isn't processed by this Framework version, whose AutowiredAnnotationBeanPostProcessor reads only @"
                        + processed + ".inject.Inject",
                "Spring injects nothing into ResUser.viaSetter: fixture.beanparity.ResUser#setResB(fixture.beanparity.BpGate)'s @" + other);
        assertThat(targetsOf("fixture.beanparity.ResUser", "openSetter")).containsExactly("[] UNKNOWN");
    }

    /**
     * An optional setter (and a parameter of an optional method another of whose parameters gets no bean, and a
     * {@code @Nullable} field) with no bean: Spring starts, doesn't call the method, and the field stays null, so calls
     * through it reach nothing rather than the class hierarchy's list.
     */
    @ParameterizedTest
    @FixtureSource
    void anOptionalSetterWithNoBeanIsntCalled(Fixture fixture) {
        scan = FixtureScan.of(fixture, "beanparity");
        assertThat(rows(CANDIDATES)).contains(
                "\"setUser\" | \"setPort\" | 0 | []",
                "\"setUser\" | \"setBoth\" | 0 | []",
                "\"setUser\" | \"setBoth\" | 1 | []",
                "\"setUser\" | \"nullable\" | -1 | []");
        assertThat(rows(TARGETS)).contains(
                P + "SetUser#go" + S + " | [] ?",
                P + "SetUser#open" + S + " | [] ?",
                P + "SetUser#goNullable" + S + " | [] ?");
        assertThat(render(TARGETS)).contains("no application bean is a fixture.beanparity.BpPort; it is optional, so Spring doesn't call "
                        + "fixture.beanparity.SetUser#setPort(fixture.beanparity.BpPort)",
                "it doesn't call fixture.beanparity.SetUser#setBoth(fixture.beanparity.BpPort, fixture.beanparity.BpGate), which is "
                        + "@Autowired(required = false), as parameter 0 of fixture.beanparity.SetUser#setBoth");
        assertThat(render(CANDIDATES)).doesNotContain("SetUser.nullable: Spring fails to start");
        assertThat(targetsOf("fixture.beanparity.SetUser", "go")).containsExactly("[] UNKNOWN");
    }

    /**
     * A required collection, map or array with no bean to collect makes Spring fail to start
     * (NoSuchBeanDefinitionException), unless a library's bean fits.
     */
    @ParameterizedTest
    @FixtureSource
    void aRequiredCollectionWithNoBeanFailsToStart(Fixture fixture) {
        scan = FixtureScan.of(fixture, "beanparity");
        assertThat(rows(CANDIDATES)).contains(
                "\"reqUser\" | \"ghosts\" | -1 | [] ?",
                "\"reqUser\" | \"ghostMap\" | -1 | [] ?",
                "\"reqUser\" | \"ghostArray\" | -1 | [] ?");
        assertThat(render(CANDIDATES)).contains("no application bean can be injected into ReqUser.ghosts: no application bean is a "
                + "fixture.beanparity.BpGhost to collect, nor a java.util.List<fixture.beanparity.BpGhost> itself, so Spring fails to start "
                + "(NoSuchBeanDefinitionException) unless a bean the scan doesn't read (a library's) fits");
        assertThat(candidates("reqUser", "ghosts")).isEqualTo("[] UNKNOWN");
        // The only constructor's required List gets an empty one; a provider's Optional is the choice.
        assertThat(rows(CANDIDATES)).contains("\"ctorUser\" | \"<init>\" | 0 | []", "\"ctorUser\" | \"<init>\" | 1 | [bpSoloImpl] ?");
        assertThat(rows(TARGETS)).contains(P + "CtorUser#haunt" + S + " | [] ?");
    }

    /**
     * A field, or a {@code @Resource} setter, declared in an abstract superclass is read by Spring's choice, as a bean
     * class's own, not as the class hierarchy's list.
     */
    @ParameterizedTest
    @FixtureSource
    void aSuperclassesFieldFollowsSpringsChoice(Fixture fixture) {
        scan = FixtureScan.of(fixture, "beanparity");
        assertThat(rows(TARGETS)).contains(
                P + "BpBase#useQualified" + S + " | [" + P + "ResB#open" + S + "]",
                P + "BpBase#useField" + S + " | [" + P + "ResB#open" + S + "]",
                P + "BpBase#useSetter" + S + " | [" + P + "ResB#open" + S + "]");
        assertThat(targetsOf("fixture.beanparity.BpBase", "useQualified")).containsExactly("[fixture.beanparity.ResB#open(java.lang.String)] TRUE");
    }

    /**
     * A call through an empty point's value (an empty Optional's get(), an element of a null list, array or map, a
     * provider's getIfAvailable()) runs nothing, as a call on the point itself, rather than the class hierarchy's list. The
     * control, an Optional of the one BpSolo, reaches BpSoloImpl.
     */
    @ParameterizedTest
    @FixtureSource
    void aCallThroughAnEmptyPointsValueRunsNothing(Fixture fixture) {
        scan = FixtureScan.of(fixture, "beanparity");
        assertThat(rows(TARGETS)).contains(
                P + "ThroughUser#viaOptional" + S + " | [] ?",
                P + "ThroughUser#viaList" + S + " | [] ?",
                P + "ThroughUser#viaEach" + S + " | [] ?",
                P + "ThroughUser#viaProvider" + S + " | [] ?",
                P + "ThroughUser#viaArray" + S + " | [] ?",
                P + "ThroughUser#viaMap" + S + " | [] ?",
                P + "ThroughUser#viaSolo" + S + " | [" + P + "BpSoloImpl#shine" + S + "]");
        assertThat(render(TARGETS)).contains("Spring injects nothing into ThroughUser.optional: no application bean is a fixture.beanparity.BpPort; "
                        + "it holds an empty Optional, so a call on what it holds runs nothing",
                "Spring injects nothing into ThroughUser.provider: no application bean is a fixture.beanparity.BpPort; it holds a provider that "
                        + "gives no bean");
        assertThat(rows(CANDIDATES)).contains("\"throughUser\" | \"provider\" | -1 | []", "\"throughUser\" | \"array\" | -1 | []");
        // The call of go(..) through get(), not get() itself.
        assertThat(targetsOf("fixture.beanparity.ThroughUser", "viaOptional")).contains("[] UNKNOWN");
    }

    /**
     * A raw class inside a type argument ({@code BpBox<List>}) isn't matched by Spring's strict pass to a
     * {@code BpBox<List<BpFruit>>}, which finds ListBox alone, so the call reaches ListBox's method only.
     */
    @ParameterizedTest
    @FixtureSource
    void aRawNestedTypeArgumentIsReadAsSpringsStrictPassReadsIt(Fixture fixture) {
        scan = FixtureScan.of(fixture, "beanparity");
        assertThat(rows(CANDIDATES)).contains("\"boxUser\" | \"box\" | -1 | [listBox]", "\"boxUser\" | \"boxes\" | -1 | [listBox]");
        assertThat(rows(TARGETS)).contains(P + "BoxUser#open" + S + " | [" + P + "ListBox#open" + S + "]");
        assertThat(candidates("boxUser", "box")).isEqualTo("[listBox] TRUE");
    }

    /** {@code candidates(i)} of one point in Java, checked against the text it renders as. */
    private String candidates(String bean, String member) {
        Var<Injection> i = BeanFacts.INJECTION.as("i");
        Query<Row1<List<Bean>>> query = from(i).where(i.get(Injection.BEAN).get(Bean.NAME).eq(bean).and(i.get(Injection.MEMBER).eq(member)))
                .select(Autowiring.CANDIDATES.call(i));
        assertThat(query.document()).isEqualTo(Queries.parse("with domain spring { from injection i where i.bean.name == \"" + bean
                + "\" and i.member == \"" + member + "\" select candidates(i) }"));
        List<String> rows = query.rows(scan.scan()).stream().map(row -> row.value().first().stream().map(Bean::name).toList() + " " + row.truth()).toList();
        assertThat(rows).hasSize(1);
        return rows.getFirst();
    }

    /** {@code targets(c)} of the calls in a method, in Java, checked against the text it renders as. */
    private List<String> targetsOf(String owner, String method) {
        Var<MethodRef> m = CodeFacts.METHOD.as("m");
        Var<CallSite> c = m.get(CodeTypes.CALLS).as("c");
        Query<Row1<List<MethodRef>>> query = from(m, c).where(m.subtypeOf(TypeRef.named(owner).method(method)))
                .select(Proxies.TARGETS.call(c));
        assertThat(query.document()).isEqualTo(Queries.parse("with domain spring { from method m, m.calls c where m == " + owner + "#" + method
                + "(..) select targets(c) }"));
        return query.rows(scan.scan()).stream().map(row -> row.value().first().stream().map(CodeTypes::render).toList() + " " + row.truth()).toList();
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
