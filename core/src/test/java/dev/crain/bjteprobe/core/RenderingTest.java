package dev.crain.bjteprobe.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The short rendering: abbreviated packages, written out only where two classes would print alike. */
class RenderingTest {
    @Test
    void packagesAreAbbreviatedToTheirFirstLetter() {
        Rendering shown = Rendering.of(List.of("fixture.route.OrderService", "org.springframework.cache.annotation.ProxyCachingConfiguration"));

        assertThat(shown.className("fixture.route.OrderService")).isEqualTo("f.r.OrderService");
        assertThat(shown.className("org.springframework.cache.annotation.ProxyCachingConfiguration")).isEqualTo("o.s.c.a.ProxyCachingConfiguration");
    }

    @Test
    void aCollisionWritesOutTheSegmentClosestToTheClassFirst() {
        Rendering shown = Rendering.of(List.of("fixture.route.OrderService", "fixture.rest.OrderService", "fixture.route.Order"));

        assertThat(shown.className("fixture.route.OrderService")).isEqualTo("f.route.OrderService");
        assertThat(shown.className("fixture.rest.OrderService")).isEqualTo("f.rest.OrderService");
        assertThat(shown.className("fixture.route.Order")).isEqualTo("f.r.Order");
    }

    @Test
    void segmentsAreWrittenOutUntilTheNamesDiffer() {
        Rendering shown = Rendering.of(List.of("alpha.x.Foo", "also.x.Foo", "beta.x.Foo"));

        assertThat(shown.className("alpha.x.Foo")).isEqualTo("alpha.x.Foo");
        assertThat(shown.className("also.x.Foo")).isEqualTo("also.x.Foo");
        assertThat(shown.className("beta.x.Foo")).isEqualTo("b.x.Foo");
    }

    @Test
    void nestedClassesAndTheDefaultPackageKeepTheirNames() {
        Rendering shown = Rendering.of(List.of("a.b.Outer$Inner", "Main"));

        assertThat(shown.className("a.b.Outer$Inner")).isEqualTo("a.b.Outer$Inner");
        assertThat(shown.className("Main")).isEqualTo("Main");
    }

    @Test
    void aCollectingPassResolvesToTheNamesItSaw() {
        Rendering collecting = Rendering.collecting();
        assertThat(collecting.className("x.one.Same")).isEqualTo("x.one.Same");
        collecting.className("x.other.Same");

        Rendering shown = collecting.resolved();

        assertThat(shown.className("x.one.Same")).isEqualTo("x.one.Same");
        assertThat(shown.className("x.other.Same")).isEqualTo("x.other.Same");
    }

    @Test
    void aPlaceIsShortenedToItsClassMemberAndLine() {
        Location at = Location.code("fixture.route.OrderService", "cached(Ljava/lang/Long;)Lfixture/route/Order;", 18, 5);
        Rendering shown = Rendering.of(List.of("fixture.route.OrderService"));

        assertThat(at.render(shown)).isEqualTo("f.r.OrderService#cached:18");
        assertThat(at.render(Rendering.FULL)).isEqualTo(at.render());
        assertThat(Location.code("a.B", "<init>()V", 0, 7).render(Rendering.of(List.of("a.B")))).isEqualTo("a.B#new@7");
        assertThat(Location.type("a.b.C").render(Rendering.of(List.of("a.b.C")))).isEqualTo("a.b.C");
    }

    /** Renders {@code each} with the collecting pass's resolution, as a result renders its values twice. */
    private static List<String> shown(java.util.function.Function<Rendering, List<String>> each) {
        Rendering collecting = Rendering.collecting();
        each.apply(collecting);
        return each.apply(collecting.resolved());
    }

    @Test
    void methodsWhoseParameterTypesShareASimpleNameWriteThemAsClasses() {
        List<String> shown = shown(rendering -> List.of(rendering.method("a.b.Util", "m", List.of("java.util.Date")),
                rendering.method("a.b.Util", "m", List.of("java.sql.Date")), rendering.method("a.b.Util", "m", List.of("int", "java.util.Date[]")),
                rendering.method("a.b.Util", "go", List.of("java.lang.String"))));

        assertThat(shown).containsExactly("a.b.Util#m(j.u.Date)", "a.b.Util#m(j.s.Date)", "a.b.Util#m(int, Date[])", "a.b.Util#go(String)");
    }

    @Test
    void parameterTypesWrittenAsClassesAreToldApartAsClassesAre() {
        List<String> shown = shown(rendering -> List.of(rendering.method("p.Q", "m", List.of("x.one.Same[]")),
                rendering.method("p.Q", "m", List.of("x.other.Same[]"))));

        assertThat(shown).containsExactly("p.Q#m(x.one.Same[])", "p.Q#m(x.other.Same[])");
    }

    @Test
    void placesInTwoMembersAtOneLineNameTheirParameters() {
        List<String> shown = shown(rendering -> List.of(Location.code("a.b.Util", "go(I)V", 4, 0).render(rendering),
                Location.code("a.b.Util", "go(Ljava/lang/String;)V", 4, 1).render(rendering),
                Location.code("a.b.Util", "m(Ljava/util/Date;)V", 9, 0).render(rendering),
                Location.code("a.b.Util", "m(Ljava/sql/Date;)V", 9, 0).render(rendering),
                Location.code("a.b.Util", "go(I)V", 5, 3).render(rendering)));

        assertThat(shown).containsExactly("a.b.Util#go(int):4", "a.b.Util#go(String):4", "a.b.Util#m(j.u.Date):9", "a.b.Util#m(j.s.Date):9",
                "a.b.Util#go:5");
    }

    /** Two places in one member at one line (a finally block javac copies) are one place as the short form shows it. */
    @Test
    void placesInOneMemberAtOneLineStayAlike() {
        List<String> shown = shown(rendering -> List.of(Location.code("a.b.Util", "copied()V", 7, 3).render(rendering),
                Location.code("a.b.Util", "copied()V", 7, 12).render(rendering)));

        assertThat(shown).containsExactly("a.b.Util#copied:7", "a.b.Util#copied:7");
    }

    @Test
    void nothingIsQualifiedWhereNothingWouldPrintAlike() {
        List<String> shown = shown(rendering -> List.of(rendering.method("fixture.route.OrderRepository", "findById", List.of("java.lang.Long")),
                Location.code("fixture.route.OrderService", "cached(Ljava/lang/Long;)Lfixture/route/Order;", 18, 5).render(rendering)));

        assertThat(shown).containsExactly("f.r.OrderRepository#findById(Long)", "f.r.OrderService#cached:18");
    }
}
