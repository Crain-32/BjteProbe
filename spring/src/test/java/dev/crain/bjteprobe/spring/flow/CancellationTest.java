package dev.crain.bjteprobe.spring.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assumptions.assumeThat;

import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.dataflow.FlowSearch;
import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.Primer;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A statement is cancelled by interrupting its thread; what it was building isn't kept, what it finished
 * is, and the next statement answers as with no cancel; the interrupt never outlives the call, never reaches a prime, and
 * a prime's interrupt never reaches a statement. A prime's warming is dropped for good once a user statement starts.
 * The cases that inject a cancel at a chosen check site run in {@code ./gradlew :spring:cancelledGoldenTest} (with the
 * test build's injection on), beside every golden cancelled first.
 */
class CancellationTest {
    private static final String TARGETS = "with domain spring { from method m, m.calls c where m == fixture.proxies.OrderService#place(..) "
            + "select c.target, targets(c), proxied(c), advice(c) }";
    /** Every call site's targets: the index, the model, then a row per call site. */
    private static final String ALL_TARGETS = "with domain spring { from method m, m.calls c select m, c.target, targets(c) }";
    private static final String BEANS = "with domain spring { from bean b select b.name, b.class }";
    /** A cross join of every method with every method: long enough to cancel in its rows. */
    private static final String JOIN = "from method m, method n where m.name == n.name and m != n select m, n";

    private final List<FixtureScan> scans = new ArrayList<>();
    private ExecutorService pool;

    @AfterEach
    void close() {
        if (pool != null) {
            pool.shutdownNow();
        }
        for (FixtureScan scan : scans) {
            Queries.release(scan.scan());
            scan.close();
        }
        // No test leaves the test thread interrupted.
        assertThat(Thread.interrupted()).isFalse();
    }

    private FixtureScan fresh() {
        FixtureScan scan = FixtureScan.of(Fixtures.named("boot-4.2"), true);
        scans.add(scan);
        return scan;
    }

    private static Plan.Statement statement(Scan scan, String text) {
        Parsed parsed = Queries.parse("t", text);
        Checker.Checked checked = Checker.check(parsed.document(), parsed.spans(), Schema.installed(), Optional.of(scan));
        assertThat(checked.problems()).as(text).noneMatch(problem -> problem.isError());
        return checked.statements().getFirst();
    }

    private static String run(Scan scan, String text) {
        return Queries.run("t", text, scan).results().stream().map(Result::render).collect(Collectors.joining("\n"));
    }

    /** What {@code text} gives on a fresh scan. */
    private String freshly(String text) {
        return run(fresh().scan(), text);
    }

    // ---- The interrupt and the call ----

    @Test
    void anInterruptBeforeTheCallCancelsItAndIsConsumed() {
        String expected = freshly(TARGETS);
        Scan scan = fresh().scan();
        Thread.currentThread().interrupt();
        assertThatThrownBy(() -> run(scan, TARGETS)).isInstanceOf(Cancellation.Cancelled.class);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
        assertThat(run(scan, TARGETS)).isEqualTo(expected);
    }

    /**
     * A statement waiting for the scan's lock (held here by a prime step that doesn't return until told) is cancelled at
     * once, not when the lock comes free.
     */
    @Test
    void aStatementWaitingForTheLockIsCancelledAtOnce() throws Exception {
        String expected = freshly(BEANS);
        Scan scan = fresh().scan();
        Evaluator evaluator = Evaluator.of(scan);
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Primer.Job hold = new Primer.Job() {
            @Override
            public boolean step(FunctionContext context, BooleanSupplier stop) {
                holding.countDown();
                try {
                    release.await(2, TimeUnit.MINUTES);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return true;
            }

            @Override
            public int done() {
                return 0;
            }

            @Override
            public int total() {
                return 0;
            }
        };
        pool = Executors.newFixedThreadPool(2);
        Future<Boolean> holder = pool.submit(() -> evaluator.prime(statement(scan, BEANS), hold, () -> false));
        assertThat(holding.await(1, TimeUnit.MINUTES)).isTrue();
        AtomicReference<Thread> worker = new AtomicReference<>();
        Future<Object> waiting = pool.submit(() -> {
            worker.set(Thread.currentThread());
            try {
                return evaluator.run(statement(scan, BEANS));
            } catch (Cancellation.Cancelled cancelled) {
                return Thread.currentThread().isInterrupted() ? "interrupt left" : cancelled;
            }
        });
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
        while (evaluator.waiting() == 0 && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(evaluator.waiting()).as("the statement waits for the lock").isEqualTo(1);
        long interrupted = System.nanoTime();
        worker.get().interrupt();
        Object outcome = waiting.get(1, TimeUnit.MINUTES);
        long took = System.nanoTime() - interrupted;
        assertThat(outcome).isInstanceOf(Cancellation.Cancelled.class);
        assertThat(TimeUnit.NANOSECONDS.toMillis(took)).as("cancelled while the lock is still held").isLessThan(release.getCount() == 1 ? 5_000 : 0);
        assertThat(evaluator.waiting()).isZero();
        release.countDown();
        assertThat(holder.get(1, TimeUnit.MINUTES)).isTrue();
        assertThat(run(scan, BEANS)).isEqualTo(expected);
    }

    /**
     * Interrupts at random moments during statements on a worker, as a front end does: only while the worker is inside
     * its statement, as determined under the lock the worker takes to mark it finished. Whether each run returned or was
     * cancelled, no interrupt is left on the worker afterwards, and every completed answer is the right one.
     *
     * <p>The worker marks itself finished only after {@code run} has returned, so an interrupt can still come in
     * between: after the call's last check site, when the call is over. Such an interrupt is the test's, not one the
     * call left. It is told apart by what the call did, not by when: the worker reads its interrupt, and whether the
     * test sent one, under the lock as it marks itself finished, so none is sent after. A call that returned an answer
     * passed its last check site ({@link Evaluator#run} checks once more before it returns) with no interrupt pending,
     * so one left then came after it, and is cleared. One left after a {@link Cancellation.Cancelled} (the test sends
     * at most one, which the cancel consumes), or one the test never sent, is the call's.
     */
    @Test
    void theInterruptNeverOutlivesTheCall() throws Exception {
        String expected = freshly(ALL_TARGETS);
        Scan scan = fresh().scan();
        pool = Executors.newSingleThreadExecutor();
        Object lock = new Object();
        // Guarded by lock: whether the worker is inside run, and whether the test interrupted it there this round.
        boolean[] inside = new boolean[1];
        boolean[] sent = new boolean[1];
        AtomicReference<Thread> worker = new AtomicReference<>();
        Random random = new Random(22);
        int cancelled = 0;
        int completed = 0;
        for (int round = 0; round < 30; round++) {
            Evaluator evaluator = Evaluator.of(scan);
            Plan.Statement statement = statement(scan, ALL_TARGETS);
            Future<Object> future = pool.submit(() -> {
                worker.set(Thread.currentThread());
                synchronized (lock) {
                    inside[0] = true;
                    sent[0] = false;
                }
                Object outcome;
                try {
                    outcome = evaluator.run(statement);
                } catch (Cancellation.Cancelled stopped) {
                    outcome = stopped;
                }
                boolean left;
                boolean interrupted;
                synchronized (lock) {
                    inside[0] = false;
                    // None comes after this: the test interrupts only while inside, holding the lock.
                    left = Thread.interrupted();
                    interrupted = sent[0];
                }
                if (outcome instanceof Cancellation.Cancelled && !interrupted) {
                    return "cancelled with no interrupt";
                }
                if (left && !(interrupted && outcome instanceof Result)) {
                    // Set after a cancel (only one interrupt is sent), or never sent: the call left it.
                    return "interrupt left";
                }
                // One left after an answer came after the call's last check site: the test's own, cleared above.
                return outcome instanceof Result result ? result.render() : outcome;
            });
            Thread.sleep(random.nextInt(round < 10 ? 3 : 60));
            synchronized (lock) {
                if (inside[0]) {
                    sent[0] = true;
                    worker.get().interrupt();
                }
            }
            Object outcome = future.get(2, TimeUnit.MINUTES);
            assertThat(outcome).isNotEqualTo("interrupt left").isNotEqualTo("cancelled with no interrupt");
            if (outcome instanceof Cancellation.Cancelled) {
                cancelled++;
            } else {
                assertThat(outcome).isEqualTo(expected);
                completed++;
            }
            if (round % 10 == 9) {
                // A fresh scan now and then, so cancels land in cold work too.
                Queries.release(scan);
                scan = fresh().scan();
            }
        }
        assertThat(cancelled).as("some runs were cancelled").isPositive();
        assertThat(completed + cancelled).isEqualTo(30);
        assertThat(run(scan, ALL_TARGETS)).isEqualTo(expected);
    }

    /** A long join is cancelled within its rows, and the next run answers as a fresh one. */
    @Test
    void aJoinIsCancelledInItsRows() throws Exception {
        Scan scan = fresh().scan();
        pool = Executors.newSingleThreadExecutor();
        AtomicReference<Thread> worker = new AtomicReference<>();
        CountDownLatch started = new CountDownLatch(1);
        Future<Object> future = pool.submit(() -> {
            worker.set(Thread.currentThread());
            started.countDown();
            try {
                return run(scan, JOIN);
            } catch (Cancellation.Cancelled stopped) {
                return stopped;
            }
        });
        started.await();
        Thread.sleep(50);
        long at = System.nanoTime();
        worker.get().interrupt();
        Object outcome = future.get(2, TimeUnit.MINUTES);
        long took = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - at);
        if (outcome instanceof Cancellation.Cancelled) {
            assertThat(took).as("time to cancel").isLessThan(2_000);
        }
        assertThat(run(scan, JOIN)).isEqualTo(freshly(JOIN));
    }

    // ---- Cancels at chosen check sites (the test build's injection) ----

    /**
     * Cancelled at each of a spread of check sites of a cold {@code targets(c)} over every call site (index, model,
     * relations, summaries, dataflow, rows), then run uncancelled on the same evaluator: the answer is a fresh run's.
     */
    @Test
    void aCancelledStatementThenTheSameUncancelledEqualsAFreshRun() {
        assumeThat(Cancellation.injectable()).as("the test build's cancellation injection (cancelledGoldenTest)").isTrue();
        String expected = freshly(ALL_TARGETS);
        // How many check sites a cold run passes.
        Scan counted = fresh().scan();
        long before = Cancellation.checked();
        run(counted, ALL_TARGETS);
        long checks = Cancellation.checked() - before;
        assertThat(checks).isGreaterThan(1_000);
        for (long at : new long[] {1, 2, 3, 10, 100, checks / 50, checks / 10, checks / 4, checks / 2, 3 * checks / 4, checks - 2, checks - 1, checks}) {
            Scan scan = fresh().scan();
            Cancellation.injectAfter(at);
            try {
                assertThatThrownBy(() -> run(scan, ALL_TARGETS)).as("cancelled at check " + at).isInstanceOf(Cancellation.Cancelled.class);
            } finally {
                Cancellation.injectAfter(0);
            }
            assertThat(run(scan, ALL_TARGETS)).as("after a cancel at check " + at + " of " + checks).isEqualTo(expected);
            Queries.release(scan);
        }
    }

    /**
     * Cancelled again and again, each time a little further on, until a run finishes: each cancel leaves the evaluator
     * where the next attempt carries on, and the finished answer is a fresh run's.
     */
    @Test
    void repeatedCancelsMakeProgressAndChangeNothing() {
        assumeThat(Cancellation.injectable()).as("the test build's cancellation injection (cancelledGoldenTest)").isTrue();
        String expected = freshly(ALL_TARGETS);
        Scan scan = fresh().scan();
        int cancels = 0;
        String answer = null;
        // Each budget a little larger than the last: a memo cancelled before it finished starts again from nothing (its
        // own work isn't kept, only the nested memos it finished), so a budget smaller than the largest one never ends.
        long budget = 500;
        while (answer == null) {
            Cancellation.injectAfter(budget);
            try {
                answer = run(scan, ALL_TARGETS);
            } catch (Cancellation.Cancelled stopped) {
                cancels++;
            } finally {
                Cancellation.injectAfter(0);
            }
            budget = budget * 5 / 4;
            assertThat(cancels).isLessThan(200);
        }
        assertThat(cancels).isGreaterThan(3);
        assertThat(answer).isEqualTo(expected);
    }

    // ---- Statements and the prime ----

    /**
     * A statement that carries the call-site index on (the prime stopped part way) and is cancelled there keeps the
     * methods it indexed; the prime then finishes the index, and the answers are a fresh scan's.
     */
    @Test
    void aStatementCancelledInTheIndexLeavesItForThePrime() {
        assumeThat(Cancellation.injectable()).as("the test build's cancellation injection (cancelledGoldenTest)").isTrue();
        String expected = freshly(TARGETS);
        Scan scan = fresh().scan();
        Evaluator evaluator = Evaluator.of(scan);
        Primer primer = new CallSiteIndex();
        Plan.Statement primed = statement(scan, "with domain spring { " + primer.query() + " }");
        Primer.Job job = primer.start();
        assertThat(evaluator.prime(primed, job, after(20))).isFalse();
        FlowSearch search = Flows.search(Queries.context(scan));
        int indexedByPrime = search.indexedMethods();
        assertThat(indexedByPrime).isBetween(1, search.methodCount() - 1);
        // Cancel the statement after more and more check sites, until it is cancelled with the index carried on part way.
        long budget = 50;
        while (search.indexedMethods() == indexedByPrime) {
            Cancellation.injectAfter(budget);
            try {
                assertThatThrownBy(() -> run(scan, TARGETS)).isInstanceOf(Cancellation.Cancelled.class);
            } finally {
                Cancellation.injectAfter(0);
            }
            budget = budget * 6 / 5 + 1;
        }
        int indexedByBoth = search.indexedMethods();
        assertThat(indexedByBoth).as("the statement's indexed methods stay").isGreaterThan(indexedByPrime).isLessThan(search.methodCount());
        assertThat(evaluator.prime(primed, job, () -> false)).as("the prime carries on to the end").isTrue();
        assertThat(search.indexedMethods()).isEqualTo(search.methodCount());
        assertThat(run(scan, TARGETS)).isEqualTo(expected);
    }

    /** Interrupting the prime's own thread cancels the prime, and nothing else: the statements after answer as fresh. */
    @Test
    void aPrimesInterruptStopsThePrimeOnly() throws Exception {
        String expected = freshly(TARGETS);
        Scan scan = fresh().scan();
        Prime prime = Queries.prime(scan);
        pool = Executors.newSingleThreadExecutor();
        AtomicReference<Thread> thread = new AtomicReference<>();
        Future<Boolean> ran = pool.submit(() -> {
            thread.set(Thread.currentThread());
            prime.run();
            return Thread.currentThread().isInterrupted();
        });
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(1);
        while (prime.progress().done() < 5 && prime.state() != Prime.State.DONE && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        thread.get().interrupt();
        assertThat(ran.get(1, TimeUnit.MINUTES)).as("the prime consumed its interrupt").isFalse();
        assertThat(prime.state()).isIn(Prime.State.CANCELLED, Prime.State.DONE);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
        assertThat(run(scan, TARGETS)).isEqualTo(expected);
    }

    // ---- Indexing, then warming dropped once a statement starts ----

    @Test
    void aStatementBeforeThePrimeDropsItsWarmingButNotItsIndex() {
        Scan scan = fresh().scan();
        Prime prime = Queries.prime(scan);
        run(scan, BEANS);
        prime.run();
        Prime.Progress progress = prime.progress();
        assertThat(progress.state()).isEqualTo(Prime.State.DONE);
        assertThat(progress.indexed()).isTrue();
        assertThat(progress.warming()).isEqualTo(Prime.Warming.DROPPED);
        assertThat(progress.done()).isEqualTo(progress.total());
        FlowSearch search = Flows.search(Queries.context(scan));
        assertThat(search.indexedMethods()).isEqualTo(search.methodCount()).isPositive();
        // The warming didn't run: the warm query's own relations are built by the statement that needs them.
        assertThat(Evaluator.of(scan).statementStarted()).isTrue();
    }

    @Test
    void withNoStatementTheWarmingRuns() {
        Scan scan = fresh().scan();
        Prime prime = Queries.prime(scan);
        prime.run();
        assertThat(prime.progress().warming()).isEqualTo(Prime.Warming.DONE);
        assertThat(prime.progress().indexed()).isTrue();
    }

    /**
     * A statement that starts while the warming runs cancels it (an interrupt of the warming's thread, consumed there):
     * the prime ends DONE with its warming dropped, its thread isn't left interrupted, and the answers are a fresh
     * scan's. The warming is a cold run of a statement over every call site, so it is caught running in most attempts.
     */
    @Test
    void aStatementDuringTheWarmingCancelsIt() throws Exception {
        String expected = freshly(ALL_TARGETS);
        pool = Executors.newSingleThreadExecutor();
        int dropped = 0;
        for (int attempt = 0; attempt < 5 && dropped < 2; attempt++) {
            Scan scan = fresh().scan();
            Evaluator evaluator = Evaluator.of(scan);
            Plan.Statement warming = statement(scan, ALL_TARGETS);
            CountDownLatch started = new CountDownLatch(1);
            Future<Object[]> warmed = pool.submit(() -> {
                started.countDown();
                Evaluator.Warmed outcome = evaluator.warm(warming);
                return new Object[] {outcome, Thread.currentThread().isInterrupted()};
            });
            started.await();
            Thread.sleep(attempt * 20L);
            String answer = run(scan, ALL_TARGETS);
            Object[] outcome = warmed.get(2, TimeUnit.MINUTES);
            assertThat(outcome[1]).as("the warming's thread is left uninterrupted").isEqualTo(false);
            assertThat(outcome[0]).isIn(Evaluator.Warmed.DROPPED, Evaluator.Warmed.RAN);
            if (outcome[0] == Evaluator.Warmed.DROPPED) {
                dropped++;
            }
            assertThat(answer).isEqualTo(expected);
            assertThat(evaluator.warm(warming)).as("dropped for good").isEqualTo(Evaluator.Warmed.DROPPED);
            assertThat(run(scan, ALL_TARGETS)).isEqualTo(expected);
            Queries.release(scan);
        }
        assertThat(dropped).as("warmings caught running and dropped").isPositive();
    }

    /**
     * Cancelling a prime (and so releasing its scan) while its warming runs stops the warming at its next check site,
     * rather than waiting for it to end: the prime ends CANCELLED, its warming STOPPED, its thread not
     * left interrupted, and the scan answers as a fresh one.
     */
    @Test
    void cancellingAPrimeStopsItsWarming() throws Exception {
        String expected = freshly(ALL_TARGETS);
        pool = Executors.newSingleThreadExecutor();
        int stopped = 0;
        for (int attempt = 0; attempt < 5 && stopped == 0; attempt++) {
            Scan scan = fresh().scan();
            Prime prime = Queries.prime(scan);
            Future<Boolean> ran = pool.submit(() -> {
                prime.run();
                return Thread.currentThread().isInterrupted();
            });
            long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2);
            while (prime.warming() != Prime.Warming.RUNNING && prime.state() != Prime.State.DONE && System.nanoTime() < deadline) {
                Thread.onSpinWait();
            }
            prime.cancel();
            assertThat(ran.get(2, TimeUnit.MINUTES)).as("the prime's thread is left uninterrupted").isFalse();
            if (prime.state() == Prime.State.CANCELLED) {
                assertThat(prime.warming()).isEqualTo(Prime.Warming.STOPPED);
                assertThat(prime.indexed()).isTrue();
                stopped++;
            } else {
                assertThat(prime.state()).isEqualTo(Prime.State.DONE);
            }
            assertThat(run(scan, ALL_TARGETS)).isEqualTo(expected);
        }
        assertThat(stopped).as("warmings caught running and stopped").isPositive();
    }

    /** True from the {@code n}th question on. */
    private static BooleanSupplier after(int n) {
        int[] asked = new int[1];
        return () -> ++asked[0] >= n;
    }
}
