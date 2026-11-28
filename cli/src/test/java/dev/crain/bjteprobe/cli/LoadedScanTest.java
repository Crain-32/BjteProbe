package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.classfile.ClassFileTypeReferences;
import dev.crain.bjteprobe.code.input.Input;
import dev.crain.bjteprobe.code.input.PlatformDetector;
import dev.crain.bjteprobe.code.input.PlatformDetectors;
import dev.crain.bjteprobe.core.Platform;
import dev.crain.bjteprobe.spring.platform.SpringPlatform;
import dev.crain.bjteprobe.spring.platform.SpringPlatformDetector;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.ServiceLoader;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The scan loader is the cli's, and takes its platform from the engine's {@link PlatformDetector} SPI, which spring
 * fills: the cli names no domain.
 */
class LoadedScanTest {
    static final Fixture FIXTURE = Fixtures.named("boot-4.2");

    @TempDir
    Path dir;

    @Test
    void springsDetectorIsFoundWithServiceLoader() {
        assertThat(ServiceLoader.load(PlatformDetector.class).stream().map(provider -> provider.type().getName()))
                .contains(SpringPlatformDetector.class.getName());
        assertThat(PlatformDetectors.installed()).hasExactlyElementsOfTypes(SpringPlatformDetector.class);
    }

    /** The platform LoadedScan gets through the SPI is SpringPlatform.detect's, with libraries and without. */
    @Test
    void theLoadersPlatformIsSpringPlatformsDetect() {
        Path classpath = Cli.classpath(FIXTURE, "main", dir);
        for (Source source : List.of(Source.of(classpath.toString(), dir), Source.of(FIXTURE.main().classes().getFirst().toString(), dir))) {
            try (LoadedScan loaded = source.load(); Input again = source.open()) {
                Platform expected = SpringPlatform.detect(again, ClassFileTypeReferences.of(again));
                Platform actual = loaded.platform();
                assertThat(actual.components()).isEqualTo(expected.components()).isNotEmpty();
                assertThat(actual.librariesComplete()).isEqualTo(expected.librariesComplete());
                assertThat(actual.diagnostics()).isEqualTo(expected.diagnostics());
                for (String name : List.of("fixture.web.GreetingController", "org.springframework.web.bind.annotation.RestController",
                        "jakarta.servlet.Filter", "com.example.Nowhere", "java.lang.String")) {
                    assertThat(actual.classPresent(name)).as(name).isEqualTo(expected.classPresent(name));
                }
            }
        }
    }

    /** The executable's merged services list the detector too (it concatenates every module's services files). */
    @Test
    void theExecutableListsTheDetector() throws IOException {
        try (ZipFile zip = new ZipFile(ExecutableTest.EXECUTABLE.toFile())) {
            ZipEntry entry = zip.getEntry("META-INF/services/" + PlatformDetector.class.getName());
            assertThat(entry).isNotNull();
            try (InputStream in = zip.getInputStream(entry)) {
                List<String> listed = new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().map(String::strip)
                        .filter(line -> !line.isEmpty()).toList();
                assertThat(listed).containsExactlyInAnyOrderElementsOf(
                        ServiceLoader.load(PlatformDetector.class).stream().map(provider -> provider.type().getName()).toList());
            }
        }
    }

    /** The cli's main code doesn't import or call spring's platform detection (its javadoc may name it). */
    @Test
    void theCliDoesNotNameSpringPlatform() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                assertThat(Files.readAllLines(file)).as(file.toString()).noneMatch(line -> line.startsWith("import") && line.contains(".spring.platform."))
                        .noneMatch(line -> line.contains("SpringPlatform.detect("));
            }
        }
    }
}
