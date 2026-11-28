package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.testkit.Fixtures;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code import def a from "f.query"} resolves relative to the importing file's directory (for the query, the query
 * file's directory, or the working directory for standard input), then each {@code --path} directory in order. A
 * missing file and a cycle are the engine's errors; a cycle is found by the file an import resolves to.
 */
class LibraryTest {
    /** A classes-only scan of fixture.web: fixture.web.Greeting is there, fixture.web.Nope isn't. */
    static final String CLASSES = Fixtures.named("boot-4.2").main().classes().getFirst().toString();

    static final String MAIN = "import def marked from \"lib.query\"\nexists type t where marked()\n";

    @TempDir
    Path dir;

    /** A definition that is TRUE in the copy that names a class the scan has. */
    private Path lib(Path at, boolean found) {
        return Cli.write(at.resolve("lib.query"), "def marked() = exists type t where t.name == \"fixture.web." + (found ? "Greeting" : "Nope") + "\"\n");
    }

    private Cli.Ran run(Path cwd, String stdin, String... args) {
        String[] all = new String[args.length + 2];
        all[0] = "--sources";
        all[1] = CLASSES;
        System.arraycopy(args, 0, all, 2, args.length);
        return Cli.run(cwd, stdin, all);
    }

    @Test
    void theQueryFilesDirectoryComesFirst() {
        Cli.write(dir.resolve("q/main.query"), MAIN);
        lib(dir.resolve("q"), true);
        lib(dir.resolve("p1"), false);
        Cli.Ran ran = run(dir, "", "--query-file", "q/main.query", "--path", "p1");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.out()).contains("-- TRUE");
    }

    @Test
    void thenEachPathInOrder() {
        Cli.write(dir.resolve("q/main.query"), MAIN);
        lib(dir.resolve("p1"), true);
        lib(dir.resolve("p2"), false);
        assertThat(run(dir, "", "--query-file", "q/main.query", "--path", "p1", "--path", "p2").out()).contains("-- TRUE");
        assertThat(run(dir, "", "--query-file", "q/main.query", "--path", "p2", "--path", "p1").out()).contains("-- FALSE");
    }

    /**
     * lib.query (in p1) imports from deeper.query (in p2): p1, the importer's directory, lacks it, so the --path
     * directories are searched in order.
     */
    @Test
    void nestedImports() {
        Cli.write(dir.resolve("q/main.query"), MAIN);
        Cli.write(dir.resolve("p1/lib.query"), "import def found from \"deeper.query\"\ndef marked() = exists type t where found(t)\n");
        Cli.write(dir.resolve("p2/deeper.query"), "def found(t: Type) = exists type u where u == t and u.name == \"fixture.web.Greeting\"\n");
        Cli.Ran ran = run(dir, "", "--query-file", "q/main.query", "--path", "p1", "--path", "p2");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.status()).isZero();
        assertThat(ran.out()).contains("-- TRUE");
    }

    /** A definition that is TRUE in the copy that names a class the scan has, in {@code deeper.query}. */
    private Path deeper(Path at, boolean found) {
        return Cli.write(at.resolve("deeper.query"), "def found(t: Type) = exists type u where u == t and u.name == \"fixture.web."
                + (found ? "Greeting" : "Nope") + "\"\n");
    }

    private static final String LIB_IMPORTING_DEEPER = "import def found from \"deeper.query\"\ndef marked() = exists type t where found(t)\n";

    /**
     * The shadowing case: q/main.query imports lib.query from --path p1, and p1/lib.query imports deeper.query, which
     * both q/ and p1/ have. p1/deeper.query, beside the file that imports it, wins; with one set of directories at
     * every depth, q/deeper.query would shadow it.
     */
    @Test
    void aNestedImportResolvesBesideItsImporterFirst() {
        Cli.write(dir.resolve("q/main.query"), MAIN);
        Cli.write(dir.resolve("p1/lib.query"), LIB_IMPORTING_DEEPER);
        deeper(dir.resolve("p1"), true);
        deeper(dir.resolve("q"), false);
        Cli.Ran ran = run(dir, "", "--query-file", "q/main.query", "--path", "p1");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.out()).contains("-- TRUE");
    }

    /** A nested import doesn't search the query file's directory: only the importer's, then each --path. */
    @Test
    void aNestedImportDoesNotSearchTheQueryFilesDirectory() {
        Cli.write(dir.resolve("q/main.query"), MAIN);
        Cli.write(dir.resolve("p1/lib.query"), LIB_IMPORTING_DEEPER);
        deeper(dir.resolve("q"), true);
        Cli.Ran ran = run(dir, "", "--query-file", "q/main.query", "--path", "p1");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.err()).startsWith("q/main.query:1:1: error IMPORTED_ERRORS: lib.query has errors")
                .contains("UNKNOWN_FILE: There is no query file deeper.query");
        // With q on --path too, it is found there.
        assertThat(run(dir, "", "--query-file", "q/main.query", "--path", "p1", "--path", "q").out()).contains("-- TRUE");
    }

    /** A relative import resolves against its importer's directory: q/main.query -> q/lib/a.query -> q/shared/b.query. */
    @Test
    void relativeImportsChain() {
        Cli.write(dir.resolve("q/main.query"), "import def marked from \"lib/a.query\"\nexists type t where marked()\n");
        Cli.write(dir.resolve("q/lib/a.query"), "import def found from \"../shared/deeper.query\"\ndef marked() = exists type t where found(t)\n");
        deeper(dir.resolve("q/shared"), true);
        Cli.Ran ran = run(dir, "", "--query-file", "q/main.query");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.out()).contains("-- TRUE");
    }

    /** a/x.query imports ../b/y.query, which imports ../a/x.query: a cycle by the files, named as the imports wrote them. */
    @Test
    void aCycleThroughRelativePaths() {
        Cli.write(dir.resolve("main.query"), "import def x from \"a/x.query\"\nexists type t where x()\n");
        Cli.write(dir.resolve("a/x.query"), "import def y from \"../b/y.query\"\ndef x() = exists type t where y()\n");
        Cli.write(dir.resolve("b/y.query"), "import def x from \"../a/x.query\"\ndef y() = exists type t where x()\n");
        Cli.Ran ran = run(dir, "", "--query-file", "main.query");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.err()).contains("IMPORT_CYCLE", "../a/x.query imports itself, through a/x.query > ../b/y.query");
    }

    /** Two files with one import string, in different directories, are two files: no cycle (by name, they would be one). */
    @Test
    void oneNameInTwoDirectoriesIsNoCycle() {
        Cli.write(dir.resolve("main.query"), "import def marked from \"x/a.query\"\nexists type t where marked()\n");
        Cli.write(dir.resolve("x/a.query"), "import def found from \"x/a.query\"\ndef marked() = exists type t where found(t)\n");
        Cli.write(dir.resolve("x/x/a.query"), "def found(t: Type) = exists type u where u == t and u.name == \"fixture.web.Greeting\"\n");
        Cli.Ran ran = run(dir, "", "--query-file", "main.query");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.out()).contains("-- TRUE");
    }

    /** One file reached by two names (a symbolic link) is one file: importing itself through the link is a cycle. */
    @Test
    void aCycleThroughALinkIsACycle() throws Exception {
        Cli.write(dir.resolve("main.query"), "import def x from \"a/x.query\"\nexists type t where x()\n");
        Cli.write(dir.resolve("a/x.query"), "import def x from \"l/x.query\"\ndef x() = exists type t where x()\n");
        Files.createSymbolicLink(dir.resolve("a/l"), Path.of("."));
        Cli.Ran ran = run(dir, "", "--query-file", "main.query");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.err()).contains("IMPORT_CYCLE", "l/x.query imports itself, through a/x.query");
    }

    /**
     * {@code link/..} after a link to a directory is the link target's parent, as the file system says, not the link's
     * directory (a path normalised as text would read q/x.query, or fail with exit 2 where there is none).
     */
    @Test
    void dotDotAfterALinkIsTheTargetsParent() throws Exception {
        Cli.write(dir.resolve("q/main.query"), "import def found from \"link/../x.query\"\nexists type t where found()\n");
        Cli.write(dir.resolve("real/x.query"), "def found() = exists type t where t.name == \"fixture.web.Greeting\"\n");
        Files.createDirectories(dir.resolve("real/inner"));
        Files.createSymbolicLink(dir.resolve("q/link"), dir.resolve("real/inner"));
        Cli.Ran ran = run(dir, "", "--query-file", "q/main.query");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.out()).contains("-- TRUE");
        // A q/x.query that the text would name changes nothing.
        Cli.write(dir.resolve("q/x.query"), "def found() = exists type t where t.name == \"fixture.web.Nope\"\n");
        assertThat(run(dir, "", "--query-file", "q/main.query").out()).contains("-- TRUE");
    }

    /** resolve(file, importer) is what the checker's reads resolve: the TUI's defs list can show nested imports by it. */
    @Test
    void resolveWithAnImporter() throws Exception {
        Path lib = Cli.write(dir.resolve("p1/lib.query"), LIB_IMPORTING_DEEPER);
        Path p1 = deeper(dir.resolve("p1"), true);
        Path q = deeper(dir.resolve("q"), false);
        QueryLibrary library = new QueryLibrary(dir.resolve("q"), List.of(dir.resolve("p1")));
        assertThat(library.resolve("deeper.query")).contains(q.toAbsolutePath().normalize());
        assertThat(library.resolve("deeper.query", Optional.empty())).contains(q.toAbsolutePath().normalize());
        String id = library.read("lib.query", Optional.empty()).orElseThrow().id();
        assertThat(Path.of(id)).isEqualTo(lib.toRealPath());
        assertThat(library.resolve("deeper.query", Optional.of(id))).contains(p1.toRealPath());
        assertThat(library.read("deeper.query", Optional.of(id)).orElseThrow().text()).contains("Greeting");
        assertThat(library.read("deeper.query")).hasValueSatisfying(text -> assertThat(text).contains("Nope"));
        assertThat(library.resolve("nowhere.query", Optional.of(id))).isEmpty();
    }

    @Test
    void aMissingFileIsTheEnginesError() {
        Cli.write(dir.resolve("q/main.query"), MAIN);
        Cli.write(dir.resolve("p1/other.query"), "");
        Cli.Ran ran = run(dir, "", "--query-file", "q/main.query", "--path", "p1");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.out()).isEmpty();
        assertThat(ran.err()).startsWith("q/main.query:1:1: error UNKNOWN_FILE: There is no query file lib.query\n");
    }

    /** main imports a.query (in p1), which imports b.query (in p2), which imports a.query again. */
    @Test
    void aCycleAcrossPathsIsTheEnginesError() {
        Cli.write(dir.resolve("main.query"), "import def a from \"a.query\"\nexists type t where a()\n");
        Cli.write(dir.resolve("p1/a.query"), "import def b from \"b.query\"\ndef a() = exists type t where b()\n");
        Cli.write(dir.resolve("p2/b.query"), "import def a from \"a.query\"\ndef b() = exists type t where a()\n");
        Cli.Ran ran = run(dir, "", "--query-file", "main.query", "--path", "p1", "--path", "p2", "--output-format", "jsonl");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.err()).contains("IMPORT_CYCLE", "a.query imports itself, through a.query > b.query");
        assertThat(ran.out()).contains("\"kind\":\"error\"", "\"location\":\"main.query:1:1\"");
    }

    /** From standard input, the working directory comes first. */
    @Test
    void standardInputResolvesFromTheWorkingDirectory() {
        lib(dir, true);
        lib(dir.resolve("p1"), false);
        Cli.Ran ran = run(dir, MAIN, "--path", "p1");
        assertThat(ran.err()).isEmpty();
        assertThat(ran.out()).contains("-- TRUE");
        Cli.Ran missing = run(dir.resolve("p1").resolve(".."), MAIN.replace("lib.query", "other.query"));
        assertThat(missing.err()).startsWith("<stdin>:1:1: error UNKNOWN_FILE");
    }

    /** Nothing is imported implicitly: a --path directory's definitions are only there to be imported. */
    @Test
    void nothingIsImportedImplicitly() {
        lib(dir.resolve("p1"), true);
        Cli.Ran ran = run(dir, "exists type t where marked()\n", "--path", "p1");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.err()).contains("marked");
    }
}
