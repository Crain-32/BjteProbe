package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every spring golden query in each fixture generation, run through {@link Main#run} with {@code --output-format text}
 * on a {@code .classpath} named after the golden's scan ({@code boot-4.2.classpath} → scan {@code boot-4.2}), prints
 * its golden byte for byte.
 */
class GoldensTest {
    static final Path QUERIES = Path.of(System.getProperty("bprobe.springQueries"));
    static final Path GOLDENS = Path.of(System.getProperty("bprobe.springGoldens"));

    /**
     * Goldens that hold more than the query file's output: AutoConfigRegistrationsTest appends, after a blank line, a
     * listing it builds in Java (the library registrations it counts). For these the CLI's output is the golden's
     * first part, exactly, up to that line break.
     */
    static final Set<String> WITH_JAVA_APPENDIX = Set.of("autoconfig");

    @TempDir
    static Path classpaths;

    /** One golden: {@code queries/<query>/<scan>.txt}, which {@code <query>.query} on the scan {@code <scan>} prints. */
    record Golden(String query, String scan, Fixture fixture, String sourceSet, Path file) {
        @Override
        public String toString() {
            return query + " on " + scan;
        }

        Path classpath(Path dir) {
            Path file = dir.resolve(scan + ".classpath");
            return Files.exists(file) ? file : Cli.classpath(fixture, sourceSet, dir);
        }
    }

    static Stream<Golden> goldens() {
        try (Stream<Path> files = Files.walk(GOLDENS)) {
            return files.filter(file -> file.toString().endsWith(".txt")).sorted().map(GoldensTest::golden).toList().stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static Golden golden(Path file) {
        String query = file.getParent().getFileName().toString();
        String scan = file.getFileName().toString().replaceFirst("\\.txt$", "");
        for (Fixture fixture : Fixtures.all()) {
            if (scan.equals(fixture.name())) {
                return new Golden(query, scan, fixture, "main", file);
            }
            if (scan.startsWith(fixture.name() + "-")) {
                return new Golden(query, scan, fixture, scan.substring(fixture.name().length() + 1), file);
            }
        }
        throw new IllegalStateException("No fixture scan is named " + scan + " (" + file + ")");
    }

    /** Every golden counts: each query file has one per fixture generation, and every golden has a query file. */
    @Test
    void everyGoldenIsRun() {
        List<Golden> all = goldens().toList();
        assertThat(all).hasSizeGreaterThanOrEqualTo(20 * Fixtures.all().size());
        assertThat(all).allSatisfy(golden -> assertThat(QUERIES.resolve(golden.query() + ".query")).exists());
        for (Fixture fixture : Fixtures.all()) {
            try (Stream<Path> queries = Files.list(QUERIES)) {
                queries.map(query -> query.getFileName().toString().replaceFirst("\\.query$", ""))
                        .forEach(query -> assertThat(all).as(query + " on " + fixture)
                                .anyMatch(golden -> golden.query().equals(query) && golden.scan().equals(fixture.name())));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("goldens")
    void textEqualsTheGolden(Golden golden) throws IOException {
        Path source = golden.classpath(classpaths);
        // Run from the queries directory, so the file's name in warnings is the golden's (flow.query:7:6: ...).
        Cli.Ran ran = Cli.run(QUERIES, "", "--sources", source.toString(), "--query-file", golden.query() + ".query", "--output-format", "text");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.status()).isZero();
        byte[] expected = Files.readAllBytes(golden.file());
        byte[] actual = ran.out().getBytes(StandardCharsets.UTF_8);
        if (WITH_JAVA_APPENDIX.contains(golden.query())) {
            String text = new String(expected, StandardCharsets.UTF_8);
            assertThat(text).startsWith(ran.out() + "\n");
            assertThat(text.substring(ran.out().length() + 1)).startsWith("strategies ");
        } else {
            assertThat(new String(actual, StandardCharsets.UTF_8)).isEqualTo(new String(expected, StandardCharsets.UTF_8));
            assertThat(actual).isEqualTo(expected);
        }
    }
}
