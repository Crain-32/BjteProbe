package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonObject;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Running: scans in order, the banner, exit codes, output files, standard input and encoding. */
class MainTest {
    static final Fixture FIXTURE = Fixtures.named("boot-4.2");
    static final String CLASSES = FIXTURE.main().classes().getFirst().toString();
    static final String TYPES = "from type t where t.package == \"fixture.web\" and t.name == \"fixture.web.Greeting\" select t.name, t\n";

    @TempDir
    static Path shared;
    static Path boot42;
    static Path reactive;

    @TempDir
    Path dir;

    @BeforeAll
    static void classpaths() {
        boot42 = Cli.classpath(FIXTURE, "main", shared);
        reactive = Cli.classpath(FIXTURE, "reactive", shared);
    }

    @Test
    void oneSourcePrintsNoBanner() {
        Cli.Ran ran = Cli.run(dir, TYPES, "--sources", CLASSES);
        assertThat(ran.status()).isZero();
        assertThat(ran.out()).startsWith("from type t\n").doesNotContain("== main ==");
    }

    /** Each scan in --sources order, each after its banner; in jsonl every line carries its scan. */
    @Test
    void severalSourcesRunInOrderWithBanners() {
        String query = "with domain spring { exists bean b where b.name == \"greetingController\" }\n";
        Cli.Ran ran = Cli.run(dir, query, "--sources", reactive.toString(), boot42.toString());
        assertThat(ran.err()).isEmpty();
        assertThat(ran.out()).isEqualTo("""
                == boot-4.2-reactive ==
                exists bean b
                where b.name == "greetingController"
                -- FALSE, complete

                == boot-4.2 ==
                exists bean b
                where b.name == "greetingController"
                -- TRUE, complete
                diagnostic INFO STOPPED_AT_MATCH: exists stopped at its first TRUE row: the rows after it weren't read, so their \
                completeness and diagnostics aren't in this result @ -
                """);
        Cli.Ran jsonl = Cli.run(dir, query, "--sources", reactive.toString(), boot42.toString(), "--output-format", "jsonl");
        List<JsonObject> lines = JsonlGoldensTest.parse(jsonl.out());
        assertThat(lines).extracting(line -> line.get("scan").getAsString())
                .containsExactly("boot-4.2-reactive", "boot-4.2-reactive", "boot-4.2-reactive", "boot-4.2", "boot-4.2", "boot-4.2");
        assertThat(lines).extracting(line -> line.get("kind").getAsString())
                .containsExactly("statement", "row", "summary", "statement", "row", "summary");
    }

    @Test
    void aSyntaxErrorExitsOneBeforeAnyScanLoads() {
        Cli.write(dir.resolve("bad.query"), "from type t\nselect\n");
        Cli.Ran ran = Cli.run(dir, "", "--sources", "nowhere-but-checked-first", "--query-file", "bad.query");
        assertThat(ran.status()).isEqualTo(2); // a missing source is found first
        Cli.Ran text = Cli.run(dir, "", "--sources", CLASSES, "--query-file", "bad.query");
        assertThat(text.status()).isEqualTo(1);
        assertThat(text.out()).isEmpty();
        assertThat(text.err()).startsWith("bad.query:3:1: error ");
        Cli.Ran jsonl = Cli.run(dir, "", "--sources", CLASSES, "--query-file", "bad.query", "--output-format", "jsonl");
        assertThat(jsonl.status()).isEqualTo(1);
        JsonObject error = JsonlGoldensTest.parse(jsonl.out()).getFirst();
        assertThat(error.get("kind").getAsString()).isEqualTo("error");
        assertThat(error.get("severity").getAsString()).isEqualTo("error");
        assertThat(error.get("location").getAsString()).isEqualTo("bad.query:3:1");
        assertThat(error.has("scan")).isTrue();
        assertThat(error.get("scan").isJsonNull()).isTrue();
    }

    @Test
    void aCheckErrorExitsOneWithTheScan() {
        Cli.Ran ran = Cli.run(dir, "from nothing n select n\n", "--sources", CLASSES, "--output-format", "jsonl");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.err()).startsWith("<stdin>:1:6: error UNKNOWN_RELATION");
        JsonObject error = JsonlGoldensTest.parse(ran.out()).getFirst();
        assertThat(error.get("scan").getAsString()).isEqualTo("main");
        assertThat(error.get("code").getAsString()).isEqualTo("UNKNOWN_RELATION");
    }

    @Test
    void aTerminalOnStandardInputIsAUsageError() {
        Cli.Ran ran = Cli.run(new Main.Environment(dir, true), "", "--sources", CLASSES);
        assertThat(ran.status()).isEqualTo(2);
        assertThat(ran.err()).isEqualTo("bprobe: no query: give --query-file, or pipe the query to standard input (see bprobe --help)\n");
    }

    @Test
    void queryFileErrors() throws IOException {
        assertThat(Cli.run(dir, "", "--sources", CLASSES, "--query-file", "none.query").err())
                .isEqualTo("bprobe: --query-file: no such file: none.query (see bprobe --help)\n");
        assertThat(Cli.run(dir, "", "--sources", CLASSES, "--query-file", ".").err()).startsWith("bprobe: --query-file: . is a directory");
        Files.write(dir.resolve("latin1.query"), new byte[] {'f', 'r', 'o', 'm', ' ', (byte) 0xe9});
        Cli.Ran latin = Cli.run(dir, "", "--sources", CLASSES, "--query-file", "latin1.query");
        assertThat(latin.status()).isEqualTo(2);
        assertThat(latin.err()).startsWith("bprobe: latin1.query is not UTF-8 text");
        assertThat(Cli.run(dir, "", "--sources", CLASSES, "--path", "nowhere").err()).startsWith("bprobe: --path: no such directory: nowhere");
    }

    @Test
    void theOutputFile() {
        Cli.Ran ran = Cli.run(dir, TYPES, "--sources", CLASSES, "--output-file", "out/../result.txt");
        assertThat(ran.status()).isEqualTo(2); // out/ doesn't exist
        Cli.Ran written = Cli.run(dir, TYPES, "--sources", CLASSES, "--output-file", "result.txt");
        assertThat(written.status()).isZero();
        assertThat(written.out()).isEmpty();
        assertThat(Cli.read(dir.resolve("result.txt"))).isEqualTo(Cli.run(dir, TYPES, "--sources", CLASSES).out());
        // Errors go to stderr; in jsonl their lines go to the file too.
        Cli.Ran errors = Cli.run(dir, "from nothing n select n", "--sources", CLASSES, "--output-file", "errors.jsonl", "--output-format", "jsonl");
        assertThat(errors.status()).isEqualTo(1);
        assertThat(Cli.read(dir.resolve("errors.jsonl"))).contains("\"kind\":\"error\"");
    }

    /**
     * The output file must not be something the run reads: opening it truncates it, and a truncated .classpath read
     * afterwards would be an empty classes-only scan (0 beans, "complete"): a wrong answer.
     */
    @Test
    void theOutputFileIsNeverAnInput() {
        Path victim = Cli.write(dir.resolve("victim.classpath"), Cli.read(boot42));
        String beans = "with domain spring { exists bean b where b.name == \"greetingController\" }\n";
        Cli.Ran ran = Cli.run(dir, beans, "--sources", "victim.classpath", "--output-file", "victim.classpath");
        assertThat(ran.status()).isEqualTo(2);
        assertThat(ran.err()).startsWith("bprobe: --output-file: victim.classpath is ");
        assertThat(Cli.read(victim)).isEqualTo(Cli.read(boot42));
        Cli.write(dir.resolve("q.query"), beans);
        Cli.Ran query = Cli.run(dir, "", "--sources", CLASSES, "--query-file", "q.query", "--output-file", "./q.query");
        assertThat(query.status()).isEqualTo(2);
        assertThat(Cli.read(dir.resolve("q.query"))).isEqualTo(beans);
        Cli.Ran classes = Cli.run(dir, beans, "--sources", CLASSES, "--output-file", CLASSES);
        assertThat(classes.status()).isEqualTo(2);
    }

    @Test
    void anUnwritableOutputFileIsAnIoError() {
        Cli.write(dir.resolve("file"), "");
        Cli.Ran underAFile = Cli.run(dir, TYPES, "--sources", CLASSES, "--output-file", "file/out.txt");
        assertThat(underAFile.status()).isEqualTo(2);
        assertThat(underAFile.err()).startsWith("bprobe: --output-file: cannot write file/out.txt");
        Cli.Ran aDirectory = Cli.run(dir, TYPES, "--sources", CLASSES, "--output-file", ".");
        assertThat(aDirectory.status()).isEqualTo(2);
        assertThat(aDirectory.err()).startsWith("bprobe: --output-file: . is a directory");
        Cli.Ran missingParent = Cli.run(dir, TYPES, "--sources", CLASSES, "--output-file", "no/such/dir/out.txt");
        assertThat(missingParent.status()).isEqualTo(2);
        assertThat(missingParent.err()).startsWith("bprobe: --output-file: cannot write no/such/dir/out.txt: no such file");
    }

    /** Unicode and control characters in a value survive: text as UTF-8, and each jsonl line valid JSON. */
    @Test
    void encoding() {
        String odd = "é日本😀\u0001\u2028\u007f\u0085 \\t\\\"\\\\";
        String query = "from type t where t.name == \"" + odd + "\" select t.name\nexists type t where t.name == \"\uFEFF\"\n";
        Cli.Ran text = Cli.run(dir, "\uFEFF" + query, "--sources", CLASSES);
        assertThat(text.err()).isEmpty();
        assertThat(text.out()).contains("é日本😀");
        Cli.Ran jsonl = Cli.run(dir, query, "--sources", CLASSES, "--output-format", "jsonl");
        assertThat(jsonl.err()).isEmpty();
        List<JsonObject> lines = JsonlGoldensTest.parse(jsonl.out());
        assertThat(lines.getFirst().get("query").getAsString()).contains("é日本😀");
        assertThat(jsonl.out().lines().toList()).hasSameSizeAs(lines);
    }

    @Test
    void tuiWithoutATerminalIsAUsageError() {
        Cli.Ran ran = Cli.run(dir, "", "--tui");
        assertThat(ran.status()).isEqualTo(2);
        assertThat(ran.err()).contains("--tui");
    }

    /** --no-index is accepted: the one-shot command never indexes in the background. */
    @Test
    void noIndexChangesNothing() {
        assertThat(Cli.run(dir, TYPES, "--sources", CLASSES, "--no-index").out()).isEqualTo(Cli.run(dir, TYPES, "--sources", CLASSES).out());
    }
}
