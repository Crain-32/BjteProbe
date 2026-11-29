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
}
