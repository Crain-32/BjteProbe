package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.googlecode.lanterna.input.KeyType;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Cancelling and queueing in the TUI: every run request queues and runs in order; Esc (or Ctrl-B) cancels the running
 * statement through the engine's interrupt contract, the results say {@code cancelled after N s}, and the queue carries
 * on; a statement on a scan drops its warming for good, while its index carries on to {@code ready}.
 */
class TuiCancelTest {
    /** A statement with the call-site index and flow behind it: what the next run must answer as a fresh run does. */
    static final String TARGETS = "from method m, m.calls c where m.owner.name == \"fixture.web.GreetingController\" select m.name, c.target, targets(c)";
    /** A cross join of the application's methods, three deep, with no row: it runs long enough on boot-4.2 to cancel, in little memory. */
    static final String LONG = "from method m, method n, method o where endsWith(o.name, \"zzz\") select m";
    /** The targets statement on line 2, then the long one. Ctrl-E with the cursor on line 2 runs the first alone. */
    static final String BOTH = "with domain spring {\n" + TARGETS + "\n}\n" + LONG + "\n";
    static final String ALONE = "with domain spring {\n" + TARGETS + "\n}\n";
    /** The longest a cancel may take to show, from the key: generous, for a loaded machine. */
    static final long CANCEL_MILLIS = 10_000;

    @TempDir
    static Path shared;
    static Path boot42;
    static Path boot35;

    @BeforeAll
    static void classpaths() {
        boot42 = Cli.classpath(Fixtures.named("boot-4.2"), "main", shared);
        boot35 = Cli.classpath(Fixtures.named("boot-3.5"), "main", shared);
    }

    @TempDir
    Path dir;

    private String fresh(Path scan) {
        Cli.write(dir.resolve("alone.query"), ALONE);
        Cli.Ran ran = Cli.run(dir, "", "--sources", scan.toString(), "--query-file", "alone.query");
        assertThat(ran.status()).isZero();
        assertThat(ran.out()).contains("targets(c)");
        return ran.out();
    }

    /** Every outcome, in the order the runner finished them. */
    private static List<TuiRunner.Outcome> observe(Tui tui) {
        List<TuiRunner.Outcome> outcomes = new CopyOnWriteArrayList<>();
        tui.runner().observer = outcomes::add;
        return outcomes;
    }

    private static Tui.Snapshot awaitRunning(TuiDriver tui, long id) {
        return tui.await("run " + id + " running", s -> tui.tui.runner().running().map(r -> r.request().id() == id).orElse(false));
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    @Test
    void aLongStatementIsCancelledTheQueueCarriesOnInOrderAndTheNextAnswerIsAFreshRuns() {
        String expected = fresh(boot42);
        Cli.write(dir.resolve("both.query"), BOTH);
        try (TuiDriver tui = TuiDriver.start(new com.googlecode.lanterna.TerminalSize(160, 30), dir, "--sources", boot42.toString(), "--query-file", "both.query",
                "--no-index")) {
            List<TuiRunner.Outcome> outcomes = observe(tui.tui);
            tui.awaitReady();
            // 1: cancelled cold, early: in the targets statement or in the join, wherever it got to.
            tui.key(KeyType.F5);
            awaitRunning(tui, 1);
            sleep(200);
            tui.key(KeyType.Escape);
            TuiRunner.Outcome first = tui.awaitOutcome(1);
            assertThat(first.cancelled()).isTrue();
            assertThat(first.status()).isEqualTo(TuiRunner.CANCELLED);
            assertThat(first.err()).matches("(?s).*bprobe: cancelled after \\d+\\.\\d s, in statement [12] of 2 on boot-4\\.2.*\\n");
            // 2: the statement at the cursor answers as a fresh scan does.
            tui.key(KeyType.ArrowDown).ctrl('e');
            TuiRunner.Outcome second = tui.awaitOutcome(2);
            assertThat(second.status()).isZero();
            assertThat(second.out()).isEqualTo(expected);

            // 3, 4, 5 asked for at once: they queue (none replaces another) and run in order.
            tui.key(KeyType.F5).ctrl('e').ctrl('e');
            Tui.Snapshot running = awaitRunning(tui, 3);
            assertThat(tui.tui.runner().queued()).extracting(TuiRunner.Request::id).containsExactly(4L, 5L);
            tui.await("the join running", s -> s.resultsHeader().matches(
                    "results: running F5 on boot-4\\.2 · running · [0-9.]+ s · Esc cancels · 2 runs queued · showing the last results")
                    && s.resultsHeader().matches(".* · ([2-9]|\\d\\d+)\\.\\d s · .*"));
            assertThat(tui.screen()).contains("Esc cancels · 2 runs queued");
            long asked = System.nanoTime();
            tui.ctrl('b');
            List<TuiRunner.Outcome> after = new ArrayList<>();
            tui.await("the queue", s -> outcomes.size() >= 3 && outcomes.get(2).request().id() == 3);
            long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked);
            assertThat(took).as("ms from the key to the cancelled outcome").isLessThan(CANCEL_MILLIS);
            System.out.println("time to cancel, key to outcome seen by the UI: " + took + " ms");
            tui.awaitOutcome(5);
            after.addAll(outcomes);
            assertThat(after).extracting(outcome -> outcome.request().id()).containsExactly(1L, 2L, 3L, 4L, 5L);
            TuiRunner.Outcome cancelled = after.get(2);
            assertThat(cancelled.cancelled()).isTrue();
            // The statement before the cancelled one printed as the one-shot command prints it.
            assertThat(cancelled.out()).isEqualTo(expected);
            assertThat(cancelled.err()).matches("bprobe: cancelled after \\d+\\.\\d s, in statement 2 of 2 on boot-4\\.2 \\(the results above are the first statement's on boot-4\\.2\\)\\n");
            assertThat(after.get(3).out()).isEqualTo(expected);
            assertThat(after.get(4).out()).isEqualTo(expected);
            assertThat(after.get(3).status()).isZero();
            Tui.Snapshot done = tui.settle();
            assertThat(done.busy()).isFalse();
            assertThat(done.message()).startsWith("Ctrl-E: exit 0 in ");
            assertThat(running.message()).contains("queued after 2 (Esc cancels the running one)");
        }
    }

    @Test
    void theResultsSayCancelledAfterNSecondsAndF1ListsTheKey() {
        Cli.write(dir.resolve("long.query"), LONG + "\n");
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "long.query", "--no-index")) {
            tui.awaitReady();
            tui.key(KeyType.Escape);
            assertThat(tui.settle().message()).isEqualTo("nothing is running to cancel");
            tui.key(KeyType.F5);
            awaitRunning(tui, 1);
            tui.await("a second", s -> s.resultsHeader().matches(".* · ([1-9]|\\d\\d+)\\.\\d s · Esc cancels.*"));
            tui.key(KeyType.Escape);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            assertThat(outcome.out()).isEmpty();
            assertThat(outcome.err()).matches("bprobe: cancelled after \\d+\\.\\d s, in statement 1 of 1 on boot-4\\.2\\n");
            Tui.Snapshot shown = tui.settle();
            assertThat(shown.resultsHeader())
                    .matches("results: F5 on boot-4\\.2 · cancelled after \\d+\\.\\d s · standard error \\(1 of 1\\) "
                    + "· row 1/1");
            assertThat(shown.message()).matches("F5: cancelled after \\d+\\.\\d s");
            assertThat(shown.results()).containsExactly(outcome.err().strip());
            assertThat(tui.screen()).contains("cancelled after ");
            tui.key(KeyType.F1);
            tui.await("help", Tui.Snapshot::helpShown);
            assertThat(tui.screen()).contains("Esc / Ctrl-B       cancel the run");
        }
    }

    @Test
    void cancellingWhileTheScanIndexesLeavesTheIndexCorrectAndCompleting() {
        String expected = fresh(boot42);
        Cli.write(dir.resolve("both.query"), BOTH);
        CountDownLatch gate = new CountDownLatch(1);
        try (TuiDriver tui = TuiDriver.start(new com.googlecode.lanterna.TerminalSize(100, 30), started -> started.scans().indexGate = gate, dir,
                "--sources", boot42.toString(), "--query-file", "both.query")) {
            tui.await("indexing", s -> s.scanStatuses().size() == 1 && s.scanStatuses().getFirst().startsWith("boot-4.2: indexing ("));
            // The statement starts while the index hasn't: it builds what it needs itself, and says the index waits.
            tui.key(KeyType.F5);
            awaitRunning(tui, 1);
            Tui.Snapshot waiting = tui.await("the index not started", s -> s.resultsHeader().contains("running; the index (0/?) hasn't started"));
            assertThat(waiting.resultsHeader()).matches("results: running F5 on boot-4\\.2 · running; the index \\(0/\\?\\) hasn't started · [0-9.]+ s · Esc cancels");
            TuiScans.Entry entry = waiting.scans().getFirst();
            // The index starts now, and waits for the statement's lock; then the statement is cancelled.
            gate.countDown();
            tui.await("the prime started", s -> entry.primes().getFirst().state() == Prime.State.RUNNING);
            // The index started, and waits for the statement's lock.
            tui.await("the index waits", s -> s.resultsHeader().matches(".*running; the index \\(\\d+/(\\d+|\\?)\\) waits for it · .*"));
            sleep(1500);
            tui.key(KeyType.Escape);
            TuiRunner.Outcome cancelled = tui.awaitOutcome(1);
            assertThat(cancelled.cancelled()).isTrue();
            // The index carries on to the end; the warming was dropped for good, as a statement had started.
            Tui.Snapshot ready = tui.awaitReady();
            Prime prime = entry.primes().getFirst();
            assertThat(prime.state()).isEqualTo(Prime.State.DONE);
            assertThat(prime.indexed()).isTrue();
            assertThat(prime.warming()).isEqualTo(Prime.Warming.DROPPED);
            assertThat(prime.progress().done()).isEqualTo(prime.progress().total());
            assertThat(ready.scanStatuses()).containsExactly("boot-4.2: ready");
            // And the next answer is a fresh scan's.
            tui.key(KeyType.ArrowDown).ctrl('e');
            assertThat(tui.awaitOutcome(2).out()).isEqualTo(expected);
        }
    }

    private static final Pattern INDEXING = Pattern.compile("(.*): indexing \\((\\d+)/(\\d+|\\?)\\)");

    @Test
    void aStatementDropsItsScansWarmingAndTheIndexCarriesOnToReadyTruthfully() {
        String expected = fresh(boot42);
        Cli.write(dir.resolve("alone.query"), ALONE);
        CountDownLatch gate = new CountDownLatch(1);
        try (TuiDriver tui = TuiDriver.start(new com.googlecode.lanterna.TerminalSize(100, 30), started -> started.scans().indexGate = gate, dir,
                "--sources", boot42.toString(), boot35.toString(), "--query-file", "alone.query")) {
            tui.await("both indexing", s -> s.scanStatuses().size() == 2 && s.scanStatuses().stream().allMatch(status -> status.contains(": indexing (")));
            // A statement on boot-4.2 only; boot-3.5 has none.
            tui.key(KeyType.F5);
            assertThat(tui.awaitOutcome(1).out()).isEqualTo(expected);
            gate.countDown();
            // indexing (n/m) never goes back, never passes m, and ends at ready.
            Map<String, Integer> last = new HashMap<>();
            List<String> seen = new ArrayList<>();
            tui.await("ready", s -> {
                for (String status : s.scanStatuses()) {
                    seen.add(status);
                    Matcher m = INDEXING.matcher(status);
                    if (m.matches()) {
                        int done = Integer.parseInt(m.group(2));
                        assertThat(done).as(status).isGreaterThanOrEqualTo(last.getOrDefault(m.group(1), 0));
                        if (!m.group(3).equals("?")) {
                            assertThat(done).as(status).isLessThanOrEqualTo(Integer.parseInt(m.group(3)));
                        }
                        last.put(m.group(1), done);
                    } else {
                        assertThat(status).as("every status is indexing or ready: " + seen).endsWith(": ready");
                    }
                }
                return s.scanStatuses().stream().allMatch(status -> status.endsWith(": ready"));
            });
            Tui.Snapshot ready = tui.settle();
            for (TuiScans.Entry entry : ready.scans()) {
                Prime prime = entry.primes().getFirst();
                assertThat(prime.state()).as(entry.name()).isEqualTo(Prime.State.DONE);
                assertThat(prime.indexed()).as(entry.name()).isTrue();
                assertThat(prime.progress().done()).as(entry.name()).isEqualTo(prime.progress().total());
                // Ready means the index is complete and the warming ran, or was dropped because a statement started.
                assertThat(prime.warming()).as(entry.name()).isEqualTo(entry.name().equals("boot-4.2") ? Prime.Warming.DROPPED : Prime.Warming.DONE);
            }
            tui.key(KeyType.F5);
            assertThat(tui.awaitOutcome(2).out()).isEqualTo(expected);
        }
    }

    @Test
    void quittingWithAStatementRunningCancelsItAndDropsTheQueue() throws InterruptedException {
        Cli.write(dir.resolve("long.query"), LONG + "\n");
        TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "long.query", "--no-index");
        try {
            List<TuiRunner.Outcome> outcomes = observe(tui.tui);
            tui.awaitReady();
            tui.key(KeyType.F5).key(KeyType.F5).key(KeyType.F5);
            awaitRunning(tui, 1);
            assertThat(tui.tui.runner().queued()).hasSize(2);
            long asked = System.nanoTime();
            tui.ctrl('q');
            tui.join();
            assertThat(tui.finished()).isTrue();
            assertThat(tui.tui.runner().awaitTermination(CANCEL_MILLIS, TimeUnit.MILLISECONDS)).isTrue();
            assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked)).isLessThan(CANCEL_MILLIS);
            // The running one was cancelled; the queued ones never ran.
            assertThat(outcomes).hasSize(1);
            assertThat(outcomes.getFirst().cancelled()).isTrue();
            assertThat(tui.tui.runner().busy()).isFalse();
        } finally {
            tui.close();
        }
    }

    @Test
    void droppingAScanWhoseStatementIsCancelledReleasesItAndTheQueueCarriesOn() {
        Cli.write(dir.resolve("both.query"), BOTH);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), boot35.toString(), "--query-file", "both.query", "--no-index")) {
            List<TuiRunner.Outcome> outcomes = observe(tui.tui);
            TuiScans.Entry entry = tui.awaitReady().scans().getFirst();
            Scan scan = entry.scan().orElseThrow();
            // 1: the long run on boot-4.2; 2: the statement at the cursor on it too, queued.
            tui.key(KeyType.F5);
            awaitRunning(tui, 1);
            tui.key(KeyType.ArrowDown).ctrl('e');
            // Drop boot-4.2 while its statement runs: off the list at once, released only once the statement lets go.
            tui.key(KeyType.F8).type("y");
            tui.await("dropped", s -> s.scans().size() == 1);
            sleep(300);
            assertThat(entry.released()).isFalse();
            // 3: the targets statement on boot-3.5, now the active scan.
            tui.ctrl('e');
            tui.key(KeyType.Escape);
            tui.awaitOutcome(3);
            tui.await("released", s -> entry.released());
            assertThat(Evaluator.known(scan)).isFalse();
            assertThat(outcomes).extracting(outcome -> outcome.request().id()).containsExactly(1L, 2L, 3L);
            assertThat(outcomes.get(0).cancelled()).isTrue();
            // The queued request on the dropped scan says so, as before; the one after it runs.
            assertThat(outcomes.get(1).status()).isEqualTo(Main.USAGE);
            assertThat(outcomes.get(1).err()).isEqualTo("bprobe: the scan boot-4.2 was dropped (see bprobe --help)\n");
            assertThat(outcomes.get(2).status()).isZero();
            assertThat(outcomes.get(2).out()).isEqualTo(fresh(boot35));
        }
    }

    // ---- edge cases ----

    /** Esc then another key at once reaches Lanterna as that key with Alt; it is Esc, then the key. */
    @Test
    void escFollowedAtOnceByAKeyCancelsThenDoesTheKey() throws java.io.IOException {
        Map<String, List<Tui.Action>> sent = new java.util.LinkedHashMap<>();
        sent.put("\u001b\u001b[15~", List.of(Tui.Action.CANCEL, Tui.Action.RUN));         // Esc, F5
        sent.put("\u001b\u0005", List.of(Tui.Action.CANCEL, Tui.Action.RUN_CURSOR));       // Esc, Ctrl-E
        sent.put("\u001b\u001bOP", List.of(Tui.Action.CANCEL, Tui.Action.HELP));           // Esc, F1
        sent.put("\u001b", List.of(Tui.Action.CANCEL));                                    // Esc alone
        for (var entry : sent.entrySet()) {
            com.googlecode.lanterna.input.InputDecoder decoder = new com.googlecode.lanterna.input.InputDecoder(new java.io.StringReader(entry.getKey()));
            decoder.addProfile(new com.googlecode.lanterna.input.DefaultKeyDecodingProfile());
            com.googlecode.lanterna.input.KeyStroke key = decoder.getNextCharacter(true);
            assertThat(Tui.keys(key).stream().map(one -> Tui.action(one).orElse(null)).toList()).as(entry.getKey().replace("\u001b", "ESC") + " -> " + key)
                    .isEqualTo(entry.getValue());
        }
        // In the TUI: Alt-F5 (as Esc, F5 arrives) cancels the running statement and queues a run.
        Cli.write(dir.resolve("long.query"), LONG + "\n");
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "long.query", "--no-index")) {
            List<TuiRunner.Outcome> outcomes = observe(tui.tui);
            tui.awaitReady();
            tui.key(KeyType.F5);
            awaitRunning(tui, 1);
            tui.key(new com.googlecode.lanterna.input.KeyStroke(KeyType.F5, false, true));
            awaitRunning(tui, 2);
            tui.key(KeyType.Escape);
            tui.awaitOutcome(2);
            assertThat(outcomes).extracting(outcome -> outcome.request().id()).containsExactly(1L, 2L);
            assertThat(outcomes).allSatisfy(outcome -> assertThat(outcome.cancelled()).isTrue());
        }
    }

    /** Ctrl-B cancels the running statement while a question is open, and the question stays. */
    @Test
    void ctrlXCancelsWhileAQuestionIsOpen() {
        Cli.write(dir.resolve("long.query"), LONG + "\n");
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "long.query", "--no-index")) {
            tui.awaitReady();
            tui.key(KeyType.F5);
            awaitRunning(tui, 1);
            tui.ctrl('l').type("some");
            tui.ctrl('b');
            assertThat(tui.awaitOutcome(1).cancelled()).isTrue();
            assertThat(tui.settle().prompt()).contains("add scan (a path, as --sources takes it): some");
        }
    }

    /** A cancel that lands before a scan's statements start says so, and which scans' results are complete. */
    @Test
    void aCancelBetweenTwoScansSaysWhereItStopped() {
        Cli.write(dir.resolve("alone.query"), ALONE);
        String first = fresh(boot42);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), boot35.toString(), "--query-file", "alone.query", "--no-index")) {
            tui.awaitReady();
            CountDownLatch one = new CountDownLatch(1);
            CountDownLatch two = new CountDownLatch(1);
            tui.tui.runner().useGate = one;
            tui.shift(KeyType.F5);
            tui.await("on boot-4.2", s -> tui.tui.runner().running().map(r -> r.scan().name().equals("boot-4.2")).orElse(false));
            tui.tui.runner().useGate = two;
            one.countDown();
            tui.await("on boot-3.5", s -> tui.tui.runner().running().map(r -> r.scan().name().equals("boot-3.5")).orElse(false));
            tui.key(KeyType.Escape);
            tui.settle();
            two.countDown();
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            assertThat(outcome.cancelled()).isTrue();
            assertThat(outcome.out()).isEqualTo("== boot-4.2 ==\n" + first);
            assertThat(outcome.err()).matches("bprobe: cancelled after \\d+\\.\\d s, before its statements started on boot-3\\.5 \\(the results above are complete for boot-4\\.2\\)\\n");
        }
    }

    /** The warnings show whichever statement is cancelled, as the one-shot command prints them first. */
    @Test
    void aCancelledRunShowsTheDocumentsWarningsWhereverItStopped() {
        String warn = "from method m where m.returnType == com.acme.Missing select m\n";
        Cli.write(dir.resolve("w.query"), LONG + "\n" + warn);
        try (TuiDriver tui = TuiDriver.start(dir, "--sources", boot42.toString(), "--query-file", "w.query", "--no-index")) {
            tui.awaitReady();
            tui.key(KeyType.F5);
            awaitRunning(tui, 1);
            tui.await("a second", s -> s.resultsHeader().matches(".* · ([1-9]|\\d\\d+)\\.\\d s · Esc cancels.*"));
            tui.key(KeyType.Escape);
            TuiRunner.Outcome outcome = tui.awaitOutcome(1);
            assertThat(outcome.cancelled()).isTrue();
            assertThat(outcome.out()).matches("w\\.query:2:\\d+: warning [A-Z_]+: [^\\n]*\\n\\n");
            assertThat(outcome.err()).matches("bprobe: cancelled after \\d+\\.\\d s, in statement 1 of 2 on boot-4\\.2\\n");
        }
    }
}
