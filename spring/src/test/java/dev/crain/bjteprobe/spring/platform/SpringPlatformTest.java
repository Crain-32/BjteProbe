package dev.crain.bjteprobe.spring.platform;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileTypeReferences;
import dev.crain.bjteprobe.classfile.Inputs;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.TypeReferences;
import dev.crain.bjteprobe.core.Detected;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.core.Version;
import dev.crain.bjteprobe.core.VersionRange;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.FixtureSource;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.Golden;
import dev.crain.bjteprobe.testkit.SyntheticArchives;
import dev.crain.bjteprobe.testkit.SyntheticArchives.Layout;
import dev.crain.bjteprobe.testkit.SyntheticArchives.Option;
import dev.crain.bjteprobe.testkit.TreeText;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;

class SpringPlatformTest {
    private static final List<String> PROBES = List.of(
            "javax.servlet.Filter",
            "jakarta.servlet.Filter",
            "org.springframework.security.config.annotation.web.configuration.WebSecurityConfigurerAdapter",
            "org.springframework.web.client.RestClient",
            "org.springframework.boot.web.client.RestTemplateBuilder",
            "org.springframework.boot.restclient.RestTemplateBuilder",
            "com.fasterxml.jackson.databind.ObjectMapper",
            "tools.jackson.databind.ObjectMapper",
            "java.lang.String");

    @ParameterizedTest
    @FixtureSource
    void detectsVersionsFromLibraries(Fixture fixture) {
        Platform platform = detect(classpath(fixture.main(), true));
        Golden.assertMatches("platform/" + fixture.name() + ".txt", render(platform));
    }

    /** Gradle resolved the fixture's dependencies, so its versions are the right answer. */
    @ParameterizedTest
    @FixtureSource
    void agreesWithWhatGradleResolved(Fixture fixture) {
        Fixture.SourceSet main = fixture.main();
        Platform platform = detect(classpath(main, true));
        assertThat(platform.version(SpringComponents.SPRING_BOOT)).contains(Version.parse(fixture.bootVersion()));
        assertThat(platform.version(SpringComponents.SPRING_FRAMEWORK))
                .contains(Version.parse(main.library("org.springframework", "spring-core").version()));
        assertThat(platform.version(SpringComponents.SPRING_SECURITY))
                .contains(Version.parse(main.library("org.springframework.security", "spring-security-core").version()));
        String jacksonGroup = fixture.bootMajor() >= 4 ? "tools.jackson.core" : "com.fasterxml.jackson.core";
        assertThat(platform.version(fixture.bootMajor() >= 4 ? SpringComponents.JACKSON3 : SpringComponents.JACKSON2))
                .contains(Version.parse(main.library(jacksonGroup, "jackson-databind").version()));
        assertThat(platform.diagnostics()).extracting(Diagnostic::code).doesNotContain("MIXED_VERSIONS", "COMPILED_AGAINST_OTHER_VERSION");
    }

    /** With application classes alone, versions are inferred as ranges from what the code references. */
    @ParameterizedTest
    @FixtureSource
    void infersRangesFromApplicationClassesAlone(Fixture fixture) {
        Platform platform = detect(classpath(fixture.main(), false));
        Golden.assertMatches("platform/" + fixture.name() + "-classes-only.txt", render(platform));

        Tri jakarta = platform.in(SpringComponents.SPRING_FRAMEWORK, VersionRange.atLeast("6.0"));
        assertThat(jakarta).isEqualTo(fixture.bootMajor() >= 3 ? Tri.TRUE : Tri.FALSE);
        assertThat(platform.diagnostics()).extracting(Diagnostic::code).contains("VERSION_INFERRED");
    }

    @ParameterizedTest
    @FixtureSource
    void bootArchivesAgreeWithTheClasspath(Fixture fixture, @TempDir Path dir) {
        Map<String, String> expected = versions(detect(classpath(fixture.main(), true)));
        Layout jar = fixture.bootMajor() >= 3 ? Layout.LAUNCH_JAR : Layout.CLASSIC_JAR;
        for (Layout layout : List.of(jar, Layout.WAR)) {
            Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), layout, dir);
            try (Input input = Inputs.archive(archive)) {
                Platform platform = detect(input);
                assertThat(versions(platform)).as(layout.name()).isEqualTo(expected);
                assertThat(platform.detected(SpringComponents.SPRING_BOOT).orElseThrow().evidence())
                        .extracting(Evidence::fact)
                        .contains("Spring-Boot-Version " + fixture.bootVersion());
                assertThat(platform.diagnostics()).as(layout.name()).isEmpty();
            }
        }
    }

    @Test
    void archivesWithoutAnIndexStillOpen(@TempDir Path dir) {
        Fixture fixture = Fixtures.named("boot-2.7");
        Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), Layout.CLASSIC_JAR, dir, Option.NO_INDEX);
        try (Input input = Inputs.archive(archive)) {
            Platform platform = detect(input);
            assertThat(platform.version(SpringComponents.SPRING_FRAMEWORK)).contains(Version.parse("5.3.31"));
            assertThat(platform.diagnostics()).extracting(Diagnostic::code).containsExactly("NO_CLASSPATH_INDEX");
        }
    }

    @Test
    void namespaceComesFromTheServletSpecificationNotArtifactNames() {
        // Boot 2.7 ships javax.validation inside an artifact called jakarta.validation-api, and the servlet API
        // inside tomcat-embed-core; the servlet specification version is what tells javax from jakarta.
        Platform old = detect(classpath(Fixtures.named("boot-2.7").main(), true));
        assertThat(old.in(SpringComponents.SERVLET_API, VersionRange.below("5.0"))).isEqualTo(Tri.TRUE);
        assertThat(old.classPresent("javax.validation.Valid")).isEqualTo(Tri.TRUE);
        assertThat(old.classPresent("jakarta.validation.Valid")).isEqualTo(Tri.FALSE);
    }

    private static Input classpath(Fixture.SourceSet sourceSet, boolean withLibraries) {
        Inputs.Builder builder = Inputs.builder();
        sourceSet.classes().forEach(builder::application);
        builder.application(sourceSet.resources());
        if (withLibraries) {
            sourceSet.jars().forEach(library -> builder.library(library.path()));
            builder.librariesComplete(true);
        }
        return builder.build();
    }

    /**
     * A vocabulary range for another jar's type says what Spring honours, not which Spring the code was compiled
     * against: Framework 6.2 honours {@code @javax.inject.Inject} and {@code @javax.annotation.Resource}, so code
     * referencing them next to {@code RestClient} (6.1) is no conflict, and narrows nothing. Framework's own types do.
     */
    @Test
    void onlyAComponentsOwnTypesNarrowItsVersion() {
        SortedMap<String, SortedSet<String>> referencing = new TreeMap<>(Map.of(
                "javax.inject.Inject", new TreeSet<>(Set.of("app.Injected")),
                "javax.annotation.Resource", new TreeSet<>(Set.of("app.Injected")),
                "org.springframework.web.client.RestClient", new TreeSet<>(Set.of("app.Client"))));
        TypeReferences references = new TypeReferences() {
            @Override
            public SortedSet<String> referencedTypes() {
                return new TreeSet<>(referencing.keySet());
            }

            @Override
            public SortedMap<String, SortedSet<String>> referencingClasses() {
                return referencing;
            }
        };
        try (Input input = Inputs.builder().build()) {
            Platform platform = SpringPlatform.detect(input, references);
            Detected framework = platform.detected(SpringComponents.SPRING_FRAMEWORK).orElseThrow();
            assertThat(framework.range()).isEqualTo(VersionRange.atLeast("6.1"));
            assertThat(framework.evidence()).extracting(Evidence::fact).containsExactly("references org.springframework.web.client.RestClient");
            assertThat(platform.diagnostics()).extracting(Diagnostic::code).doesNotContain("CONFLICTING_REFERENCES");
        }
    }

    private static Platform detect(Input input) {
        try (input) {
            return SpringPlatform.detect(input, ClassFileTypeReferences.of(input));
        }
    }

    private static Map<String, String> versions(Platform platform) {
        Map<String, String> versions = new TreeMap<>();
        platform.components().forEach((component, detected) -> versions.put(component.id(), detected.render()));
        return versions;
    }

    static String render(Platform platform) {
        TreeText out = new TreeText();
        out.line("librariesComplete " + platform.librariesComplete());
        out.each("components", platform.components().entrySet(), (text, entry) -> {
            Detected detected = entry.getValue();
            text.nest(detected.render(), () -> detected.evidence().forEach(evidence -> text.line(evidence.render())));
        });
        Function<String, Tri> presence = platform::classPresent;
        out.nest("classes", () -> PROBES.forEach(probe -> out.line(presence.apply(probe) + " " + probe)));
        out.each("diagnostics", platform.diagnostics(), (text, diagnostic) -> text.line(diagnostic.render()));
        return out.toString();
    }
}
