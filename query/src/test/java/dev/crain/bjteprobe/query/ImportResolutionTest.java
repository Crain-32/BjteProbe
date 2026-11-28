package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.text.Library;
import dev.crain.bjteprobe.query.text.Parsed;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * The checker asks its {@link Library} for each import knowing which file writes it ({@code read(file, importer)}, the
 * importer being the id the library gave that file, empty for the document), and finds a cycle by the ids imports
 * resolve to, not by the names they write.
 */
class ImportResolutionTest {
    /**
     * Files in memory by path, resolved as bprobe resolves them: the importer's directory (q/ for the document), then
     * p1/. Every read is recorded as {@code importer -> id}.
     */
    static final class Directories implements Library {
        final Map<String, String> files;
        final List<String> reads = new ArrayList<>();

        Directories(Map<String, String> files) {
            this.files = files;
        }

        @Override
        public Optional<String> read(String file) {
            throw new AssertionError("the checker asks with the importer");
        }

        @Override
        public Optional<Source> read(String file, Optional<String> importer) {
            Path directory = importer.map(id -> Path.of(id).getParent()).orElse(Path.of("q"));
            for (Path candidate : List.of(directory.resolve(file).normalize(), Path.of("p1").resolve(file).normalize())) {
                String text = files.get(candidate.toString());
                if (text != null) {
                    reads.add(importer.orElse("<document>") + " -> " + candidate);
                    return Optional.of(new Source(candidate.toString(), text));
                }
            }
            return Optional.empty();
        }
    }

    private static List<Problem> check(String text, Library library) {
        Parsed parsed = Queries.parse("q/main.query", text);
        assertThat(parsed.problems()).isEmpty();
        Checker.Checked checked = Queries.check(parsed, Schema.installed(), Optional.empty(), library);
        return checked.problems();
    }

    private static final String FOUND = "def found() = from item i select i\n";
    private static final String OTHER = "def other() = from item i select i\n";

    /**
     * The shadowing case: q/main.query imports lib.query from p1; p1/lib.query imports deeper.query, which both q/ and
     * p1/ have. p1/deeper.query, beside its importer, wins; with one set of directories at every depth, q/deeper.query
     * would shadow it.
     */
    @Test
    void aNestedImportResolvesBesideItsImporter() {
        Directories library = new Directories(Map.of(
                "p1/lib.query", "import def found from \"deeper.query\"\ndef marked() = from found() i select i\n",
                "p1/deeper.query", FOUND,
                "q/deeper.query", OTHER));
        assertThat(check("import def marked from \"lib.query\"\nfrom marked() i select i\n", library)).isEmpty();
        assertThat(library.reads).containsExactly("<document> -> p1/lib.query", "p1/lib.query -> p1/deeper.query");
    }

    /** When the importer's directory lacks the file, the next directory (p1/) has it. */
    @Test
    void thenTheOtherDirectories() {
        Directories library = new Directories(Map.of(
                "q/sub/lib.query", "import def found from \"deeper.query\"\ndef marked() = from found() i select i\n",
                "p1/deeper.query", FOUND,
                "q/deeper.query", OTHER));
        assertThat(check("import def marked from \"sub/lib.query\"\nfrom marked() i select i\n", library)).isEmpty();
        assertThat(library.reads).containsExactly("<document> -> q/sub/lib.query", "q/sub/lib.query -> p1/deeper.query");
    }

    /** a/x.query imports ../b/y.query, which imports ../a/x.query: a cycle, named as the imports wrote it. */
    @Test
    void aCycleThroughRelativePaths() {
        Directories library = new Directories(Map.of(
                "q/a/x.query", "import def y from \"../b/y.query\"\ndef x() = from y() i select i\n",
                "q/b/y.query", "import def x from \"../a/x.query\"\ndef y() = from x() i select i\n"));
        List<Problem> problems = check("import def x from \"a/x.query\"\n", library);
        assertThat(problems).extracting(Problem::code).containsExactly("IMPORTED_ERRORS");
        assertThat(problems.getFirst().message()).contains("IMPORT_CYCLE", "../a/x.query imports itself, through a/x.query > ../b/y.query");
    }

    /** The same import string in two directories names two files, which is no cycle (imports are compared by file, not by name). */
    @Test
    void oneNameInTwoDirectoriesIsNoCycle() {
        Directories library = new Directories(Map.of(
                "q/x/a.query", "import def deeper from \"x/a.query\"\ndef a() = from deeper() i select i\n",
                "q/x/x/a.query", "def deeper() = from item i select i\n"));
        assertThat(check("import def a from \"x/a.query\"\nfrom a() i select i\n", library)).isEmpty();
        assertThat(library.reads).containsExactly("<document> -> q/x/a.query", "q/x/a.query -> q/x/x/a.query");
    }

    /** A library with only read(String) (a lambda) resolves every import alike, and its ids are the names written. */
    @Test
    void aLibraryOfNamesKeysCyclesByName() {
        Library names = file -> Optional.ofNullable(Map.of(
                "a.query", "import def b from \"b.query\"\ndef a() = from item i select i\n",
                "b.query", "import def a from \"a.query\"\ndef b() = from item i select i\n").get(file));
        assertThat(names.read("a.query", Optional.of("b.query"))).hasValueSatisfying(source -> assertThat(source.id()).isEqualTo("a.query"));
        List<Problem> problems = check("import def a from \"a.query\"\n", names);
        assertThat(problems).extracting(Problem::code).containsExactly("IMPORTED_ERRORS");
        assertThat(problems.getFirst().message()).contains("a.query imports itself, through a.query > b.query");
    }
}
