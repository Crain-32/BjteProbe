package dev.crain.bjteprobe.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class VersionRangeTest {
    @Test
    void parsesMavenRanges() {
        VersionRange security5 = VersionRange.parse("[5.7,6.0)");
        assertThat(security5.contains(Version.parse("5.7.11"))).isTrue();
        assertThat(security5.contains(Version.parse("5.8.0"))).isTrue();
        assertThat(security5.contains(Version.parse("6.0.0"))).isFalse();
        assertThat(security5.contains(Version.parse("5.6.9"))).isFalse();

        assertThat(VersionRange.parse("(,6.0)").contains(Version.parse("2.0"))).isTrue();
        assertThat(VersionRange.parse("[6.0,)").contains(Version.parse("99"))).isTrue();
        assertThat(VersionRange.parse("(6.0,7.0]").contains(Version.parse("6.0.0"))).isFalse();
        assertThat(VersionRange.parse("(6.0,7.0]").contains(Version.parse("7.0.0"))).isTrue();
        assertThat(VersionRange.parse("[5.3.31]").contains(Version.parse("5.3.31"))).isTrue();
        assertThat(VersionRange.parse("[5.3.31]").contains(Version.parse("5.3.32"))).isFalse();
    }

    @Test
    void preReleasesBelongToTheirLine() {
        VersionRange six = VersionRange.between("6.0", "7.0");
        assertThat(six.contains(Version.parse("6.0.0-M1"))).isTrue();
        assertThat(six.contains(Version.parse("6.0.0-SNAPSHOT"))).isTrue();
        assertThat(six.contains(Version.parse("7.0.0-M1"))).isFalse();
    }

    @Test
    void rendersAndRejectsEmptyRanges() {
        assertThat(VersionRange.atLeast("6.0")).hasToString("[6.0,)");
        assertThat(VersionRange.below("6.0")).hasToString("(,6.0)");
        assertThat(VersionRange.parse("[5.3.31]")).hasToString("[5.3.31]");
        assertThat(VersionRange.ALL).hasToString("(,)");
        assertThatThrownBy(() -> VersionRange.parse("[6.0,5.0)")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VersionRange.parse("[6.0,6.0)")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> VersionRange.parse("6.0")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void comparesRanges() {
        VersionRange six = VersionRange.parse("[6.0,7.0)");
        assertThat(VersionRange.parse("[6.1,6.2)").isSubsetOf(six)).isTrue();
        assertThat(VersionRange.atLeast("6.0").isSubsetOf(six)).isFalse();
        assertThat(six.isSubsetOf(VersionRange.ALL)).isTrue();
        assertThat(VersionRange.parse("(6.0,7.0]").isSubsetOf(six)).isFalse();
        assertThat(VersionRange.below("6.0").isDisjointFrom(six)).isTrue();
        assertThat(VersionRange.parse("(,6.0]").isDisjointFrom(six)).isFalse();
        assertThat(VersionRange.atLeast("6.5").intersect(six)).contains(VersionRange.parse("[6.5,7.0)"));
    }

    @Test
    void detectedVersionsAnswerInThreeValues() {
        Component boot = new Component("spring-boot");
        Detected exact = Detected.exactly(boot, Version.parse("3.5.16"), java.util.List.of());
        assertThat(exact.in(VersionRange.atLeast("3.0"))).isEqualTo(Tri.TRUE);
        assertThat(exact.in(VersionRange.atLeast("4.0"))).isEqualTo(Tri.FALSE);

        Detected inferred = Detected.within(boot, VersionRange.atLeast("3.0"), java.util.List.of());
        assertThat(inferred.in(VersionRange.atLeast("2.0"))).isEqualTo(Tri.TRUE);
        assertThat(inferred.in(VersionRange.below("3.0"))).isEqualTo(Tri.FALSE);
        assertThat(inferred.in(VersionRange.atLeast("4.0"))).isEqualTo(Tri.UNKNOWN);
        assertThat(inferred.render()).isEqualTo("spring-boot [3.0,)");
    }
}
