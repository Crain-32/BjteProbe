package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.input.KeyType;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.testkit.Fixture;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code bprobe --tui}, headless on Lanterna's {@code DefaultVirtualTerminal}: the main session (open, run, edit a def,
 * rerun, switch scan, save; the saved file through the one-shot command gives the same output), and each behaviour of
 * the keys, the panes and the scans. Each result is compared with what {@link Main#run} prints for the same text and
 * scans.
 */
class TuiTest {
    static final Fixture BOOT_42 = Fixtures.named("boot-4.2");
    static final Fixture BOOT_35 = Fixtures.named("boot-3.5");

    /** A buffer with a def, a statement using it, a truth, and a flow statement that reads the call-site index. */
    static final String QUERY = """
            with domain spring {
            def controllers() = from bean b where b.class has @RestController select b

            from controllers() c select c.name

            exists bean b where b.name == "greetingController"

            from method m, m.calls c where m.owner.name == "fixture.web.GreetingController" select m.name, c.target, targets(c)
            }
            """;

    @TempDir
    static Path shared;
    static Path boot42;
    static Path boot35;

    @BeforeAll
    static void classpaths() {
        boot42 = Cli.classpath(BOOT_42, "main", shared);
        boot35 = Cli.classpath(BOOT_35, "main", shared);
    }

    @TempDir
    Path dir;

    private Cli.Ran oneShot(String... args) {
        return Cli.run(dir, "", args);
    }

    private static String shown(TuiRunner.Outcome outcome) {
        return outcome.out() + outcome.err();
    }

    /** A whole session: open, run, edit a def, rerun, switch scan, save; the saved file gives the same output one-shot. */
    @Test
    void openRunEditADefRerunSwitchScanAndSaveGiveWhatTheOneShotCommandGives() throws IOException {
        Cli.write(dir.resolve("controllers.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), boot35.toString())) {
            // Open it (Ctrl-P), run it (F5).
            tui.ctrl('p').type("controllers.query\n");
            assertThat(tui.await("opened", s -> s.buffer().equals(QUERY)).file()).contains("controllers.query");
            tui.key(KeyType.F5);
            TuiRunner.Outcome first = tui.awaitOutcome(1);
            Cli.Ran expected = oneShot("--sources", boot42.toString(), "--query-file", "controllers.query");
            assertThat(first.status()).isZero();
            assertThat(first.out()).isEqualTo(expected.out()).contains("\"greetingApiController\"");
            assertThat(first.err()).isEqualTo(expected.err());

            // Edit the def: @RestController -> @Controller, by keys.
            tui.ctrl('p'); // nothing changed yet: asks for a file at once
            tui.key(KeyType.Escape);
            String defLine = QUERY.lines().toList().get(1);
            tui.key(KeyType.ArrowDown).key(KeyType.Home).times(defLine.indexOf("Rest"), KeyType.ArrowRight).times(4, KeyType.Delete);
            String edited = QUERY.replace("@RestController", "@Controller");
            assertThat(tui.await("edited", s -> s.buffer().equals(edited)).modified()).isTrue();
            tui.key(KeyType.F5);
            TuiRunner.Outcome second = tui.awaitOutcome(2);
            assertThat(second.out()).isNotEqualTo(first.out()).contains("\"named\"");

            // Switch scan (F2), rerun, save (Ctrl-S).
            tui.key(KeyType.F2);
            assertThat(tui.await("switched", s -> s.active().equals(java.util.Optional.of("boot-3.5"))).active()).contains("boot-3.5");
            tui.key(KeyType.F5);
            TuiRunner.Outcome third = tui.awaitOutcome(3);
            assertThat(third.request().scans()).extracting(TuiScans.Entry::name).containsExactly("boot-3.5");
            tui.ctrl('s');
            assertThat(tui.await("saved", s -> !s.modified()).message()).isEqualTo("saved controllers.query");
            assertThat(Cli.read(dir.resolve("controllers.query"))).isEqualTo(edited);

            // The saved file, through the one-shot command: the same output, on each scan.
            Cli.Ran on35 = oneShot("--sources", boot35.toString(), "--query-file", "controllers.query");
            assertThat(third.status()).isEqualTo(on35.status()).isZero();
            assertThat(third.out()).isEqualTo(on35.out());
            assertThat(third.err()).isEqualTo(on35.err());
            Cli.Ran on42 = oneShot("--sources", boot42.toString(), "--query-file", "controllers.query");
            assertThat(second.out()).isEqualTo(on42.out());
            assertThat(second.err()).isEqualTo(on42.err());
            // And the results pane shows those bytes, line by line.
            assertThat(String.join("\n", tui.tui.snapshot().results()) + "\n").isEqualTo(on35.out());
        }
    }

    @Test
    void theStatementAtTheCursorRunsWithTheDefsAboveItAndTheBlockAroundIt() {
        Cli.write(dir.resolve("q.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query")) {
            // The cursor on "from controllers() c select c.name", line 4.
            tui.times(3, KeyType.ArrowDown).times(10, KeyType.ArrowRight).ctrl('e');
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            Cli.write(dir.resolve("alone.query"), """
                    with domain spring {
                    def controllers() = from bean b where b.class has @RestController select b

                    from controllers() c select c.name
                    }
                    """);
            Cli.Ran expected = oneShot("--sources", boot42.toString(), "--query-file", "alone.query");
            assertThat(outcome.status()).isZero();
            assertThat(outcome.out()).isEqualTo(expected.out()).startsWith("from controllers() c\nselect c.name\n");
            assertThat(outcome.err()).isEmpty();

            // Between statements, the one above: on the blank line 5.
            tui.key(KeyType.ArrowDown).ctrl('e');
            assertThat(tui.awaitOutcome(2).out()).isEqualTo(expected.out());
            // On the last line, the flow statement.
            tui.times(3, KeyType.ArrowDown).ctrl('e');
            assertThat(tui.awaitOutcome(3).out()).startsWith("from method m, m.calls c\n");
            // In the def: none.
            tui.ctrl('p').key(KeyType.Escape);
            tui.key(new com.googlecode.lanterna.input.KeyStroke(KeyType.Home, true, false)).key(KeyType.ArrowDown).ctrl('e');
            TuiRunner.Outcome inDef = tui.awaitOutcome(4);
            assertThat(inDef.status()).isEqualTo(Main.QUERY_ERRORS);
            assertThat(inDef.err()).contains("the cursor is in def controllers");
        }
    }

    @Test
    void anErrorInTheStatementIsShownAtItsBufferLineAndColumnAndErrorsElsewhereDontStopIt() {
        String text = """
                with domain spring {
                from noSuchRelation r select r

                exists bean b where b.name == "greetingController"
                }
                """;
        Cli.write(dir.resolve("e.query"), text);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "e.query")) {
            // On the broken statement: its error, at the buffer's line 2.
            tui.key(KeyType.ArrowDown).ctrl('e');
            TuiRunner.Outcome broken = tui.awaitOutcome(1);
            assertThat(broken.status()).isEqualTo(Main.QUERY_ERRORS);
            assertThat(broken.err()).startsWith("e.query:2:6: error ");
            // On the good one: it runs; the other's error is shown, at its line.
            tui.times(2, KeyType.ArrowDown).ctrl('e');
            TuiRunner.Outcome good = tui.awaitOutcome(2);
            assertThat(good.status()).isZero();
            assertThat(good.out()).startsWith("exists bean b\nwhere b.name == \"greetingController\"\n-- TRUE, complete");
            assertThat(good.err()).contains("that the statement at the cursor doesn't depend on").contains("e.query:2:6: error ");
            // F5: the whole buffer, as the one-shot command, exit 1.
            tui.key(KeyType.F5);
            TuiRunner.Outcome whole = tui.awaitOutcome(3);
            Cli.Ran expected = oneShot("--sources", boot42.toString(), "--query-file", "e.query");
            assertThat(whole.status()).isEqualTo(expected.status()).isEqualTo(Main.QUERY_ERRORS);
            assertThat(whole.err()).isEqualTo(expected.err());
        }
    }

    @Test
    void f3TogglesJsonl() {
        Cli.write(dir.resolve("q.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query")) {
            tui.key(KeyType.F3);
            assertThat(tui.await("jsonl", s -> s.format() == Arguments.Format.JSONL).format()).isEqualTo(Arguments.Format.JSONL);
            tui.key(KeyType.F5);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            Cli.Ran expected = oneShot("--sources", boot42.toString(), "--query-file", "q.query", "--output-format", "jsonl");
            assertThat(outcome.out()).isEqualTo(expected.out()).startsWith("{\"kind\":\"statement\",\"scan\":\"boot-4.2\"");
            // The fallback, Ctrl-T, toggles it back.
            tui.ctrl('t');
            assertThat(tui.await("text", s -> s.format() == Arguments.Format.TEXT).format()).isEqualTo(Arguments.Format.TEXT);
        }
    }

    @Test
    void shiftF5RunsOnEveryScanAsTheOneShotCommandDoesWithEachSource() {
        Cli.write(dir.resolve("q.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), boot35.toString(), "--query-file", "q.query")) {
            tui.shift(KeyType.F5);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            Cli.Ran expected = oneShot("--sources", boot42.toString(), boot35.toString(), "--query-file", "q.query");
            assertThat(outcome.out()).isEqualTo(expected.out()).startsWith("== boot-4.2 ==\n").contains("\n== boot-3.5 ==\n");
            // The fallbacks: F17 (a Linux console's Shift-F5) and Ctrl-G.
            tui.key(KeyType.F17);
            assertThat(tui.awaitOutcome(2).out()).isEqualTo(expected.out());
            tui.ctrl('g');
            assertThat(tui.awaitOutcome(3).out()).isEqualTo(expected.out());
        }
    }

    @Test
    void aScanCanBeAddedAndDroppedAndADroppedScanIsReleased() {
        Cli.write(dir.resolve("q.query"), "with domain spring { exists bean b where b.name == \"greetingController\" }\n");
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query")) {
            tui.ctrl('l').type(boot35 + "\n");
            Tui.Snapshot added = tui.awaitReady();
            assertThat(added.scanStatuses()).containsExactly("boot-4.2: ready", "boot-3.5: ready");
            TuiScans.Entry entry = added.scans().get(1);
            Scan scan = entry.scan().orElseThrow();
            tui.key(KeyType.F2).key(KeyType.F5);
            assertThat(tui.awaitOutcome(1).out()).contains("TRUE");
            assertThat(Evaluator.known(scan)).isTrue();

            // Drop the active scan (F8, y): off the list, released, its input closed.
            tui.key(KeyType.F8).type("y");
            Tui.Snapshot dropped = tui.await("dropped", s -> s.scans().size() == 1);
            assertThat(dropped.active()).contains("boot-4.2");
            assertThat(dropped.message()).isEqualTo("dropped boot-3.5");
            tui.await("released", s -> entry.released());
            assertThat(entry.scan()).isEmpty();
            assertThat(Evaluator.known(scan)).isFalse();
            assertThat(entry.primes()).isEmpty();

            // A missing path is listed with its error; "n" keeps a scan.
            tui.ctrl('l').type("missing.jar\n");
            Tui.Snapshot missing = tui.await("missing listed", s -> s.scans().size() == 2);
            assertThat(missing.scanStatuses().get(1)).isEqualTo("missing: error: --sources: no such file or directory: missing.jar");
            tui.key(KeyType.F8).type("n");
            assertThat(tui.await("kept", s -> s.message().equals("cancelled")).scans()).hasSize(2);
            // The same name twice is refused.
            tui.ctrl('l').type(boot42 + "\n");
            assertThat(tui.await("refused", s -> s.message().startsWith("there is a scan named boot-4.2")).scans()).hasSize(2);
        }
    }

    @Test
    void dropMidIndexCancelsThePrimeAndReleasesTheScan() {
        try (TuiDriver tui = TuiDriver.start(dir)) {
            CountDownLatch gate = new CountDownLatch(1);
            tui.tui.scans().indexGate = gate;
            tui.ctrl('l').type(boot42 + "\n");
            Tui.Snapshot indexing = tui.await("indexing", s -> s.scanStatuses().size() == 1 && s.scanStatuses().getFirst().startsWith("boot-4.2: indexing ("));
            assertThat(indexing.scanStatuses().getFirst()).isEqualTo("boot-4.2: indexing (0/?)");
            TuiScans.Entry entry = indexing.scans().getFirst();
            Scan scan = entry.scan().orElseThrow();
            var primes = entry.primes();
            tui.key(KeyType.F8).type("y");
            tui.await("released", s -> s.scans().isEmpty() && entry.released());
            gate.countDown();
            assertThat(primes).allSatisfy(prime -> {
                try {
                    prime.await(1, java.util.concurrent.TimeUnit.MINUTES);
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                assertThat(prime.state()).isEqualTo(dev.crain.bjteprobe.query.Prime.State.CANCELLED);
            });
            assertThat(Evaluator.known(scan)).isFalse();
        }
    }

    @Test
    void aStatementDuringIndexingSaysTheIndexWaitsAndDroppingItsScanMidStatementIsSafe() {
        Cli.write(dir.resolve("q.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--query-file", "q.query")) {
            CountDownLatch index = new CountDownLatch(1);
            CountDownLatch statement = new CountDownLatch(1);
            tui.tui.scans().indexGate = index;
            tui.tui.runner().useGate = statement;
            tui.ctrl('l').type(boot42 + "\n");
            tui.await("indexing", s -> s.scanStatuses().size() == 1 && s.scanStatuses().getFirst().startsWith("boot-4.2: indexing ("));
            tui.key(KeyType.F5);
            // The statement doesn't wait for the index; the index waits for it (indexing yields).
            Tui.Snapshot waiting = tui.await("waiting", s -> s.resultsHeader().contains("the index ("));
            assertThat(waiting.resultsHeader()).matches("results: running F5 on boot-4\\.2 · running; the index \\(0/\\?\\) hasn't started · .*");
            assertThat(tui.screen()).contains("running; the index (0/?) hasn");
            // Drop the scan while the statement holds it; then let both go.
            TuiScans.Entry entry = waiting.scans().getFirst();
            tui.key(KeyType.F8).type("y");
            tui.await("dropped", s -> s.scans().isEmpty());
            statement.countDown();
            index.countDown();
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            tui.await("released", s -> entry.released());
            // Either it ran before the drop took the scan, or it reports the scan dropped; never a half answer.
            if (outcome.status() == Main.OK) {
                assertThat(outcome.out()).isEqualTo(oneShot("--sources", boot42.toString(), "--query-file", "q.query").out());
            } else {
                assertThat(outcome.status()).isEqualTo(Main.USAGE);
                assertThat(outcome.err()).isEqualTo("bprobe: the scan boot-4.2 was dropped (see bprobe --help)\n");
            }
            assertThat(tui.settle().resultsHeader()).contains("scan dropped since");
        }
    }

    @Test
    void theIndexShowsReadyAndAnswersAreTheSameWithAndWithoutIt() {
        Cli.write(dir.resolve("q.query"), QUERY);
        TuiRunner.Outcome indexed;
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query")) {
            Tui.Snapshot ready = tui.awaitReady();
            TuiScans.Entry entry = ready.scans().getFirst();
            assertThat(entry.primes()).hasSize(1).allSatisfy(prime -> assertThat(prime.state()).isEqualTo(dev.crain.bjteprobe.query.Prime.State.DONE));
            assertThat(tui.screen()).contains("    ready");
            tui.key(KeyType.F5);
            indexed = tui.awaitOutcome(1);
        }
        TuiRunner.Outcome unindexed;
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query", "--no-index")) {
            Tui.Snapshot ready = tui.awaitReady();
            assertThat(ready.scans().getFirst().primes()).isEmpty();
            tui.key(KeyType.F5);
            unindexed = tui.awaitOutcome(1);
        }
        assertThat(indexed.out()).isEqualTo(unindexed.out()).isEqualTo(oneShot("--sources", boot42.toString(), "--query-file", "q.query").out());
        assertThat(indexed.out()).contains("targets(c)");
    }

    @Test
    void withTheFlagsTheIndexAlsoPrimesTheirSettingsAndStatementsSeeThem() {
        Cli.write(dir.resolve("q.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query", "--with", "domain spring, ignoreDeadCode",
                "--assume", "profiles(\"mail\")")) {
            Tui.Snapshot ready = tui.awaitReady();
            assertThat(ready.scans().getFirst().primes()).hasSize(2);
            tui.key(KeyType.F5);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            Cli.Ran expected = oneShot("--sources", boot42.toString(), "--query-file", "q.query", "--with", "domain spring, ignoreDeadCode", "--assume",
                    "profiles(\"mail\")");
            assertThat(outcome.out()).isEqualTo(expected.out());
            assertThat(outcome.err()).isEqualTo(expected.err());
            assertThat(outcome.status()).isEqualTo(expected.status());
        }
    }

    @Test
    void aBrokenBufferShowsItsParseErrorsAndTheTuiKeepsWorking() {
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "new.query")) {
            assertThat(tui.settle().message()).isEqualTo("new file new.query: Ctrl-S writes it");
            tui.type("from bean b where select b\n");
            tui.key(KeyType.F5);
            TuiRunner.Outcome broken = tui.awaitOutcome(1);
            assertThat(broken.status()).isEqualTo(Main.QUERY_ERRORS);
            assertThat(broken.err()).startsWith("new.query:1:19: error ");
            assertThat(tui.await("syntax error counted", s -> tui.screen().contains("1 syntax error")).results()).isNotEmpty();
            assertThat(tui.screen()).contains("new.query:1:19: error");
            // Ctrl-E on it: no statement parsed there, and the errors.
            tui.ctrl('e');
            TuiRunner.Outcome atCursor = tui.awaitOutcome(2);
            assertThat(atCursor.status()).isEqualTo(Main.QUERY_ERRORS);
            assertThat(atCursor.err()).contains("new.query:1:19: error ");
            // Fix it, run again.
            tui.key(KeyType.ArrowUp).key(KeyType.End).times(8, KeyType.ArrowLeft).type("b.name == \"named\" ");
            tui.await("fixed", s -> s.buffer().equals("from bean b where b.name == \"named\" select b\n"));
            tui.ctrl('r');
            TuiRunner.Outcome fixed = tui.awaitOutcome(3);
            // No `with domain spring`, so bean is unknown: the checker says so, at its column.
            assertThat(fixed.err()).startsWith("new.query:1:6: error ");
            tui.key(KeyType.ArrowUp).key(KeyType.Home).type("with domain spring { ").key(KeyType.End).type(" }");
            tui.key(KeyType.F5);
            TuiRunner.Outcome ran = tui.awaitOutcome(4);
            assertThat(ran.status()).isZero();
            assertThat(ran.out()).contains("-- 1 row, complete");
        }
    }

    @Test
    void anEmptyBufferRuns() {
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString())) {
            tui.key(KeyType.F5);
            TuiRunner.Outcome empty = tui.awaitOutcome(1);
            assertThat(empty.status()).isEqualTo(Cli.run(dir, "", "--sources", boot42.toString()).status());
            assertThat(empty.out()).isEqualTo(Cli.run(dir, "", "--sources", boot42.toString()).out());
            tui.ctrl('e');
            TuiRunner.Outcome cursor = tui.awaitOutcome(2);
            assertThat(cursor.err()).isEqualTo("bprobe: the buffer has no statement to run\n");
            // Saving a buffer with no file asks for one.
            tui.ctrl('s');
            assertThat(tui.await("asked", s -> s.prompt().isPresent()).prompt()).contains("save as: ");
            tui.type("empty.query\n");
            tui.await("saved", s -> s.message().equals("saved empty.query"));
            assertThat(dir.resolve("empty.query")).exists().isEmptyFile();
        }
    }

    @Test
    void aSaveThatFailsSaysWhyAndKeepsTheBufferUnsaved() throws IOException {
        Path locked = Files.createDirectory(dir.resolve("locked"));
        Cli.write(locked.resolve("q.query"), "from bean b select b\n");
        Files.setPosixFilePermissions(locked.resolve("q.query"), PosixFilePermissions.fromString("r--r--r--"));
        boolean root = Files.isWritable(locked.resolve("q.query"));
        try (TuiDriver tui = TuiDriver.start(dir, "--query-file", "locked/q.query")) {
            tui.type("x");
            tui.ctrl('s');
            Tui.Snapshot after = tui.await("save answered", s -> s.message().contains("save"));
            if (!root) {
                assertThat(after.message()).isEqualTo("cannot save locked/q.query: permission denied; the buffer is unchanged and still unsaved");
                assertThat(after.modified()).isTrue();
            }
            Files.setPosixFilePermissions(locked.resolve("q.query"), PosixFilePermissions.fromString("rw-r--r--"));
        }
        // A directory, and a path under a file.
        try (TuiDriver tui = TuiDriver.start(dir)) {
            tui.type("x").ctrl('s').type("locked\n");
            assertThat(tui.await("refused", s -> s.message().startsWith("cannot save")).message()).isEqualTo("cannot save locked: it is a directory");
            tui.ctrl('s').type("locked/q.query/under\n");
            Tui.Snapshot under = tui.await("refused", s -> s.message().startsWith("cannot save locked/q.query/under"));
            assertThat(under.modified()).isTrue();
            assertThat(under.file()).isEmpty();
        }
    }

    @Test
    void openingAMissingFileKeepsTheBufferAndQuitAsksFirstWhenItIsUnsaved() {
        try (TuiDriver tui = TuiDriver.start(dir)) {
            tui.type("from bean b select b");
            tui.ctrl('p').type("y").type("nowhere.query\n");
            Tui.Snapshot after = tui.await("refused", s -> s.message().startsWith("cannot open"));
            assertThat(after.message()).isEqualTo("cannot open nowhere.query: no such file; the buffer is unchanged");
            assertThat(after.buffer()).isEqualTo("from bean b select b");
            // A directory.
            tui.ctrl('p').type("y").type(".\n");
            assertThat(tui.await("refused", s -> s.message().contains("directory")).message()).isEqualTo("cannot open .: it is a directory");
            // Quit: asks once, then quits.
            tui.ctrl('q');
            assertThat(tui.await("asked", s -> s.message().startsWith("unsaved changes")).quit()).isFalse();
            tui.ctrl('q');
            tui.join();
            assertThat(tui.finished()).isTrue();
        }
    }

    @Test
    void theScreenFollowsAResizeAndSaysWhenItIsTooSmall() {
        Cli.write(dir.resolve("q.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query")) {
            tui.key(KeyType.F5);
            tui.awaitOutcome(1);
            assertThat(tui.screen().lines().findFirst().orElseThrow()).startsWith(" bprobe │ q.query │ scan: boot-4.2 │ text");
            tui.terminal.setTerminalSize(new TerminalSize(60, 16));
            tui.await("redrawn at 60 columns", s -> tui.screen().lines().count() == 16);
            String small = tui.screen();
            assertThat(small.lines()).allSatisfy(line -> assertThat(line.length()).isLessThanOrEqualTo(60));
            assertThat(small).contains("editor: q.query").contains("results: F5 on boot-4.2");
            tui.terminal.setTerminalSize(new TerminalSize(30, 6));
            tui.await("too small", s -> tui.screen().contains("needs 40x10"));
            assertThat(tui.screen()).startsWith("bprobe: too small\nit is 30x6, needs 40x10\n");
            // Keys still work while it's too small.
            tui.type("x");
            tui.await("typed", s -> s.buffer().startsWith("xwith"));
            tui.terminal.setTerminalSize(new TerminalSize(120, 40));
            tui.await("big again", s -> tui.screen().lines().count() == 40 && tui.screen().contains(" q.query * │"));
        }
    }

    @Test
    void longRowsScrollSidewaysInTheResults() {
        StringBuilder text = new StringBuilder("with domain spring {\nfrom bean b select b.name");
        for (int i = 0; i < 40; i++) {
            text.append(", b.name");
        }
        text.append("\n}\n");
        Cli.write(dir.resolve("wide.query"), text.toString());
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "wide.query")) {
            tui.key(KeyType.F5);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            assertThat(outcome.out().lines().mapToInt(String::length).max().orElse(0)).isGreaterThan(300);
            // The raw output (F4) scrolls sideways by eight cells.
            tui.key(KeyType.F4).key(KeyType.Tab);
            tui.await("results focused", s -> s.focus() == Tui.Pane.RESULTS);
            String before = tui.screen();
            tui.times(10, KeyType.ArrowRight);
            tui.await("scrolled", s -> !tui.screen().equals(before));
            tui.key(KeyType.End);
            tui.await("at the end", s -> !tui.screen().equals(before));
            assertThat(tui.screen().lines()).allSatisfy(line -> assertThat(line.length()).isLessThanOrEqualTo(100));
            // The editor scrolls sideways to its cursor.
            tui.key(KeyType.ReverseTab).key(KeyType.ArrowDown).key(KeyType.End);
            tui.await("editor at the end of the long line", s -> s.column() == text.toString().lines().toList().get(1).length());
        }
    }

    @Test
    void theDefsListShowsTheBuffersAndTheImportedOnesWithTheirFiles() {
        Cli.write(dir.resolve("lib/shared.query"), "with domain spring {\ndef named(n: String) = from bean b where b.name == n select b\n}\n");
        Cli.write(dir.resolve("q.query"), """
                import def named, missing from "shared.query"
                import def other from "nowhere.query"
                with domain spring {
                def controllers() = from bean b where b.class has @RestController select b
                from named("greetingController") b select b.name
                }
                """);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query", "--path", "lib")) {
            Tui.Snapshot listed = tui.await("defs", s -> s.defs().size() == 4);
            assertThat(listed.defs()).extracting(TuiDefs.Def::signature, TuiDefs.Def::from, TuiDefs.Def::problem)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("named(n: String)", "lib/shared.query", java.util.Optional.empty()),
                            org.assertj.core.groups.Tuple.tuple("missing", "lib/shared.query", java.util.Optional.of("not defined there")),
                            org.assertj.core.groups.Tuple.tuple("other", "nowhere.query", java.util.Optional.of("no such file")),
                            org.assertj.core.groups.Tuple.tuple("controllers()", "q.query", java.util.Optional.empty()));
            assertThat(tui.screen()).contains("named(n: String)").contains("controllers()").contains("q.query:4");
            // Enter on a def in the buffer shows it; Enter again goes to it.
            tui.key(KeyType.ReverseTab).times(3, KeyType.ArrowDown).key(KeyType.Enter);
            tui.await("shown", s -> s.overlay().isPresent());
            tui.key(KeyType.Enter);
            assertThat(tui.await("at the def", s -> s.focus() == Tui.Pane.EDITOR && s.row() == 3).row()).isEqualTo(3);
        }
    }

    @Test
    void aMissingSourceShowsItsErrorInTheScanListAndTheOthersRun() {
        Cli.write(dir.resolve("q.query"), "with domain spring { exists bean b where b.name == \"greetingController\" }\n");
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", "gone.classpath", boot42.toString(), "--query-file", "q.query")) {
            Tui.Snapshot started = tui.await("loaded", s -> s.scanStatuses().size() == 2 && s.scanStatuses().get(1).equals("boot-4.2: ready"));
            assertThat(started.scanStatuses().getFirst()).isEqualTo("gone: error: --sources: no such file or directory: gone.classpath");
            assertThat(tui.screen()).contains("    error: --sources: no │").contains("    such file or         │").contains("    directory:           │");
            // The active scan is the missing one: F5 says so, exit 2.
            tui.key(KeyType.F5);
            TuiRunner.Outcome missing = tui.awaitOutcome(1);
            assertThat(missing.status()).isEqualTo(Main.USAGE);
            assertThat(missing.err()).isEqualTo("bprobe: --sources: no such file or directory: gone.classpath (see bprobe --help)\n");
            // Every scan: as the one-shot command with both sources, which can't read one: exit 2, nothing run.
            tui.shift(KeyType.F5);
            TuiRunner.Outcome all = tui.awaitOutcome(2);
            Cli.Ran expected = oneShot("--sources", "gone.classpath", boot42.toString(), "--query-file", "q.query");
            assertThat(all.status()).isEqualTo(expected.status()).isEqualTo(Main.USAGE);
            assertThat(all.out()).isEqualTo(expected.out()).isEmpty();
            assertThat(all.err()).isEqualTo(expected.err());
        }
    }

    @Test
    void theCommandLineIsCheckedAsTheOneShotCommandChecksIt() {
        assertThat(Cli.run(new Main.Environment(dir, false, false), "", "--tui").status()).isEqualTo(Main.USAGE);
        Cli.Ran noTerminal = Cli.run(new Main.Environment(dir, true, false), "", "--tui", "--sources", boot42.toString());
        assertThat(noTerminal.status()).isEqualTo(Main.USAGE);
        assertThat(noTerminal.err()).isEqualTo("bprobe: --tui needs a terminal: standard input and standard output must both be one (see bprobe --help)\n");
        assertThat(Cli.run(new Main.Environment(dir, true, true), "", "--tui", "--output-file", "x").err())
                .isEqualTo("bprobe: --output-file is not used with --tui: the results show in the TUI (see bprobe --help)\n");
        assertThat(Cli.run(new Main.Environment(dir, true, true), "", "--tui", "--with", "domain spring } from bean b select b").status())
                .isEqualTo(Main.USAGE);
        assertThat(Cli.run(new Main.Environment(dir, true, true), "", "--tui", "--sources", boot42.toString(), shared.resolve("x/boot-4.2.jar").toString()).err())
                .contains("would both be the scan 'boot-4.2'");
        assertThat(Cli.run(new Main.Environment(dir, true, true), "", "--tui", "--path", "nowhere").err()).contains("--path: no such directory: nowhere");
        assertThat(dir.resolve("x")).doesNotExist();
    }

    @Test
    void fastAndOddKeysAreHandledInOrder() {
        Cli.write(dir.resolve("q.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query")) {
            // Five F5s at once queue and run five times, in order (none replaces another); the last outcome is the buffer's.
            java.util.List<Long> ran = new java.util.concurrent.CopyOnWriteArrayList<>();
            tui.tui.runner().observer = outcome -> ran.add(outcome.request().id());
            for (int i = 0; i < 5; i++) {
                tui.key(KeyType.F5);
            }
            tui.await("ran", s -> s.outcome().isPresent() && s.outcome().get().request().id() == 5 && !s.busy());
            assertThat(ran).containsExactly(1L, 2L, 3L, 4L, 5L);
            // Keys no action uses do nothing; Tab round the panes comes back to the editor.
            tui.key(KeyType.F12).key(KeyType.Insert).key(new com.googlecode.lanterna.input.KeyStroke('x', true, true)).times(4, KeyType.Tab);
            Tui.Snapshot after = tui.settle();
            assertThat(after.focus()).isEqualTo(Tui.Pane.EDITOR);
            assertThat(after.buffer()).isEqualTo(QUERY);
            // Backspace at the start and Delete at the end change nothing.
            tui.key(new com.googlecode.lanterna.input.KeyStroke(KeyType.Home, true, false)).key(KeyType.Backspace);
            tui.key(new com.googlecode.lanterna.input.KeyStroke(KeyType.End, true, false)).key(KeyType.Delete);
            assertThat(tui.settle().modified()).isFalse();
            // Help shows, and any key closes it without doing anything else.
            int row = tui.settle().row();
            tui.key(KeyType.F1);
            assertThat(tui.await("help", Tui.Snapshot::helpShown).helpShown()).isTrue();
            assertThat(tui.screen()).contains("Shift-F5 / Ctrl-G");
            tui.key(KeyType.ArrowUp);
            assertThat(tui.await("help closed", s -> !s.helpShown()).row()).isEqualTo(row);
        }
    }

    /** What terminals send for each key, decoded as the real terminal decodes it, and the action each gives. */
    @Test
    void eachKeyAndItsFallbackAsTerminalsSendThem() throws IOException {
        java.util.Map<String, Tui.Action> sent = new java.util.LinkedHashMap<>();
        sent.put("\u001b[15~", Tui.Action.RUN);           // F5
        sent.put("\u0012", Tui.Action.RUN);               // Ctrl-R
        sent.put("\u0005", Tui.Action.RUN_CURSOR);        // Ctrl-E
        sent.put("\u001b[15;2~", Tui.Action.RUN_ALL);     // Shift-F5, xterm
        sent.put("\u001b[31~", Tui.Action.RUN_ALL);       // Shift-F5 on a Linux console: F17
        sent.put("\u0007", Tui.Action.RUN_ALL);           // Ctrl-G
        sent.put("\u0013", Tui.Action.SAVE);              // Ctrl-S
        sent.put("\u0010", Tui.Action.OPEN);              // Ctrl-P
        sent.put("\u000f", Tui.Action.PEEK);              // Ctrl-O
        sent.put("\u001bOQ", Tui.Action.NEXT_SCAN);       // F2, xterm
        sent.put("\u001b[12~", Tui.Action.NEXT_SCAN);     // F2, vt220
        sent.put("\u000e", Tui.Action.NEXT_SCAN);         // Ctrl-N
        sent.put("\u001bOR", Tui.Action.FORMAT);          // F3
        sent.put("\u0014", Tui.Action.FORMAT);            // Ctrl-T
        sent.put("\u001bOS", Tui.Action.VIEW);            // F4
        sent.put("\u001b[17~", Tui.Action.NAMES);         // F6
        sent.put("\u0006", Tui.Action.NAMES);             // Ctrl-F
        sent.put("\u0000", Tui.Action.COMPLETE);          // Ctrl-Space
        sent.put("\t", Tui.Action.NEXT_PANE);             // Tab
        sent.put("\u001b[Z", Tui.Action.PREVIOUS_PANE);   // Shift-Tab
        sent.put("\u0011", Tui.Action.QUIT);              // Ctrl-Q
        sent.put("\u001b[21~", Tui.Action.QUIT);          // F10
        sent.put("\u000c", Tui.Action.ADD_SCAN);          // Ctrl-L
        sent.put("\u001b[19~", Tui.Action.DROP_SCAN);     // F8
        sent.put("\u001bOP", Tui.Action.HELP);            // F1
        sent.put("\u000b", Tui.Action.HELP);              // Ctrl-K
        sent.put("\u001b", Tui.Action.CANCEL);            // Esc
        sent.put("\u0002", Tui.Action.CANCEL);            // Ctrl-B
        sent.put("\u0003", Tui.Action.COPY);              // Ctrl-C, trapped
        sent.put("\u0018", Tui.Action.CUT);               // Ctrl-X
        sent.put("\u0016", Tui.Action.PASTE);             // Ctrl-V (stty -iexten lets it through)
        sent.put("\u0001", Tui.Action.SELECT_ALL);        // Ctrl-A
        sent.put("\u001a", Tui.Action.UNDO);              // Ctrl-Z (raw mode: no suspend)
        sent.put("\u0019", Tui.Action.REDO);              // Ctrl-Y
        for (var entry : sent.entrySet()) {
            com.googlecode.lanterna.input.InputDecoder decoder = new com.googlecode.lanterna.input.InputDecoder(new java.io.StringReader(entry.getKey()));
            decoder.addProfile(new com.googlecode.lanterna.input.DefaultKeyDecodingProfile());
            com.googlecode.lanterna.input.KeyStroke key = decoder.getNextCharacter(true);
            assertThat(Tui.action(key)).as(entry.getKey().replace("\u001b", "ESC") + " -> " + key).contains(entry.getValue());
        }
        // Plain characters, Enter and Backspace are the editor's.
        // Enter arrives as \n: the terminal driver maps the key's \r (icrnl, which raw mode here leaves on).
        // So are the edit keys that aren't actions: Ctrl-W, Ctrl-U, Shift-Left, Alt-Backspace, Alt-b; Ctrl-D is only a
        // hint now.
        for (String text : new String[] {"a", "\n", "\u007f", "\u001b[A", "\u0017", "\u0015", "\u001b[1;2D",
                "\u001b\u007f", "\u001bb", "\u0004"}) {
            com.googlecode.lanterna.input.InputDecoder decoder = new com.googlecode.lanterna.input.InputDecoder(new java.io.StringReader(text + "x"));
            decoder.addProfile(new com.googlecode.lanterna.input.DefaultKeyDecodingProfile());
            assertThat(Tui.action(decoder.getNextCharacter(true))).as(text).isEmpty();
        }
    }

    // ---- edge cases ----

    /** A statement holding the scan when it is dropped must not leave an evaluator behind. */
    @Test
    void aDropWhileAStatementHoldsTheScanLeavesNoEvaluator() {
        Cli.write(dir.resolve("q.query"), QUERY);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "q.query", "--no-index")) {
            TuiScans.Entry entry = tui.awaitReady().scans().getFirst();
            Scan scan = entry.scan().orElseThrow();
            CountDownLatch holding = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            entry.held = new TuiScans.Gate(holding, release);
            tui.key(KeyType.F5);
            try {
                assertThat(holding.await(1, java.util.concurrent.TimeUnit.MINUTES)).isTrue();
            } catch (InterruptedException e) {
                throw new AssertionError(e);
            }
            entry.held = null;
            tui.key(KeyType.F8).type("y");
            tui.await("dropped", s -> s.scans().isEmpty());
            assertThat(entry.released()).isFalse();
            release.countDown();
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            tui.await("released", s -> entry.released());
            // It held the scan first, so it ran in full; and then the drop released the scan.
            assertThat(outcome.status()).isZero();
            assertThat(outcome.out()).isEqualTo(oneShot("--sources", boot42.toString(), "--query-file", "q.query").out());
            assertThat(Evaluator.known(scan)).isFalse();
            // A statement asked for after the drop doesn't start on it.
            assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> entry.use(s -> s))).hasMessage("the scan boot-4.2 was dropped");
        }
    }

    /** An error the statement's own check reports is its own, shown once, not "outside" it. */
    @Test
    void theStatementsOwnErrorsAreShownOnceEvenWhenTheyAreInItsDefOrBlockOrFlags() {
        String inDef = """
                with domain spring {
                def d() = from bean b where b.nope == 1 select b
                from d() x select x.name
                }
                """;
        String inBlock = """
                with domain spring {
                with assumptions p { from bean b select b.name }
                assumptions p = config closed
                }
                """;
        Cli.write(dir.resolve("def.query"), inDef);
        Cli.write(dir.resolve("block.query"), inBlock);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "def.query")) {
            tui.times(2, KeyType.ArrowDown).ctrl('e');
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            assertThat(outcome.status()).isEqualTo(Main.QUERY_ERRORS);
            assertThat(outcome.err()).doesNotContain("doesn't depend on");
            assertThat(outcome.err().split("def.query:2:", -1)).hasSize(2);
            tui.ctrl('p').type("block.query\n");
            tui.await("opened", s -> s.buffer().equals(inBlock));
            tui.key(KeyType.ArrowDown).times(30, KeyType.ArrowRight).ctrl('e');
            TuiRunner.Outcome block = tui.awaitOutcome(2);
            assertThat(block.status()).isEqualTo(Main.QUERY_ERRORS);
            assertThat(block.err()).doesNotContain("doesn't depend on");
            assertThat(block.err().lines().filter(line -> line.startsWith("block.query:")).count()).isOne();
        }
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "block.query", "--with", "domain spring, nosuch 3")) {
            tui.ctrl('p').type("def.query\n");
            tui.await("opened", s -> s.buffer().equals(inDef));
            tui.key(KeyType.F5);
            TuiRunner.Outcome whole = tui.awaitOutcome(1);
            tui.times(2, KeyType.ArrowDown).ctrl('e');
            TuiRunner.Outcome flags = tui.awaitOutcome(2);
            assertThat(flags.err()).doesNotContain("doesn't depend on");
            assertThat(flags.err().lines().filter(line -> line.startsWith("<--with>:")).count()).isOne();
            assertThat(whole.err().lines().filter(line -> line.startsWith("<--with>:")).count()).isOne();
        }
    }

    /** Save-as asks before overwriting a file, and never writes over a file a scan reads. */
    @Test
    void saveAsAsksBeforeOverwritingAndNeverWritesOverAScansInput() throws IOException {
        Cli.write(dir.resolve("other.query"), "keep me\n");
        Path classpath = Files.copy(boot42, dir.resolve("boot-4.2.classpath"));
        String before = Cli.read(classpath);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", "boot-4.2.classpath")) {
            tui.type("from bean b select b\n");
            tui.ctrl('s').type("boot-4.2.classpath\n");
            assertThat(tui.await("refused", s -> s.message().startsWith("cannot save")).message())
                    .isEqualTo("cannot save boot-4.2.classpath: the scan boot-4.2 reads it");
            tui.ctrl('s').type("other.query\n");
            assertThat(tui.await("asked", s -> s.prompt().isPresent()).prompt()).contains("other.query exists: overwrite it? (y/n) ");
            tui.type("n");
            assertThat(tui.await("kept", s -> s.message().equals("cancelled")).modified()).isTrue();
            assertThat(Cli.read(dir.resolve("other.query"))).isEqualTo("keep me\n");
            tui.ctrl('s').type("other.query\n").type("y");
            tui.await("saved", s -> s.message().equals("saved other.query"));
            assertThat(Cli.read(dir.resolve("other.query"))).isEqualTo("from bean b select b\n");
            // Saving again to its own file doesn't ask.
            tui.type("x").ctrl('s');
            assertThat(tui.await("saved", s -> !s.modified()).prompt()).isEmpty();
        }
        assertThat(Cli.read(classpath)).isEqualTo(before);
    }

    /** A byte order mark survives a save. */
    @Test
    void aByteOrderMarkIsKept() throws IOException {
        byte[] marked = "\uFEFFfrom bean b select b\r\n".getBytes(StandardCharsets.UTF_8);
        Files.write(dir.resolve("bom.query"), marked);
        try (TuiDriver tui = TuiDriver.start(dir, "--query-file", "bom.query")) {
            assertThat(tui.settle().buffer()).isEqualTo("from bean b select b\r\n");
            tui.type("x").key(KeyType.Backspace).ctrl('s');
            tui.await("saved", s -> s.message().equals("saved bom.query"));
        }
        assertThat(Files.readAllBytes(dir.resolve("bom.query"))).isEqualTo(marked);
    }

    /** Up and down never leave the cursor inside a surrogate pair, so the text stays saveable. */
    @Test
    void upAndDownNeverSplitASurrogatePair() {
        TuiBuffer buffer = new TuiBuffer();
        buffer.load("// a\uD834\uDD1Ez\n// abcdef\n");
        buffer.down(1);
        for (int i = 0; i < 5; i++) {
            buffer.right();
        }
        buffer.up(1);
        assertThat(buffer.column()).isEqualTo(4);
        buffer.insert('X');
        assertThat(buffer.text()).isEqualTo("// aX\uD834\uDD1Ez\n// abcdef\n");
        buffer.moveTo(0, 6);
        assertThat(buffer.column()).isEqualTo(5);
        buffer.moveToOffset(6);
        assertThat(buffer.column()).isEqualTo(5);
    }

    /** The keys fit an 80x24 terminal, whole. */
    @Test
    void theKeysFitAnEightyByTwentyFourTerminal() {
        try (TuiDriver tui = TuiDriver.start(new TerminalSize(80, 24), dir)) {
            tui.key(KeyType.F1);
            tui.await("help", Tui.Snapshot::helpShown);
            String screen = tui.screen();
            for (String line : Tui.HELP.lines().toList()) {
                assertThat(screen).contains(line.stripTrailing());
            }
            assertThat(Tui.HELP.lines()).allSatisfy(line -> assertThat(line.length()).isLessThan(79));
        }
    }

    /**
     * Past End, Right scrolls no further. The whole screen is compared, so nothing else on it may change between the
     * two snapshots: with the background index on, the scan list's {@code indexing (n/m)} moves between them whenever
     * the index outlasts the statement (always when this test runs alone), hence {@code --no-index}.
     */
    @Test
    void endIsAsFarRightAsTheResultsScroll() {
        StringBuilder text = new StringBuilder("with domain spring {\nfrom bean b select b.name");
        for (int i = 0; i < 40; i++) {
            text.append(", b.name");
        }
        Cli.write(dir.resolve("wide.query"), text.append("\n}\n").toString());
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "wide.query", "--no-index")) {
            tui.key(KeyType.F5);
            tui.awaitOutcome(1);
            tui.key(KeyType.F4).key(KeyType.Tab).key(KeyType.End);
            String atEnd = tui.settle() == null ? "" : tui.screen();
            tui.times(2, KeyType.ArrowRight);
            tui.settle();
            assertThat(tui.screen()).isEqualTo(atEnd);
        }
    }

    /** A yes/no question takes only y or n (or Esc); a key typed ahead is ignored, not taken for "no". */
    @Test
    void aQuestionWaitsForYesOrNo() {
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString())) {
            tui.awaitReady();
            tui.key(KeyType.F8).key(KeyType.F5).type("y");
            Tui.Snapshot after = tui.await("dropped", s -> s.scans().isEmpty());
            assertThat(after.buffer()).isEmpty();
            assertThat(after.outcome()).isEmpty();
        }
    }

    /** An unnamed buffer is named as the one-shot command names a query read from standard input. */
    @Test
    void anUnnamedBuffersProblemsReadAsStandardInputs() {
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString())) {
            tui.type("from bean b select b");
            tui.key(KeyType.F5);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            Cli.Ran expected = Cli.run(dir, "from bean b select b", "--sources", boot42.toString());
            assertThat(outcome.err()).isEqualTo(expected.err()).startsWith("<stdin>:1:6: error ");
            assertThat(outcome.status()).isEqualTo(expected.status());
        }
    }

    /** Any failure in a run, an Error too, is shown, rather than the last results left as they were. */
    @Test
    void anErrorInARunIsShown() {
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString())) {
            tui.tui.runner().beforeRun = () -> {
                throw new OutOfMemoryError("for the test");
            };
            tui.key(KeyType.F5);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            assertThat(outcome.status()).isEqualTo(Main.INTERNAL);
            assertThat(outcome.err()).startsWith("bprobe: internal error: java.lang.OutOfMemoryError: for the test\n");
        }
    }

    @Test
    void textRoundTripsThroughTheBuffer() {
        TuiBuffer buffer = new TuiBuffer();
        for (String text : new String[] {"", "a", "a\n", "a\r\nb\r\n", "a\r\nb", "a\nb\r\nc", "x\ry\n", "\n\n", "é𝄞中\n"}) {
            buffer.load(text);
            assertThat(buffer.text()).as(text).isEqualTo(text);
        }
        buffer.load("a\r\nbc\r\n");
        buffer.moveToOffset(4);
        assertThat(buffer.row()).isEqualTo(1);
        assertThat(buffer.column()).isEqualTo(1);
        assertThat(buffer.offset()).isEqualTo(4);
        buffer.newline();
        assertThat(buffer.text()).isEqualTo("a\r\nb\r\nc\r\n");
        buffer.load("𝄞x");
        buffer.end();
        buffer.left();
        buffer.left();
        assertThat(buffer.column()).isZero();
        buffer.right();
        buffer.backspace();
        assertThat(buffer.text()).isEqualTo("x");
    }
}
