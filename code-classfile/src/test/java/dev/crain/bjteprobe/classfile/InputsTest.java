package dev.crain.bjteprobe.classfile;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.code.input.ClassSource;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.Origin;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.SyntheticArchives;
import dev.crain.bjteprobe.testkit.SyntheticArchives.Layout;
import dev.crain.bjteprobe.testkit.SyntheticArchives.Option;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InputsTest {
    private final Fixture fixture = Fixtures.named("boot-2.7");

    @Test
    void bootJarsListApplicationClassesThenLibrariesInIndexOrder(@TempDir Path dir) {
        Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), Layout.CLASSIC_JAR, dir);
        try (Input input = Inputs.archive(archive)) {
            ClassSource application = input.sources().getFirst();
            assertThat(application.name()).isEqualTo("BOOT-INF/classes");
            assertThat(application.origin()).isEqualTo(Origin.APPLICATION);
            assertThat(application.classNames()).contains("fixture/FixtureApplication", "fixture/web/GreetingController");
            assertThat(application.resources()).contains("application.yml", "META-INF/spring.factories");

            List<String> libraries = input.sources(Origin.LIBRARY).stream().map(ClassSource::name).toList();
            List<String> expected = fixture.main().jars().stream().map(jar -> "BOOT-INF/lib/" + jar.path().getFileName()).toList();
            assertThat(libraries).containsExactlyElementsOf(expected);
            assertThat(input.librariesComplete()).isTrue();
            assertThat(input.launcherManifest()).hasValueSatisfying(manifest ->
                    assertThat(manifest).containsEntry("Spring-Boot-Version", "2.7.18"));
            assertThat(input.diagnostics()).isEmpty();
        }
    }

    @Test
    void nestedJarsDescribeThemselves(@TempDir Path dir) {
        Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), Layout.CLASSIC_JAR, dir);
        try (Input input = Inputs.archive(archive)) {
            ClassSource core = input.sources().stream().filter(source -> source.name().endsWith("spring-core-5.3.31.jar")).findFirst().orElseThrow();
            assertThat(core.artifact()).hasValueSatisfying(artifact -> {
                assertThat(artifact.fileName()).isEqualTo("spring-core-5.3.31.jar");
                assertThat(artifact.manifest("Implementation-Title")).contains("spring-core");
                assertThat(artifact.nameFromFile()).contains("spring-core");
                assertThat(artifact.versionFromFile()).contains("5.3.31");
                assertThat(artifact.poms()).isEmpty();
            });
            assertThat(core.classBytes("org/springframework/core/SpringVersion")).isPresent();
            assertThat(core.classNames()).noneMatch(name -> name.startsWith("META-INF/"));
        }
    }

    @Test
    void warsReadProvidedLibrariesAfterTheOthers(@TempDir Path dir) {
        Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), Layout.WAR, dir);
        try (Input input = Inputs.archive(archive)) {
            assertThat(input.sources().getFirst().name()).isEqualTo("WEB-INF/classes");
            List<String> libraries = input.sources(Origin.LIBRARY).stream().map(ClassSource::name).toList();
            assertThat(libraries).anyMatch(name -> name.startsWith("WEB-INF/lib-provided/tomcat-embed-core"));
            assertThat(libraries).filteredOn(name -> name.startsWith("WEB-INF/lib/")).isNotEmpty();
        }
    }

    @Test
    void withoutAnIndexLibrariesAreReadInNameOrder(@TempDir Path dir) {
        Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), Layout.CLASSIC_JAR, dir, Option.NO_INDEX);
        try (Input input = Inputs.archive(archive)) {
            List<String> libraries = input.sources(Origin.LIBRARY).stream().map(ClassSource::name).toList();
            assertThat(libraries).isSorted();
            assertThat(input.diagnostics()).singleElement().satisfies(diagnostic ->
                    assertThat(diagnostic.code()).isEqualTo("NO_CLASSPATH_INDEX"));
        }
    }

    @Test
    void temporaryFilesAreRemovedOnClose(@TempDir Path dir, @TempDir Path temp) throws Exception {
        Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), Layout.CLASSIC_JAR, dir, Option.DUPLICATE_CLASS);
        try (Input input = Inputs.archive(archive, temp)) {
            assertThat(input.sources(Origin.LIBRARY).getFirst().name()).isEqualTo("BOOT-INF/lib/duplicate-classes-1.0.jar");
            try (var files = Files.list(temp)) {
                assertThat(files.count()).isEqualTo(1);
            }
        }
        try (var files = Files.list(temp)) {
            assertThat(files.count()).isZero();
        }
    }

    @Test
    void aPlainJarIsApplicationCodeWithUnknownLibraries(@TempDir Path dir) {
        Path jar = fixture.main().library("org.springframework", "spring-core").path();
        try (Input input = Inputs.archive(jar)) {
            assertThat(input.sources()).singleElement().satisfies(source -> {
                assertThat(source.origin()).isEqualTo(Origin.APPLICATION);
                assertThat(source.name()).isEqualTo("spring-core-5.3.31.jar");
            });
            assertThat(input.librariesComplete()).isFalse();
            assertThat(input.launcherManifest()).isEmpty();
        }
    }

    @Test
    void classDirectoriesAreNamedWithoutMachinePaths() {
        try (Input input = Inputs.builder().application(fixture.main().classes().getFirst()).build()) {
            assertThat(input.sources()).singleElement().satisfies(source -> {
                assertThat(source.name()).isEqualTo("classes/java/main");
                assertThat(source.artifact()).isEmpty();
            });
        }
    }
    /**
     * A war for a servlet container: WEB-INF/classes, then WEB-INF/lib/*.jar in name order, with the libraries
     * incomplete, since the container brings its own jars.
     */
    @Test
    void aPlainWarReadsItsClassesAndLibrariesWithLibrariesIncomplete(@TempDir Path dir, @TempDir Path temp) throws Exception {
        Path war = SyntheticArchives.plainWar(fixture.main(), dir.resolve("app.war"), library -> !library.artifact().startsWith("tomcat-embed"));
        try (Input input = Inputs.war(war, temp)) {
            ClassSource application = input.sources().getFirst();
            assertThat(application.name()).isEqualTo("WEB-INF/classes");
            assertThat(application.origin()).isEqualTo(Origin.APPLICATION);
            assertThat(application.classNames()).contains("fixture/FixtureApplication", "fixture/web/GreetingController");
            assertThat(application.resources()).contains("application.yml", "META-INF/spring.factories").doesNotContain("WEB-INF/web.xml");
            assertThat(application.resource("application.yml")).isPresent();
            assertThat(application.classBytes("fixture/web/GreetingController")).isPresent();

            List<String> libraries = input.sources(Origin.LIBRARY).stream().map(ClassSource::name).toList();
            List<String> expected = fixture.main().jars().stream().filter(library -> !library.artifact().startsWith("tomcat-embed"))
                    .map(library -> "WEB-INF/lib/" + library.path().getFileName()).sorted().toList();
            assertThat(libraries).isNotEmpty().containsExactlyElementsOf(expected);
            assertThat(input.sources(Origin.LIBRARY).getFirst().artifact()).isPresent();
            assertThat(input.librariesComplete()).isFalse();
            assertThat(input.launcherManifest()).isEmpty();
            assertThat(input.diagnostics()).isEmpty();
        }
        try (var files = Files.list(temp)) {
            assertThat(files.count()).isZero();
        }
    }

    /** A Boot war is read without its lib-provided, which a container ignores; a diagnostic says so. */
    @Test
    void aWarsProvidedLibrariesAreNotRead(@TempDir Path dir) {
        Path archive = SyntheticArchives.bootArchive(fixture, fixture.main(), Layout.WAR, dir, Option.NO_INDEX);
        try (Input input = Inputs.war(archive)) {
            List<String> libraries = input.sources(Origin.LIBRARY).stream().map(ClassSource::name).toList();
            assertThat(libraries).isNotEmpty().allMatch(name -> name.startsWith("WEB-INF/lib/"));
            assertThat(input.librariesComplete()).isFalse();
            assertThat(input.diagnostics()).singleElement().satisfies(diagnostic ->
                    assertThat(diagnostic.code()).isEqualTo("PROVIDED_LIBRARIES_SKIPPED"));
            // A Boot war from before Boot 2.3 still names its Boot version.
            assertThat(input.launcherManifest()).hasValueSatisfying(manifest -> assertThat(manifest).containsEntry("Spring-Boot-Version", "2.7.18"));
        }
    }

    /** Odd wars: nothing in WEB-INF/classes, no WEB-INF/lib, only web.xml, and things in WEB-INF/lib that aren't jars. */
    @Test
    void oddWars(@TempDir Path dir) {
        byte[] webXml = "<web-app/>".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] springCore = read(fixture.main().library("org.springframework", "spring-core").path());

        Path onlyWebXml = SyntheticArchives.zip(dir.resolve("only.war"), java.util.Map.of("WEB-INF/web.xml", webXml));
        try (Input input = Inputs.war(onlyWebXml)) {
            assertThat(input.sources()).singleElement().satisfies(source -> {
                assertThat(source.name()).isEqualTo("WEB-INF/classes");
                assertThat(source.classNames()).isEmpty();
                assertThat(source.resources()).isEmpty();
            });
            assertThat(input.librariesComplete()).isFalse();
            // Every answer about the application would be FALSE: the input says why.
            assertThat(input.diagnostics()).singleElement().satisfies(diagnostic -> {
                assertThat(diagnostic.code()).isEqualTo("NO_APPLICATION_CLASSES");
                assertThat(diagnostic.message()).isEqualTo("The war has no classes under WEB-INF/classes/");
            });
        }

        // A war whose classes sit outside WEB-INF/ (a jar renamed .war, say): a container wouldn't load them, and it says so.
        Path rootClasses = SyntheticArchives.zip(dir.resolve("root.war"), java.util.Map.of("a/B.class", new byte[] {1},
                "WEB-INF/web.xml", webXml));
        try (Input input = Inputs.war(rootClasses)) {
            assertThat(input.sources().getFirst().classNames()).isEmpty();
            assertThat(input.diagnostics()).singleElement().satisfies(diagnostic -> assertThat(diagnostic.message())
                    .isEqualTo("The war has no classes under WEB-INF/classes/, but has classes outside WEB-INF/, which a container doesn't load"));
        }

        Path emptyClasses = SyntheticArchives.zip(dir.resolve("empty.war"), java.util.Map.of("WEB-INF/classes/", new byte[0],
                "WEB-INF/lib/spring-core.jar", springCore));
        try (Input input = Inputs.war(emptyClasses)) {
            assertThat(input.sources().getFirst().classNames()).isEmpty();
            assertThat(input.sources(Origin.LIBRARY)).extracting(ClassSource::name).containsExactly("WEB-INF/lib/spring-core.jar");
        }

        Path noLib = SyntheticArchives.zip(dir.resolve("nolib.war"), java.util.Map.of("WEB-INF/classes/a/B.class", new byte[] {1},
                "WEB-INF/classes/a/b.properties", new byte[] {2}));
        try (Input input = Inputs.war(noLib)) {
            assertThat(input.sources()).singleElement().satisfies(source -> {
                assertThat(source.classNames()).containsExactly("a/B");
                assertThat(source.resources()).containsExactly("a/b.properties");
            });
        }

        // Only WEB-INF/lib/*.jar are libraries, as a container reads them: not a text file, a jar in a subdirectory,
        // or a directory named like a jar. A file named .jar that isn't a zip is a warning, and the rest still load.
        Path odd = SyntheticArchives.zip(dir.resolve("odd.war"), java.util.Map.of(
                "WEB-INF/lib/README.txt", webXml,
                "WEB-INF/lib/nested/inner.jar", springCore,
                "WEB-INF/lib/folder.jar/", new byte[0],
                "WEB-INF/lib/broken.jar", webXml,
                "WEB-INF/lib/spring-core.jar", springCore));
        try (Input input = Inputs.war(odd)) {
            assertThat(input.sources(Origin.LIBRARY)).extracting(ClassSource::name).containsExactly("WEB-INF/lib/spring-core.jar");
            assertThat(input.diagnostics()).filteredOn(diagnostic -> !diagnostic.code().equals("NO_APPLICATION_CLASSES")).singleElement().satisfies(diagnostic -> {
                assertThat(diagnostic.code()).isEqualTo("UNREADABLE_ARCHIVE");
                assertThat(diagnostic.at().render()).contains("WEB-INF/lib/broken.jar");
            });
        }
    }

    private static byte[] read(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
