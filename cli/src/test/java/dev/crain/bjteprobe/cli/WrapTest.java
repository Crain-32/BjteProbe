package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.text.Printer;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * --with and --assume wrap the document: imports on top, then {@code with domain <every domain the file names> {
 * assumptions <cli> = <assume>  with assumptions <cli>, <with> { <statements> } }}, the flags parsed as the grammar's
 * lists.
 */
class WrapTest {
    static final String FLOW = "flow fixture.lineage.PayEntry#salary sink fixture.lineage.LedgerDto#new(..)\n";

    @TempDir
    static Path dir;
    static Path source;

    @BeforeAll
    static void classpath() {
        source = Cli.classpath(Fixtures.named("boot-4.2"), "main", dir);
    }

    private static Cli.Ran run(String query, String... flags) {
        Cli.write(dir.resolve("q.query"), query);
        String[] args = new String[flags.length + 4];
        args[0] = "--sources";
        args[1] = source.toString();
        args[2] = "--query-file";
        args[3] = "q.query";
        System.arraycopy(flags, 0, args, 4, flags.length);
        return Cli.run(dir, "", args);
    }

    private static List<String> headers(Cli.Ran ran) {
        assertThat(ran.err()).isEmpty();
        assertThat(ran.status()).isZero();
        return ran.out().lines().filter(line -> line.startsWith("-- ")).toList();
    }

    /** The document that runs, printed: the imports on top, then the configuration, then the block. */
    @Test
    void theWrappedDocument() {
        QueryDocument document = QueryDocument.of(new SourceText("q.query", "import def a from \"a.query\"\nfrom type t select t\n"),
                Optional.of("domain spring, callDepth 10"), Optional.of("profiles(\"prod\"), config closed"));
        assertThat(Printer.print(document.document())).isEqualTo("""
                import def a from "a.query"

                assumptions <cli> = profiles("prod"), config closed

                with assumptions <cli>, domain spring, callDepth 10 {
                    from type t
                    select t
                }
                """);
    }

    /** The configuration is declared and switched on inside every domain the file names, in the order written. */
    @Test
    void theWrappedDocumentInsideTheFilesDomains() {
        String file = """
                import def a from "a.query"
                with domain jackson { from type t select t }
                with callDepth 3 { with domain [spring.beans, nosuch] { from type t select t } }
                with domain spring { from type t select t }
                """;
        QueryDocument document = QueryDocument.of(new SourceText("q.query", file), Optional.of("callDepth 10"), Optional.of("config closed"));
        assertThat(Printer.print(document.document())).startsWith("""
                import def a from "a.query"

                with domain [jackson, spring] {
                    assumptions <cli> = config closed

                    with assumptions <cli>, callDepth 10 {
                        with domain jackson {
                """);
        // With only --with, nothing is declared and no domain is added: the file's statements see what they saw.
        QueryDocument with = QueryDocument.of(new SourceText("q.query", file), Optional.of("callDepth 10"), Optional.empty());
        assertThat(Printer.print(with.document())).startsWith("""
                import def a from "a.query"

                with callDepth 10 {
                    with domain jackson {
                """);
    }

    @Test
    void theHeaderShowsTheSettingsAndTheConfiguration() {
        assertThat(headers(run(FLOW, "--with", "domain spring, callDepth 10", "--assume", "profiles(\"prod\"), config closed")))
                .containsExactly("-- 4 rows, complete, under callDepth 10, flowDepth 16, assumptions <cli> = profiles(\"prod\"), config closed: flow");
    }

    /** An inner with overrides a setting the flag gives. */
    @Test
    void anInnerWithOverrides() {
        assertThat(headers(run(FLOW + "with callDepth 3 { " + FLOW + " }", "--with", "domain spring, callDepth 10"))).containsExactly(
                "-- 4 rows, complete, under callDepth 10, flowDepth 16: flow",
                "-- 4 rows, complete, under callDepth 3, flowDepth 16: flow");
    }

    /** domain adds: the file's with domain jackson keeps the flag's spring. */
    @Test
    void domainAdds() {
        assertThat(headers(run("with domain jackson { exists bean b where b.name == \"greetingController\" }", "--with", "domain spring")))
                .containsExactly("-- TRUE, complete");
        Cli.Ran without = run("with domain jackson { exists bean b where b.name == \"greetingController\" }");
        assertThat(without.status()).isEqualTo(1);
        assertThat(without.err()).contains("UNKNOWN_RELATION");
    }

    /** The file's own assumptions and with: both are valid, and the nearest assumption with a key wins. */
    @Test
    void theFilesOwnAssumptions() {
        String query = "assumptions mine = profiles(\"dev\")\nwith assumptions mine { exists bean b where b.name == \"x\" }\n";
        assertThat(headers(run(query, "--with", "domain spring", "--assume", "profiles(\"prod\"), config closed")))
                .containsExactly("-- FALSE, complete, assumptions <cli> = config closed; assumptions mine = profiles(\"dev\")");
    }

    /** A file that says with domain spring takes a spring assumption from --assume alone. */
    @Test
    void assumeInsideTheFilesDomain() {
        String query = "with domain spring { exists bean b where b.name == \"x\" }\n";
        assertThat(headers(run(query, "--assume", "profiles(\"prod\")"))).containsExactly("-- FALSE, complete, assumptions <cli> = profiles(\"prod\")");
        assertThat(headers(run(query, "--assume", "profiles(\"prod\"), config closed", "--with", "callDepth 4")))
                .containsExactly("-- FALSE, complete, assumptions <cli> = profiles(\"prod\"), config closed");
        // As with --with 'domain spring', which still works, and gives the same.
        assertThat(run(query, "--assume", "profiles(\"prod\")").out())
                .isEqualTo(run(query, "--assume", "profiles(\"prod\")", "--with", "domain spring").out());
        // A nested domain block counts too.
        assertThat(headers(run("with callDepth 4 { with domain spring { exists bean b where b.name == \"x\" } }\n", "--assume", "profiles(\"prod\")")))
                .containsExactly("-- FALSE, complete, assumptions <cli> = profiles(\"prod\")");
        // The domains are as the file names them: an area of spring that isn't the assumption's doesn't bring it in.
        Cli.Ran area = run("with domain spring.beans { exists bean b where b.name == \"x\" }\n", "--assume", "profiles(\"prod\")");
        assertThat(area.status()).isEqualTo(1);
        assertThat(area.err()).startsWith("<--assume>:1:1: error UNKNOWN_ASSUMPTION: There is no assumption named profiles here: profiles is in domain spring "
                + "(spring.environment): pass --with 'domain spring'");
    }

    /**
     * A file that names no domain needs --with 'domain spring' for a domain's assumption, and the error says so
     * against the flag, not with advice to edit text the wrap made.
     */
    @Test
    void aFileWithNoDomain() {
        Cli.Ran ran = run("from type t select t.name\n", "--assume", "config closed");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.out()).isEmpty();
        assertThat(ran.err()).isEqualTo("<--assume>:1:1: error UNKNOWN_ASSUMPTION: There is no assumption named config closed here: config closed is in domain spring (spring.environment)"
                + ": pass --with 'domain spring', or name the domain in the query file: with domain spring { ... }\n"
                + "  config closed\n"
                + "  ^^^^^^^^^^^^^\n");
        Cli.Ran jsonl = run("from type t select t.name\n", "--assume", "config closed", "--output-format", "jsonl");
        assertThat(jsonl.out()).contains("\"location\":\"<--assume>:1:1\"", "pass --with 'domain spring'").doesNotContain("add 'with domain");
        // An unknown domain the file names is the file's own error, once, where it's written.
        Cli.Ran unknown = run("with domain nosuch { from type t select t.name }\n", "--assume", "config closed");
        assertThat(unknown.status()).isEqualTo(1);
        assertThat(unknown.err().lines().filter(line -> line.contains(" error ")))
                .hasSize(2).satisfies(lines -> assertThat(lines.getFirst()).startsWith("q.query:1:13: error SETTING_VALUE: There is no domain nosuch;"))
                .last().isEqualTo("<--assume>:1:1: error UNKNOWN_ASSUMPTION: There is no assumption named config closed here: config closed is in domain spring (spring.environment)"
                                + ": pass --with 'domain spring', or name the domain in the query file: with domain spring { ... }");
        // And so does --with's own setting of a domain not in scope.
        Cli.Ran scope = run("from type t select t.name\n", "--with", "scope Beans");
        assertThat(scope.err()).contains("<--with>:1:7: error ", "pass --with 'domain spring'").doesNotContain("add 'with domain");
    }

    /** A file that declares cli itself: no clash, since the flags' configuration is <cli>, which no file can write. */
    @Test
    void aFileThatUsesTheNameCli() {
        String query = "with domain spring { assumptions cli = profiles(\"dev\")\nwith assumptions cli { exists bean b where b.name == \"x\" } }\n";
        assertThat(headers(run(query, "--with", "domain spring", "--assume", "config closed")))
                .containsExactly("-- FALSE, complete, assumptions <cli> = config closed; assumptions cli = profiles(\"dev\")");
        assertThat(headers(run(query, "--assume", "config closed")))
                .containsExactly("-- FALSE, complete, assumptions <cli> = config closed; assumptions cli = profiles(\"dev\")");
    }

    /** A file that switches on cli without declaring it keeps its own error: the flags' configuration isn't cli. */
    @Test
    void aFileThatUsesCliWithoutDeclaringIt() {
        Cli.Ran ran = run("with assumptions cli { exists bean b where b.name == \"x\" }\n", "--with", "domain spring", "--assume", "config closed");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.err()).startsWith("q.query:1:18: error UNKNOWN_ASSUMPTIONS: There is no assumption configuration named cli; "
                + "declare one before the block: assumptions cli = ...\n").doesNotContain("<cli>");
        // With configurations of its own, the message lists those, and not <cli>, which it can't write.
        Cli.Ran listed = run("with domain spring { assumptions mine = config closed\nwith assumptions [mine, cli] { exists bean b } }\n", "--assume",
                "config closed");
        assertThat(listed.err()).startsWith("q.query:2:25: error UNKNOWN_ASSUMPTIONS: There is no assumption configuration named cli; "
                + "the configurations are mine\n").doesNotContain("<cli>");
    }

    /** The grammar can't write <cli>, so a file can't name the flags' configuration either. */
    @Test
    void theReservedNameCantBeWritten() {
        Cli.Ran ran = run("with domain spring { with assumptions <cli> { exists bean b where b.name == \"x\" } }\n", "--assume", "config closed");
        assertThat(ran.status()).isEqualTo(1);
        assertThat(ran.err()).startsWith("q.query:1:39: error ");
        Cli.Ran flag = run("with domain spring { exists bean b where b.name == \"x\" }\n", "--with", "assumptions <cli>");
        assertThat(flag.status()).isEqualTo(2);
    }

    /** Text that would close the block or add a statement is a usage error, never spliced in. */
    @Test
    void injectionIsAUsageError() {
        Cli.Ran ran = run("from type t select t.name\n", "--with", "domain spring } from bean b select b");
        assertThat(ran.status()).isEqualTo(2);
        assertThat(ran.out()).isEmpty();
        assertThat(ran.err()).isEqualTo("bprobe: <--with>:1:15: error EXPECTED_EOF: Expected the end of the input after the settings, found '}'"
                + " (see bprobe --help)\n");
        for (String[] flags : List.of(new String[] {"--with", "domain spring { from bean b select b"},
                new String[] {"--with", "callDepth 3 } with callDepth 4 {"},
                new String[] {"--assume", "config closed from bean b select b"},
                new String[] {"--assume", "config closed } from bean b select b"},
                new String[] {"--assume", "config closed\nassumptions x = config closed"},
                new String[] {"--with", "domain spring // }"},
                new String[] {"--with", ""},
                new String[] {"--assume", "\"unterminated"})) {
            Cli.Ran injected = run("from type t select t.name\n", flags);
            assertThat(injected.status()).as(String.join(" ", flags)).isEqualTo(flags[1].equals("domain spring // }") ? 0 : 2);
        }
    }

    /** An error in the file is at the file's own line and column; one in a flag names the flag. */
    @Test
    void positions() {
        Cli.Ran file = run("from type t\nselect t.nope\n", "--with", "domain spring, callDepth 10", "--assume", "config closed");
        assertThat(file.status()).isEqualTo(1);
        assertThat(file.err()).startsWith("q.query:2:8: error ");
        Cli.Ran with = run("from type t select t.name\n", "--with", "domain spring, nosuch 3");
        assertThat(with.status()).isEqualTo(1);
        assertThat(with.err()).isEqualTo("<--with>:1:16: error UNKNOWN_SETTING: There is no setting named nosuch\n"
                + "  domain spring, nosuch 3\n"
                + "                 ^^^^^^^^\n");
        Cli.Ran assume = run("from type t select t.name\n", "--with", "domain spring", "--assume", "config closed, profiles(3)");
        assertThat(assume.status()).isEqualTo(1);
        assertThat(assume.err()).startsWith("<--assume>:1:25: error TYPE_MISMATCH: ");
        Cli.Ran jsonl = run("from type t select t.name\n", "--with", "domain spring, nosuch 3", "--output-format", "jsonl");
        assertThat(jsonl.out()).contains("\"kind\":\"error\"", "\"location\":\"<--with>:1:16\"", "\"code\":\"UNKNOWN_SETTING\"");
    }
}
