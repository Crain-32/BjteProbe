package dev.crain.bjteprobe.testkit;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;

/** The matrix itself: every fixture was built against the Boot version it claims, and its outputs exist. */
class FixturesTest {
    @Test
    void theMatrixCoversThreeBootGenerations() {
        assertThat(Fixtures.all()).extracting(Fixture::name).containsExactly("boot-2.7", "boot-3.5", "boot-4.2");
    }

    @ParameterizedTest
    @FixtureSource
    void gradleResolvedTheClaimedBootVersion(Fixture fixture) {
        fixture.sourceSets().values().forEach(sourceSet -> {
            assertThat(sourceSet.library("org.springframework.boot", "spring-boot").version()).isEqualTo(fixture.bootVersion());
            assertThat(sourceSet.classes()).allMatch(Files::isDirectory);
            assertThat(sourceSet.fingerprint()).hasSize(64);
            assertThat(sourceSet.jars()).allMatch(library -> Files.isRegularFile(library.path()));
        });
    }

    @ParameterizedTest
    @FixtureSource
    void summaryMatchesGolden(Fixture fixture) {
        TreeText out = new TreeText();
        out.line("fixture %s (Boot %s)", fixture.name(), fixture.bootVersion());
        fixture.sourceSets().values().forEach(sourceSet -> out.nest("sourceSet " + sourceSet.name(), () -> {
            out.line("release %d, -parameters %s, %d jars", sourceSet.release(), sourceSet.parameters(), sourceSet.jars().size());
            sourceSet.jars().stream()
                    .filter(library -> library.group().startsWith("org.springframework")
                            || library.artifact().contains("jackson-databind")
                            || library.artifact().contains("servlet-api")
                            || library.artifact().contains("validation-api"))
                    .map(Fixture.Library::coordinates)
                    .sorted()
                    .forEach(out::line);
        }));
        Golden.assertMatches("fixtures/" + fixture.name() + ".txt", out.toString());
    }

    @ParameterizedTest
    @FixtureSource("boot-4.2")
    void filtersByName(Fixture fixture) {
        assertThat(fixture.bootMajor()).isEqualTo(4);
        assertThat(fixture.sourceSet("noparams").parameters()).isFalse();
    }
}
