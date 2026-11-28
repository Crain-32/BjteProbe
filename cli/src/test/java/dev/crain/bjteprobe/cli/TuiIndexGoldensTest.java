package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The TUI's background index changes no answer: every spring golden, run as the TUI runs it (through
 * {@link TuiScans}, on a scan whose call-site index was primed and shows {@code ready}, printed by {@link ScanRun}),
 * prints its golden, which is what the one-shot command, never indexing, prints ({@link GoldensTest}).
 */
class TuiIndexGoldensTest {
    @TempDir
    static Path classpaths;

    private static final TuiScans SCANS = new TuiScans(Optional.empty(), Optional.empty(), true);
    private static final Map<String, TuiScans.Entry> LOADED = new HashMap<>();

    @AfterAll
    static void close() {
        SCANS.close();
    }

    private static TuiScans.Entry ready(GoldensTest.Golden golden) {
        TuiScans.Entry entry = LOADED.computeIfAbsent(golden.scan(), name -> {
            Path classpath = golden.classpath(classpaths);
            return SCANS.add(Source.of(classpath.toString(), classpaths), classpath.toString());
        });
        entry.awaitLoad();
        for (var prime : entry.primes()) {
            try {
                assertThat(prime.await(5, java.util.concurrent.TimeUnit.MINUTES)).isTrue();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
        }
        assertThat(entry.status()).isEqualTo("ready");
        assertThat(entry.primes()).hasSize(1);
        return entry;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("dev.crain.bjteprobe.cli.GoldensTest#goldens")
    void primedEqualsTheGolden(GoldensTest.Golden golden) throws IOException {
        TuiScans.Entry scan = ready(golden);
        String name = golden.query() + ".query";
        QueryDocument document = QueryDocument.of(new dev.crain.bjteprobe.query.syntax.SourceText(name,
                Main.decode(Files.readAllBytes(GoldensTest.QUERIES.resolve(name)), name)), Optional.empty(), Optional.empty());
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int status = ScanRun.run(document, new QueryLibrary(GoldensTest.QUERIES, List.of()), List.of(scan), Arguments.Format.TEXT,
                Output.to(out, "test"), new PrintStream(err, true, StandardCharsets.UTF_8));
        assertThat(err.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(status).isZero();
        String expected = Files.readString(golden.file(), StandardCharsets.UTF_8);
        String actual = out.toString(StandardCharsets.UTF_8);
        if (GoldensTest.WITH_JAVA_APPENDIX.contains(golden.query())) {
            assertThat(expected).startsWith(actual + "\n");
        } else {
            assertThat(actual).isEqualTo(expected);
        }
    }
}
