package dev.crain.bjteprobe.core;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ValuesTest {
    @Test
    void triFollowsKleeneLogic() {
        assertThat(Tri.TRUE.and(Tri.UNKNOWN)).isEqualTo(Tri.UNKNOWN);
        assertThat(Tri.FALSE.and(Tri.UNKNOWN)).isEqualTo(Tri.FALSE);
        assertThat(Tri.TRUE.or(Tri.UNKNOWN)).isEqualTo(Tri.TRUE);
        assertThat(Tri.FALSE.or(Tri.UNKNOWN)).isEqualTo(Tri.UNKNOWN);
        assertThat(Tri.UNKNOWN.not()).isEqualTo(Tri.UNKNOWN);
        assertThat(Tri.of(false).not()).isEqualTo(Tri.TRUE);
    }

    @Test
    void stableIdsDependOnlyOnKindAndKey() {
        StableId id = StableId.of("type", "fixture.web.GreetingController");
        assertThat(id).isEqualTo(StableId.of("type", "fixture.web.GreetingController"));
        assertThat(id.value()).startsWith("type:").hasSize("type:".length() + 16);
        assertThat(StableId.of("type", "a", "bc")).isNotEqualTo(StableId.of("type", "ab", "c"));
        assertThat(StableId.of("method", "x")).isNotEqualTo(StableId.of("type", "x"));
    }

    @Test
    void locationsRenderWithoutMachinePaths() {
        assertThat(Location.resource("spring-core-5.3.31.jar", "META-INF/MANIFEST.MF", 3).render())
                .isEqualTo("spring-core-5.3.31.jar!/META-INF/MANIFEST.MF:3");
        assertThat(Location.code("fixture.Foo", "bar()V", 12, 4).render()).isEqualTo("fixture.Foo#bar()V:12@4");
        assertThat(Location.type("fixture.Foo").render()).isEqualTo("fixture.Foo");
        assertThat(Location.NOWHERE.render()).isEqualTo("-");
    }

    @Test
    void diagnosticsSortByCodeThenPlace() {
        List<Diagnostic> sorted = Stream.of(
                        Diagnostic.warning("B", "second", Location.type("a.A")),
                        Diagnostic.info("A", "z", Location.type("b.B")),
                        Diagnostic.info("A", "y", Location.type("a.A")))
                .sorted().toList();
        assertThat(sorted).extracting(Diagnostic::render).containsExactly(
                "INFO A: y @ a.A", "INFO A: z @ b.B", "WARNING B: second @ a.A");
        assertThat(Completeness.COMPLETE.and(Completeness.PARTIAL)).isEqualTo(Completeness.PARTIAL);
    }
}
