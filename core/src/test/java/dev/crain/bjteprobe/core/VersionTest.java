package dev.crain.bjteprobe.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class VersionTest {
    @Test
    void ordersReleasesNumerically() {
        assertThat(Version.parse("5.3.31")).isLessThan(Version.parse("5.10.0"));
        assertThat(Version.parse("6.0")).isEqualTo(Version.parse("6.0.0")).hasSameHashCodeAs(Version.parse("6.0.0"));
        assertThat(Version.parse("2.7.18")).isGreaterThan(Version.parse("2.7.9"));
    }

    @Test
    void readsSpringsOldAndNewQualifiers() {
        List<Version> sorted = Stream.of("6.0.0", "6.0.0-RC1", "6.0.0-M2", "6.0.0-SNAPSHOT", "6.0.0-M10", "6.0.1-M1")
                .map(Version::parse).sorted().toList();
        assertThat(sorted).extracting(Version::toString)
                .containsExactly("6.0.0-SNAPSHOT", "6.0.0-M2", "6.0.0-M10", "6.0.0-RC1", "6.0.0", "6.0.1-M1");

        assertThat(Version.parse("5.2.0.RELEASE")).isEqualTo(Version.parse("5.2.0"));
        assertThat(Version.parse("5.2.0.M1")).isLessThan(Version.parse("5.2.0.RC2"));
        assertThat(Version.parse("5.2.0.BUILD-SNAPSHOT").isPreRelease()).isTrue();
        assertThat(Version.parse("2.13.5").isPreRelease()).isFalse();
    }

    @Test
    void keepsTheWrittenFormAndExposesParts() {
        Version version = Version.parse("5.2.0.RELEASE");
        assertThat(version).hasToString("5.2.0.RELEASE");
        assertThat(Version.parse("6.1.0-RC1").release()).hasToString("6.1.0");
        assertThat(Version.parse("7.2")).extracting(Version::major, Version::minor, Version::patch).containsExactly(7, 2, 0);
        assertThat(Version.parse("6.2.19").isAtLeast("6.2")).isTrue();
        assertThat(Version.parse("5.3.31").isBefore("6")).isTrue();
    }

    @Test
    void rejectsTextThatIsNotAVersion() {
        assertThat(Version.tryParse("spring-core")).isEmpty();
        assertThat(Version.tryParse("")).isEmpty();
        assertThat(Version.tryParse(null)).isEmpty();
        assertThatThrownBy(() -> Version.parse("x1")).isInstanceOf(IllegalArgumentException.class);
    }
}
