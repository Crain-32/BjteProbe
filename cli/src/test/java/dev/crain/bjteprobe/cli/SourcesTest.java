package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import dev.crain.bjteprobe.testkit.SyntheticArchives;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What a --sources path is, and the scan it names. */
class SourcesTest {
    static final Fixture FIXTURE = Fixtures.named("boot-4.2");
    static final String BEANS = "with domain spring { from bean b where b.name == \"greetingController\" select b.name }";

    @TempDir
    Path dir;

    @Test
    void aBootJarBringsItsLibraries() {
        Path jar = SyntheticArchives.bootArchive(FIXTURE, FIXTURE.main(), SyntheticArchives.Layout.LAUNCH_JAR, dir);
        Path renamed = rename(jar, "employee-service.jar");
        Source source = Source.of(renamed.toString(), dir);
        assertThat(source.kind()).isEqualTo(Source.Kind.BOOT_ARCHIVE);
        assertThat(source.name()).isEqualTo("employee-service");
        try (LoadedScan scan = source.load()) {
            assertThat(scan.input().librariesComplete()).isTrue();
            assertThat(scan.scan().name()).isEqualTo("employee-service");
        }
        Cli.Ran ran = Cli.run(dir, BEANS, "--sources", "employee-service.jar");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.out()).contains("-- 1 row, complete: b.name", "\"greetingController\"");
    }

    /** A Boot jar from before Boot 2.3 has no classpath.idx; it is still a Boot jar (BOOT-INF/), read in name order. */
    @Test
    void aBootJarWithoutAnIndexIsStillOne() {
        Path jar = SyntheticArchives.bootArchive(FIXTURE, FIXTURE.main(), SyntheticArchives.Layout.CLASSIC_JAR, dir, SyntheticArchives.Option.NO_INDEX);
        assertThat(Source.of(jar.toString(), dir).kind()).isEqualTo(Source.Kind.BOOT_ARCHIVE);
    }

    @Test
    void aBootWarWithItsIndex() {
        Path war = SyntheticArchives.bootArchive(FIXTURE, FIXTURE.main(), SyntheticArchives.Layout.WAR, dir);
        Source source = Source.of(war.toString(), dir);
        assertThat(source.kind()).isEqualTo(Source.Kind.BOOT_ARCHIVE);
        assertThat(source.name()).isEqualTo("boot-4.2-war");
        Cli.Ran ran = Cli.run(dir, BEANS, "--sources", war.toString());
        assertThat(ran.status()).isZero();
        assertThat(ran.out()).contains("\"greetingController\"");
    }

    /** The container's jars: a plain war leaves them out, and the container brings its own. */
    static boolean notTheContainers(Fixture.Library library) {
        return !library.artifact().startsWith("tomcat-embed");
    }

    static final String SERVLET = "with domain spring { exists webApplicationType w where w.type == \"SERVLET\" }";

    /**
     * A war without WEB-INF/classpath.idx is read with Inputs.war, WEB-INF/classes and WEB-INF/lib with the libraries
     * incomplete. Its classes are found, and what the container's missing jars decide (the servlet API, so whether Boot
     * deduces a servlet application) is UNKNOWN, where the same libraries claimed complete would say FALSE.
     */
    @Test
    void aWarWithoutAnIndexIsReadWithItsLibrariesIncomplete() {
        Path war = SyntheticArchives.plainWar(FIXTURE.main(), dir.resolve("shop.war"), SourcesTest::notTheContainers);
        Source source = Source.of("shop.war", dir);
        assertThat(source.kind()).isEqualTo(Source.Kind.WAR);
        assertThat(source.name()).isEqualTo("shop");
        try (LoadedScan scan = source.load()) {
            assertThat(scan.input().librariesComplete()).isFalse();
            assertThat(scan.platform().version(dev.crain.bjteprobe.spring.platform.SpringComponents.SPRING_BOOT))
                    .hasValueSatisfying(version -> assertThat(version.toString()).isEqualTo("4.2.0"));
        }
        Cli.Ran beans = Cli.run(dir, BEANS, "--sources", war.toString());
        assertThat(beans.status()).isZero();
        assertThat(beans.err()).isEmpty();
        assertThat(beans.out()).contains("-- 1 row, complete: b.name", "\"greetingController\"");
        Cli.Ran types = Cli.run(dir, "exists type t where t.name == \"fixture.web.GreetingController\"\n", "--sources", "shop.war");
        assertThat(types.out()).contains("-- TRUE");

        Cli.Ran servlet = Cli.run(dir, SERVLET, "--sources", "shop.war");
        assertThat(servlet.status()).isZero();
        assertThat(servlet.out()).contains("-- UNKNOWN", "Servlet maybe present");
        // The same classes and libraries, claimed complete, say FALSE: the container's jars are what decides.
        Path complete = Cli.write(dir.resolve("claimed.classpath"), String.join("\n",
                FIXTURE.main().classes().stream().map(classes -> "classes=" + classes).toList()) + "\nresources=" + FIXTURE.main().resources() + "\n"
                + String.join("\n", FIXTURE.main().jars().stream().filter(SourcesTest::notTheContainers).map(library -> "lib=" + library.path()).toList()) + "\n");
        assertThat(Cli.run(dir, SERVLET, "--sources", complete.toString()).out()).contains("-- FALSE");
    }

    /** A Boot war from before Boot 2.3 has no classpath.idx either: read as a deployed war, without its lib-provided. */
    @Test
    void aBootWarWithoutAnIndexIsReadAsAWar() {
        Path war = SyntheticArchives.bootArchive(FIXTURE, FIXTURE.main(), SyntheticArchives.Layout.WAR, dir, SyntheticArchives.Option.NO_INDEX);
        Source source = Source.of(war.toString(), dir);
        assertThat(source.kind()).isEqualTo(Source.Kind.WAR);
        try (LoadedScan scan = source.load()) {
            assertThat(scan.input().librariesComplete()).isFalse();
            assertThat(scan.input().diagnostics()).extracting(dev.crain.bjteprobe.core.Diagnostic::code).containsExactly("PROVIDED_LIBRARIES_SKIPPED");
        }
        Cli.Ran ran = Cli.run(dir, BEANS, "--sources", war.toString());
        assertThat(ran.status()).isZero();
        assertThat(ran.out()).contains("\"greetingController\"");
    }

    /** Odd wars load and run: only web.xml, an empty WEB-INF/classes, no WEB-INF/lib, and WEB-INF/lib holding no jars. */
    @Test
    void oddWarsRun() {
        byte[] text = "x".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        java.util.Map<String, java.util.Map<String, byte[]>> wars = java.util.Map.of(
                "only.war", java.util.Map.of("WEB-INF/web.xml", text),
                "empty.war", java.util.Map.of("WEB-INF/classes/", new byte[0], "WEB-INF/lib/", new byte[0]),
                "odd.war", java.util.Map.of("WEB-INF/lib/README.txt", text, "WEB-INF/lib/nested/", new byte[0], "WEB-INF/lib/broken.jar", text));
        for (var war : wars.entrySet()) {
            SyntheticArchives.zip(dir.resolve(war.getKey()), war.getValue());
            assertThat(Source.of(war.getKey(), dir).kind()).as(war.getKey()).isEqualTo(Source.Kind.WAR);
            Cli.Ran ran = Cli.run(dir, "exists type t where t.name == \"fixture.web.GreetingController\"\n", "--sources", war.getKey());
            assertThat(ran.status()).as(war.getKey()).isZero();
            assertThat(ran.err()).as(war.getKey()).isEmpty();
            assertThat(ran.out()).as(war.getKey()).contains("-- FALSE");
        }
        Path noLib = SyntheticArchives.plainWar(FIXTURE.main(), dir.resolve("nolib.war"), library -> false);
        Cli.Ran ran = Cli.run(dir, BEANS, "--sources", noLib.toString());
        assertThat(ran.status()).isZero();
        assertThat(ran.out()).contains("\"greetingController\"");
    }

    /** A plain jar and a directory are classes only: their libraries are unknown. */
    @Test
    void aPlainJarOrADirectoryIsClassesOnly() throws IOException {
        Path classes = FIXTURE.main().classes().getFirst();
        Path jar = dir.resolve("app.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(jar)); Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                zip.putNextEntry(new ZipEntry(classes.relativize(file).toString().replace('\\', '/')));
                zip.write(Files.readAllBytes(file));
                zip.closeEntry();
            }
        }
        for (Path path : List.of(jar, classes)) {
            Source source = Source.of(path.toString(), dir);
            assertThat(source.kind()).isEqualTo(Source.Kind.CLASSES);
            try (LoadedScan scan = source.load()) {
                assertThat(scan.input().librariesComplete()).isFalse();
            }
        }
        // A jar that merely holds something under WEB-INF/ (web resources) isn't a war: its classes are at its root.
        Path withWebInf = dir.resolve("webres.jar");
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(withWebInf)); Stream<Path> files = Files.walk(classes)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                zip.putNextEntry(new ZipEntry(classes.relativize(file).toString().replace('\\', '/')));
                zip.write(Files.readAllBytes(file));
                zip.closeEntry();
            }
            zip.putNextEntry(new ZipEntry("WEB-INF/resources/readme.txt"));
            zip.write(new byte[] {'x'});
            zip.closeEntry();
        }
        assertThat(Source.of(withWebInf.toString(), dir).kind()).isEqualTo(Source.Kind.CLASSES);
        assertThat(Cli.run(dir, BEANS, "--sources", "webres.jar").out()).contains("\"greetingController\"");
        assertThat(Source.of(jar.toString(), dir).name()).isEqualTo("app");
        assertThat(Source.of(classes.toString(), dir).name()).isEqualTo("main");
        Cli.Ran ran = Cli.run(dir, BEANS, "--sources", "app.jar");
        assertThat(ran.status()).isZero();
        assertThat(ran.out()).contains("\"greetingController\"");
    }

    @Test
    void aMissingPathOrNoArchiveIsAUsageError() throws IOException {
        Cli.Ran missing = Cli.run(dir, BEANS, "--sources", "nowhere.jar");
        assertThat(missing.status()).isEqualTo(2);
        assertThat(missing.err()).isEqualTo("bprobe: --sources: no such file or directory: nowhere.jar (see bprobe --help)\n");
        Files.writeString(dir.resolve("notes.txt"), "not a jar");
        Cli.Ran text = Cli.run(dir, BEANS, "--sources", "notes.txt");
        assertThat(text.status()).isEqualTo(2);
        assertThat(text.err()).startsWith("bprobe: --sources: notes.txt is not a directory, a .classpath file or a jar");
    }

    @Test
    void twoSourcesWithOneStemAreAUsageError() {
        Path one = Cli.classpath(FIXTURE, "main", dir.resolve("a"));
        Path two = Cli.classpath(FIXTURE, "main", dir.resolve("b"));
        Cli.Ran ran = Cli.run(dir, BEANS, "--sources", one.toString(), two.toString());
        assertThat(ran.status()).isEqualTo(2);
        assertThat(ran.err()).contains("would both be the scan 'boot-4.2'");
    }

    /** The root directory has no segments to name it by, and still gets a name rather than an internal error. */
    @Test
    void theRootDirectoryCanBeNamed() {
        assertThat(ClasspathFile.application(dev.crain.bjteprobe.classfile.Inputs.builder(), Path.of("/"))).isNotNull();
        assertThat(Source.of("/", dir).kind()).isEqualTo(Source.Kind.CLASSES);
    }

    @Test
    void stems() {
        assertThat(Source.stem("employee-service.jar")).isEqualTo("employee-service");
        assertThat(Source.stem("boot-4.2.classpath")).isEqualTo("boot-4.2");
        assertThat(Source.stem("app.tar.jar")).isEqualTo("app.tar");
        assertThat(Source.stem(".classpath")).isEqualTo(".classpath");
        assertThat(Source.stem("noext")).isEqualTo("noext");
    }

    private static Path rename(Path file, String name) {
        try {
            return Files.move(file, file.resolveSibling(name));
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }
}
