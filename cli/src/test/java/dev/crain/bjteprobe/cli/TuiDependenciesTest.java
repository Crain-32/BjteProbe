package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.text.Parser;
import dev.crain.bjteprobe.query.text.Printer;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Ctrl-E runs the statement at the cursor alone, and an error in anything it depends on stops it: what it chains into,
 * the definitions it uses (transitively, imported ones too), the configurations its blocks switch on, and the blocks
 * around it. An error elsewhere is shown and doesn't stop it. Each kind, both ways.
 */
class TuiDependenciesTest {
    private static final String GOOD = "exists bean b where b.name == \"greetingController\"";
    private static final String TRUE = "exists bean b\nwhere b.name == \"greetingController\"\n-- TRUE, complete";

    @TempDir
    static Path dir;
    static Path boot42;

    @BeforeAll
    static void classpath() {
        boot42 = Cli.classpath(dev.crain.bjteprobe.testkit.Fixtures.named("boot-4.2"), "main", dir);
    }

    /** Opens {@code text} as {@code name}, puts the cursor at the start of {@code line} (1-based) and presses Ctrl-E. */
    private static TuiRunner.Outcome cursorRun(TuiDriver tui, long id, String name, String text, int line) {
        Cli.write(dir.resolve(name), text);
        tui.ctrl('p').type(name + "\n");
        tui.await("opened " + name, s -> s.buffer().equals(text));
        tui.key(new KeyStroke(KeyType.Home, true, false)).times(line - 1, KeyType.ArrowDown).ctrl('e');
        return tui.awaitOutcome(id);
    }

    private static void stopped(TuiRunner.Outcome outcome, String error) {
        assertThat(outcome.status()).as(outcome.err()).isEqualTo(Main.QUERY_ERRORS);
        assertThat(outcome.out()).isEmpty();
        assertThat(outcome.err()).contains(error).doesNotContain("doesn't depend on");
    }

    private static void ran(TuiRunner.Outcome outcome, String elsewhere) {
        assertThat(outcome.status()).as(outcome.err()).isZero();
        assertThat(outcome.out()).startsWith(TRUE + "\n");
        assertThat(outcome.err()).startsWith("bprobe: the buffer has 1 error that the statement at the cursor doesn't depend on, which don't stop it:\n")
                .contains(elsewhere);
    }

    @Test
    void eachDependencyStopsItAndAnErrorElsewhereDoesNot() {
        Cli.write(dir.resolve("start.query"), GOOD + "\n");
        Cli.write(dir.resolve("lib.query"), "with domain spring { def named(n: String) = from bean b where b.name == n select b }\n");
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "start.query")) {
            long id = 0;
            // What it chains into: a dangling '.' makes the parser read the next line's 'from' as an attribute.
            stopped(cursorRun(tui, ++id, "chain1.query", "with domain spring {\n" + GOOD + "\nfrom bean b select b.\nfrom type t select t\n}\n", 4),
                    "chain1.query:4:6: error ");
            // ... or a dangling 'then' in orderedBy, which the parser drops the statement for, resuming at the next one:
            // the error is at the next statement's start, so that one stops too.
            stopped(cursorRun(tui, ++id, "chain2.query", "with domain spring {\nfrom bean b select b orderedBy b.name then\n" + GOOD + "\n}\n", 3),
                    "chain2.query:3:1: error RESERVED_WORD");
            // ... and a statement that ended cleanly before it isn't stopped by a typo that the parser resumed after.
            ran(cursorRun(tui, ++id, "chain3.query", "with domain spring {\nfrom bean b where (b.name == \"x\" select b\n" + GOOD + "\n}\n", 3),
                    "chain3.query:2:34: error EXPECTED_RPAREN");

            // A definition it uses, directly ...
            String def = "with domain spring {\ndef broken() = from bean b where b.nope == 1 select b\ndef fine() = from bean b select b\n";
            stopped(cursorRun(tui, ++id, "def1.query", def + "exists broken() x where x.name == \"greetingController\"\n}\n", 4),
                    "def1.query:2:");
            // ... or through another definition ...
            stopped(cursorRun(tui, ++id, "def2.query", def + "def through() = from broken() x select x\nexists through() x where x.name == \"y\"\n}\n", 5),
                    "def2.query:2:");
            // ... but not one it doesn't use.
            ran(cursorRun(tui, ++id, "def3.query", def + "exists fine() b where b.name == \"greetingController\"\n" + GOOD + "\n}\n", 5),
                    "def3.query:2:");
            // A definition with a syntax error is dropped by the parser; one that uses it stops, one that doesn't runs.
            String syntax = "with domain spring {\ndef broken() = from bean b where (b.name select b\n";
            stopped(cursorRun(tui, ++id, "def4.query", syntax + "exists broken() x where x.name == \"y\"\n}\n", 3), "def4.query:");
            ran(cursorRun(tui, ++id, "def5.query", syntax + GOOD + "\n}\n", 3), "def5.query:2:");
            // An imported definition: one with an error in its import stops it; the import's error about another doesn't.
            stopped(cursorRun(tui, ++id, "imp1.query", "import def nosuch from \"lib.query\"\nwith domain spring { exists nosuch(\"x\") b }\n", 2),
                    "imp1.query:1:1: error UNKNOWN_DEFINITION");
            TuiRunner.Outcome imported = cursorRun(tui, ++id, "imp2.query",
                    "import def named, nosuch from \"lib.query\"\nwith domain spring { exists named(\"greetingController\") b }\n", 2);
            assertThat(imported.status()).as(imported.err()).isZero();
            assertThat(imported.out()).contains("-- TRUE, complete");
            assertThat(imported.err()).contains("doesn't depend on", "imp2.query:1:1: error UNKNOWN_DEFINITION");

            // A configuration its block switches on ...
            String configurations = "with domain spring {\nassumptions bad = nosuch(1)\nassumptions good = config closed\n";
            stopped(cursorRun(tui, ++id, "conf1.query", configurations + "with assumptions bad { " + GOOD + " }\n}\n", 4),
                    "conf1.query:2:19: error UNKNOWN_ASSUMPTION");
            // ... but not one another block switches on.
            TuiRunner.Outcome good = cursorRun(tui, ++id, "conf2.query", configurations + "with assumptions bad { " + GOOD + " }\nwith assumptions good {\n"
                    + GOOD + "\n}\n}\n", 6);
            assertThat(good.status()).as(good.err()).isZero();
            assertThat(good.out()).startsWith(TRUE + ", assumptions good = config closed");
            assertThat(good.err()).contains("doesn't depend on", "conf2.query:2:19: error UNKNOWN_ASSUMPTION");

            // A block around it: a check error in its settings, and a syntax error in its header ...
            stopped(cursorRun(tui, ++id, "with1.query", "with domain spring, callDepth \"x\" {\n" + GOOD + "\n}\n", 2), "with1.query:1:");
            stopped(cursorRun(tui, ++id, "with2.query", "with domain spring, nosuch {\n" + GOOD + "\n}\n", 2), "with2.query:1:");
            // ... but not a block that isn't around it: one with a check error, or one whose header the parser dropped
            // (with the statements in it) for a syntax error.
            ran(cursorRun(tui, ++id, "with4.query", "with domain spring {\nwith callDepth 3 ignoreDeadCode {\nexists bean b\n}\n" + GOOD + "\n}\n", 5),
                    "with4.query:2:18: error EXPECTED_LBRACE");
            ran(cursorRun(tui, ++id, "with3.query", "with domain spring, callDepth \"x\" { from bean b select b }\nwith domain spring {\n" + GOOD + "\n}\n", 3),
                    "with3.query:1:");

            // A configuration a kept block switches on is kept too: around a definition it uses ...
            TuiRunner.Outcome around = cursorRun(tui, ++id, "kept1.query", "with domain spring {\nassumptions c = config closed\n"
                    + "with assumptions c { def f() = from bean b select b }\nexists f() b where b.name == \"greetingController\"\n}\n", 4);
            assertThat(around.status()).as(around.err()).isZero();
            assertThat(around.out()).contains("-- TRUE, complete");
            assertThat(around.err()).isEmpty();
            // ... and around a configuration it switches on.
            TuiRunner.Outcome nested = cursorRun(tui, ++id, "kept2.query", "with domain spring {\nassumptions o = config closed\n"
                    + "with assumptions o { assumptions c = profiles(\"prod\") }\nwith assumptions c {\n" + GOOD + "\n}\n}\n", 5);
            assertThat(nested.status()).as(nested.err()).isZero();
            assertThat(nested.out()).startsWith(TRUE + ", assumptions c = profiles(\"prod\")");
            assertThat(nested.err()).isEmpty();
            // A definition the parser dropped, whose typo lands on the next statement's first token, stops a statement
            // that calls it, even when an import of the same name would have stood in.
            stopped(cursorRun(tui, ++id, "dropped.query", "import def named from \"lib.query\"\nwith domain spring {\n"
                    + "def named(n: String) = from bean b where b.name == n select b orderedBy b.name then\nfrom bean b select b.name\n"
                    + "exists named(\"greetingController\") b\n}\n", 5), "dropped.query:4:1: error RESERVED_WORD");
            // A statement the parser dropped after it, or a block it dropped for a broken header, isn't its chain.
            ran(cursorRun(tui, ++id, "after1.query", "with domain spring {\n" + GOOD + "\nfrom bean b where (b.name select b\n}\n", 2),
                    "after1.query:3:");
            ran(cursorRun(tui, ++id, "after2.query", "with domain spring {\n" + GOOD + "\n// a comment: from here on\nwith callDepth 3 ignoreDeadCode {\n"
                    + "exists bean b\n}\n}\n", 2), "after2.query:4:18: error EXPECTED_LBRACE");

            // An unrelated error elsewhere in the buffer: shown, and it runs.
            ran(cursorRun(tui, ++id, "other.query", "with domain spring {\nfrom noSuchRelation r select r\n" + GOOD + "\n}\n", 3),
                    "other.query:2:6: error ");
        }
    }

    /** The sub-document holds only what the statement depends on: an unused definition and configuration are left out. */
    @Test
    void theSubDocumentHoldsOnlyItsDependencies() {
        String text = """
                import def named, other from "lib.query"
                with domain spring {
                def unused() = from bean b select b
                def inner() = from named("x") b select b
                def outer() = from inner() b select b
                assumptions p = config closed
                assumptions q = config closed
                with assumptions q { from bean b select b }
                with assumptions p { exists outer() b }
                }
                """;
        int cursor = text.indexOf("exists outer()");
        TuiStatement statement = ((TuiStatement.Ok) TuiStatement.at(Parser.parse(new SourceText("q.query", text)), cursor)).statement();
        assertThat(Printer.print(statement.document())).isEqualTo("""
                import def named from "lib.query"

                with domain spring {
                    def inner() =
                        from named("x") b
                        select b

                    def outer() =
                        from inner() b
                        select b

                    assumptions p = config closed

                    with assumptions p {
                        exists outer() b
                    }
                }
                """);
    }
}
