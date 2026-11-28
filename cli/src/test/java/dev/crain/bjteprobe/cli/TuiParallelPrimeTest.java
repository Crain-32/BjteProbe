package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.input.KeyType;
import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The TUI primes each scan on a thread of its own from a pool of at most 5, and further scans wait, in order; each scan
 * keeps its own {@code indexing (n/m)}. Statements run on every scan while the scans prime, and their answers are the
 * one-shot command's.
 */
class TuiParallelPrimeTest {
    @TempDir
    Path dir;

    /** Seven scans: the three fixtures, and four more of boot-4.2 under other names, each its own scan and evaluator. */
    private List<String> sources() {
        List<String> sources = new ArrayList<>();
        for (String fixture : List.of("boot-2.7", "boot-3.5", "boot-4.2")) {
            sources.add(Cli.classpath(Fixtures.named(fixture), "main", dir).toString());
        }
        Path boot42 = dir.resolve("boot-4.2.classpath");
        for (int i = 1; i <= 4; i++) {
            Path copy = dir.resolve("copy" + i + ".classpath");
            try {
                Files.copy(boot42, copy);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            sources.add(copy.toString());
        }
        return sources;
    }

    @Test
    void atMostFiveScansPrimeAtOnceTheRestWaitAndAnswersAreTheOneShotCommands() {
        Cli.write(dir.resolve("q.query"), TuiTest.QUERY);
        List<String> sources = sources();
        List<String> args = new ArrayList<>();
        args.add("--sources");
        args.addAll(sources);
        args.add("--query-file");
        args.add("q.query");
        CountDownLatch gate = new CountDownLatch(1);
        try (TuiDriver tui = TuiDriver.start(new TerminalSize(120, 40), started -> started.scans().indexGate = gate, dir, args.toArray(String[]::new))) {
            TuiScans scans = tui.tui.scans();
            // Every scan loads; five take a thread each and wait at the gate; two wait for a thread.
            tui.await("five priming", s -> scans.priming.get() == TuiScans.PRIMING && s.scans().stream().noneMatch(TuiScans.Entry::isLoading));
            Tui.Snapshot held = tui.settle();
            assertThat(scans.priming.get()).isEqualTo(5);
            assertThat(held.scanStatuses()).hasSize(7).allSatisfy(status -> assertThat(status).contains(": indexing ("));
            assertThat(held.scans()).allSatisfy(entry -> assertThat(entry.primes()).hasSize(1)
                    .allSatisfy(prime -> assertThat(prime.progress().state()).isEqualTo(Prime.State.WAITING)));

            // Open the gate and run the buffer on every scan while they prime, in parallel.
            gate.countDown();
            tui.shift(KeyType.F5);
            TuiRunner.Outcome during = tui.awaitOutcome(1);
            Tui.Snapshot ready = tui.awaitReady();
            assertThat(ready.scans()).allSatisfy(entry -> assertThat(entry.primes())
                    .allSatisfy(prime -> assertThat(prime.progress().state()).isEqualTo(Prime.State.DONE)));
            assertThat(scans.most.get()).isEqualTo(5);
            tui.shift(KeyType.F5);
            TuiRunner.Outcome after = tui.awaitOutcome(2);

            List<String> oneShot = new ArrayList<>(args);
            Cli.Ran expected = Cli.run(dir, "", oneShot.toArray(String[]::new));
            assertThat(expected.status()).isZero();
            assertThat(during.status()).isZero();
            assertThat(during.out()).isEqualTo(expected.out()).contains("== copy4 ==", "targets(c)");
            assertThat(after.out()).isEqualTo(expected.out());
            assertThat(after.err()).isEqualTo(during.err()).isEqualTo(expected.err());
        }
    }

    /**
     * Parallel priming together with the prime's indexing/warming split and cancelling: five scans prime at once while
     * statements run on them, two long ones are cancelled, and a scan is dropped mid-prime. Every scan left ends
     * {@code ready} with its index complete, and the answers during and after are the one-shot command's.
     */
    @Test
    void scansPrimeInParallelWhileStatementsRunAreCancelledAndAScanIsDropped() {
        Cli.write(dir.resolve("q.query"), TuiTest.QUERY);
        Cli.write(dir.resolve("long.query"), TuiCancelTest.LONG + "\n");
        List<String> sources = sources().subList(0, 6);
        List<String> args = new ArrayList<>();
        args.add("--sources");
        args.addAll(sources);
        CountDownLatch gate = new CountDownLatch(1);
        List<String> withFile = new ArrayList<>(args);
        withFile.add("--query-file");
        withFile.add("long.query");
        try (TuiDriver tui = TuiDriver.start(new TerminalSize(160, 40), started -> started.scans().indexGate = gate, dir, withFile.toArray(String[]::new))) {
            List<TuiRunner.Outcome> outcomes = new java.util.concurrent.CopyOnWriteArrayList<>();
            tui.tui.runner().observer = outcomes::add;
            TuiScans scans = tui.tui.scans();
            tui.await("five priming", s -> scans.priming.get() == TuiScans.PRIMING && s.scans().stream().noneMatch(TuiScans.Entry::isLoading));
            List<TuiScans.Entry> all = tui.settle().scans();
            TuiScans.Entry dropped = all.get(3);
            assertThat(dropped.name()).isEqualTo("copy1");
            dev.crain.bjteprobe.core.Scan droppedScan = dropped.scan().orElseThrow();

            // 1: the long statement on boot-2.7, whose prime hasn't started.
            tui.key(KeyType.F5);
            tui.await("run 1", s -> tui.tui.runner().running().isPresent());
            // Drop copy1 (one of the five at the gate), then let the primes go, beside the long statement.
            tui.times(3, KeyType.F2).key(KeyType.F8).type("y");
            tui.await("dropped", s -> s.scans().size() == 5);
            gate.countDown();
            tui.await("four or more priming", s -> scans.priming.get() >= 4);
            // 2: the buffer on every scan left, queued behind 1; then 1 is cancelled, and 2 runs while they prime.
            tui.ctrl('p').type("q.query\n");
            tui.await("opened", s -> s.buffer().equals(TuiTest.QUERY));
            tui.shift(KeyType.F5);
            tui.key(KeyType.Escape);
            TuiRunner.Outcome during = tui.awaitOutcome(2);
            // 3: the long statement again, on copy2 (active since the drop), cancelled.
            tui.ctrl('p').type("long.query\n");
            tui.await("opened", s -> s.buffer().equals(TuiCancelTest.LONG + "\n"));
            tui.key(KeyType.F5);
            tui.await("run 3", s -> tui.tui.runner().running().map(r -> r.request().id() == 3).orElse(false));
            tui.key(KeyType.Escape);
            tui.awaitOutcome(3);

            Tui.Snapshot ready = tui.awaitReady();
            tui.await("released", s -> dropped.released());
            assertThat(dev.crain.bjteprobe.query.eval.Evaluator.known(droppedScan)).isFalse();
            assertThat(scans.most.get()).isEqualTo(5);
            assertThat(ready.scans()).extracting(TuiScans.Entry::name).containsExactly("boot-2.7", "boot-3.5", "boot-4.2", "copy2", "copy3");
            assertThat(ready.scans()).allSatisfy(entry -> assertThat(entry.primes()).allSatisfy(prime -> {
                assertThat(prime.progress().state()).as(entry.name()).isEqualTo(Prime.State.DONE);
                assertThat(prime.indexed()).as(entry.name()).isTrue();
                assertThat(prime.warming()).as(entry.name()).isIn(Prime.Warming.DONE, Prime.Warming.DROPPED);
            }));
            // boot-2.7's statement started before its prime: its warming was dropped, never run.
            assertThat(ready.scans().getFirst().primes().getFirst().warming()).isEqualTo(Prime.Warming.DROPPED);

            tui.ctrl('p').type("q.query\n");
            tui.await("opened", s -> s.buffer().equals(TuiTest.QUERY));
            tui.shift(KeyType.F5);
            TuiRunner.Outcome after = tui.awaitOutcome(4);
            assertThat(outcomes).extracting(outcome -> outcome.request().id()).containsExactly(1L, 2L, 3L, 4L);
            assertThat(outcomes.get(0).cancelled()).isTrue();
            assertThat(outcomes.get(2).cancelled()).isTrue();

            List<String> oneShot = new ArrayList<>(List.of("--sources"));
            sources.stream().filter(source -> !source.endsWith("copy1.classpath")).forEach(oneShot::add);
            oneShot.addAll(List.of("--query-file", "q.query"));
            Cli.Ran expected = Cli.run(dir, "", oneShot.toArray(String[]::new));
            assertThat(expected.status()).isZero();
            assertThat(during.status()).isZero();
            assertThat(during.out()).isEqualTo(expected.out()).contains("== copy3 ==").doesNotContain("== copy1 ==");
            assertThat(after.out()).isEqualTo(expected.out());
            assertThat(after.err()).isEqualTo(during.err()).isEqualTo(expected.err());
        }
    }
}
