package dev.crain.bjteprobe.spring.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.dataflow.FlowSearch;
import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.query.Queries;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Primer;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.spring.FixtureScan;
import dev.crain.bjteprobe.testkit.Fixtures;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The call-site prime (cli-index): {@code Queries.prime} builds what the first {@code targets(c)} statement would, under
 * the same keys, so that statement indexes nothing; a statement during a prime builds only what's left; cancelling or
 * releasing stops it between two methods; a released scan can be collected with its index. The goldens with the prime are
 * {@code ./gradlew :spring:primedGoldenTest} and {@code primedBesideGoldenTest}.
 */
class CallSiteIndexTest {
    private static final String TARGETS = "with domain spring { from method m, m.calls c where m == fixture.proxies.OrderService#place(..) "
            + "select c.target, targets(c), proxied(c), advice(c) }";
    private static final String CALLERS = "with domain spring { from method m, m.callers c where m.owner == fixture.proxies.OrderService "
            + "select m, c }";

    private FixtureScan scan;

    @AfterEach
    void close() {
        if (scan != null) {
            Queries.release(scan.scan());
            scan.close();
        }
    }

    private static FixtureScan fresh() {
        return FixtureScan.of(Fixtures.named("boot-4.2"), true);
    }

    /** The statement's rendered results, and how many methods this thread indexed running it. */
    private record Ran(String rendered, long indexed) {
    }

    private static Ran run(Scan scan, String text) {
        long before = FlowSearch.indexedByThisThread();
        String rendered = Queries.run("t", text, scan).results().stream().map(Result::render).collect(Collectors.joining("\n"));
        return new Ran(rendered, FlowSearch.indexedByThisThread() - before);
    }

    /** What {@code text} gives on a scan no prime touched, and how many methods it indexed. */
    private static Ran unprimed(String text) {
        try (FixtureScan other = fresh()) {
            try {
                return run(other.scan(), text);
            } finally {
                Queries.release(other.scan());
            }
        }
    }

    @Test
    void afterAPrimeTheFirstTargetsStatementIndexesNothing() {
        Ran cold = unprimed(TARGETS);
        assertThat(cold.indexed()).as("a cold statement builds the index").isPositive();

        scan = fresh();
        Prime prime = Queries.prime(scan.scan());
        prime.run();
        assertThat(prime.state()).isEqualTo(Prime.State.DONE);
        assertThat(prime.failure()).isEmpty();
        Prime.Progress progress = prime.progress();
        // Every application method, then m.callers' index, then the primer's query.
        assertThat(progress.total()).isEqualTo(cold.indexed() + 2);
        assertThat(progress.done()).isEqualTo(progress.total());

        Ran primed = run(scan.scan(), TARGETS);
        assertThat(primed.indexed()).as("the primed statement finds the index built").isZero();
        assertThat(primed.rendered()).isEqualTo(cold.rendered());
    }

    @Test
    void thePrimedIndexIsTheOneTheSearchKeyNames() {
        scan = fresh();
        Queries.prime(scan.scan()).run();
        // Java code's context has default settings and no assumptions: the key a default statement's search is kept under.
        FlowSearch search = Flows.search(Queries.context(scan.scan()));
        assertThat(search.indexedMethods()).isEqualTo(search.methodCount()).isPositive();
    }

    @Test
    void mCallersAfterAPrimeIsTheSame() {
        Ran cold = unprimed(CALLERS);
        scan = fresh();
        Queries.prime(scan.scan()).run();
        Ran primed = run(scan.scan(), CALLERS);
        assertThat(primed.indexed()).isZero();
        assertThat(primed.rendered()).isEqualTo(cold.rendered());
    }

    @Test
    void aPrimeOfGivenSettingsAndAssumptionsPrimesTheirKey() {
        String deep = "with ignoreDeadCode, domain spring { from method m, m.calls c where m == fixture.proxies.OrderService#announce(..) "
                + "select c.target, targets(c) assuming profiles(\"mail\") }";
        Ran cold = unprimed(deep);
        scan = fresh();
        Prime prime = Queries.prime(scan.scan(), "ignoreDeadCode", "profiles(\"mail\")");
        prime.run();
        assertThat(prime.state()).isEqualTo(Prime.State.DONE);
        Ran primed = run(scan.scan(), deep);
        assertThat(primed.indexed()).isZero();
        assertThat(primed.rendered()).isEqualTo(cold.rendered());
        // A statement without ignoreDeadCode and the assumption reads another search: not primed.
        assertThat(run(scan.scan(), TARGETS).indexed()).isPositive();
    }

    @Test
    void settingsThatDontCheckAreRefused() {
        scan = fresh();
        assertThatThrownBy(() -> Queries.prime(scan.scan(), "noSuchSetting 3", "")).isInstanceOf(Queries.QueryException.class)
                .hasMessageContaining("UNKNOWN_SETTING");
        assertThatThrownBy(() -> Queries.prime(scan.scan(), "flowDepth 3 { from method m select m } with flowDepth 4", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPrimeNotRunBuildsNothing() {
        scan = fresh();
        Prime prime = Queries.prime(scan.scan());
        assertThat(prime.state()).isEqualTo(Prime.State.WAITING);
        assertThat(prime.progress().done()).isZero();
        assertThat(run(scan.scan(), TARGETS).indexed()).isPositive();
    }

    /** The first step stops after {@code methods} of the index's methods: the statement then indexes the rest. */
    @Test
    void aStatementStoppingAPrimeMidIndexBuildsOnlyWhatIsLeft() {
        Ran cold = unprimed(TARGETS);
        scan = fresh();
        Evaluator evaluator = Evaluator.of(scan.scan());
        Primer primer = new CallSiteIndex();
        Plan.Statement statement = statement(primer, scan.scan());
        Primer.Job job = primer.start();
        int methods = 7;
        // Asked once after the model is built, then after each method.
        assertThat(evaluator.prime(statement, job, after(methods + 1))).isFalse();
        assertThat(job.done()).isEqualTo(methods);
        assertThat(job.total()).isEqualTo(cold.indexed() + 1);

        Ran primed = run(scan.scan(), TARGETS);
        assertThat(primed.indexed()).isEqualTo(cold.indexed() - methods);
        assertThat(primed.rendered()).isEqualTo(cold.rendered());
        // The prime carries on: only m.callers is left.
        assertThat(job.done()).isEqualTo(job.total() - 1);
        long before = FlowSearch.indexedByThisThread();
        assertThat(evaluator.prime(statement, job, () -> false)).isTrue();
        assertThat(FlowSearch.indexedByThisThread()).isEqualTo(before);
        assertThat(job.done()).isEqualTo(job.total());
    }

    /** A statement waiting for the lock stops the prime's step after its current method. */
    @Test
    void aWaitingStatementStopsAStep() throws Exception {
        scan = fresh();
        Evaluator evaluator = Evaluator.of(scan.scan());
        Primer primer = new CallSiteIndex();
        Plan.Statement statement = statement(primer, scan.scan());
        Primer.Job job = primer.start();
        Thread[] statementThread = new Thread[1];
        String[] rendered = new String[1];
        AtomicInteger asked = new AtomicInteger();
        // At the third question, start a statement and wait until it is waiting for the lock: the step must then stop.
        BooleanSupplier stop = () -> {
            if (asked.incrementAndGet() == 3) {
                statementThread[0] = new Thread(() -> rendered[0] = run(scan.scan(), TARGETS).rendered());
                statementThread[0].start();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                while (evaluator.waiting() == 0 && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
            }
            return false;
        };
        assertThat(evaluator.prime(statement, job, stop)).isFalse();
        // The third question started it; the fourth, after the next method, found it waiting.
        assertThat(asked.get()).isEqualTo(3);
        assertThat(job.done()).isEqualTo(3);
        statementThread[0].join(TimeUnit.MINUTES.toMillis(2));
        assertThat(rendered[0]).isEqualTo(unprimed(TARGETS).rendered());
    }

    @Test
    void aCancelledPrimeStopsAndAStatementBuildsTheRest() throws Exception {
        Ran cold = unprimed(TARGETS);
        scan = fresh();
        Prime never = Queries.prime(scan.scan());
        never.cancel();
        assertThat(never.await(1, TimeUnit.SECONDS)).isTrue();
        assertThat(never.state()).isEqualTo(Prime.State.CANCELLED);
        // Cancelled before it started: running it does nothing.
        never.run();
        never.start();
        assertThat(never.state()).isEqualTo(Prime.State.CANCELLED);
        assertThat(never.progress().done()).isZero();

        Prime prime = Queries.prime(scan.scan()).start();
        waitForProgress(prime, 3);
        prime.cancel();
        assertThat(prime.await(2, TimeUnit.MINUTES)).isTrue();
        assertThatThrownBy(prime::run).isInstanceOf(IllegalStateException.class);
        int done = prime.progress().done();
        int total = prime.progress().total();
        Ran primed = run(scan.scan(), TARGETS);
        assertThat(primed.rendered()).isEqualTo(cold.rendered());
        if (prime.state() == Prime.State.CANCELLED) {
            assertThat(done).isLessThan(total);
            assertThat(primed.indexed()).isEqualTo(Math.max(0, total - 2 - done));
        } else {
            // The index was quicker than the cancel.
            assertThat(prime.state()).isEqualTo(Prime.State.DONE);
        }
    }

    @Test
    void releasingAScanCancelsItsPrimeAndForgetsIt() throws Exception {
        scan = fresh();
        Prime prime = Queries.prime(scan.scan()).start();
        waitForProgress(prime, 3);
        assertThat(Queries.release(scan.scan())).isTrue();
        assertThat(prime.await(2, TimeUnit.MINUTES)).isTrue();
        assertThat(prime.state()).isIn(Prime.State.CANCELLED, Prime.State.DONE);
        assertThat(Evaluator.known(scan.scan())).isFalse();
        assertThat(Queries.release(scan.scan())).isFalse();

        // A prime made before the release doesn't run after it.
        FixtureScan other = fresh();
        try {
            Prime late = Queries.prime(other.scan());
            Queries.release(other.scan());
            // The release cancelled it: nothing waits for it.
            assertThat(late.await(10, TimeUnit.SECONDS)).isTrue();
            late.run();
            assertThat(late.state()).isEqualTo(Prime.State.CANCELLED);
            assertThat(late.progress().done()).isZero();
        } finally {
            other.close();
        }
        // The scan still answers: a new evaluator builds again.
        assertThat(run(scan.scan(), TARGETS).rendered()).isEqualTo(unprimed(TARGETS).rendered());
    }

    /**
     * Whether {@code thread} waits for the scan's lock: a {@link java.util.concurrent.locks.ReentrantLock} (so a statement
     * waiting for it can be cancelled), which parks it (WAITING), or a monitor, which blocks it (BLOCKED).
     */
    private static boolean queued(Thread thread) {
        Thread.State state = thread.getState();
        return state == Thread.State.BLOCKED || state == Thread.State.WAITING;
    }

    /**
     * A release while a statement (here a prime's step) runs waits for it, and the evaluator a statement reaches through
     * {@code Queries.context} meanwhile is the one released, not a new one keeping the scan (were the release to take the
     * evaluator out of the map first, the running statement would register a new one).
     */
    @Test
    void aReleaseDuringAStatementLeavesNoEvaluator() throws Exception {
        scan = fresh();
        Evaluator evaluator = Evaluator.of(scan.scan());
        Primer primer = new CallSiteIndex();
        Plan.Statement statement = statement(primer, scan.scan());
        Thread[] releasing = new Thread[1];
        Primer.Job job = new Primer.Job() {
            @Override
            public boolean step(dev.crain.bjteprobe.query.schema.FunctionContext context, BooleanSupplier stop) {
                releasing[0] = new Thread(() -> Queries.release(scan.scan()));
                releasing[0].start();
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                while (!queued(releasing[0]) && System.nanoTime() < deadline) {
                    Thread.onSpinWait();
                }
                assertThat(queued(releasing[0])).as("the release waits for the scan's lock").isTrue();
                // What BeanFields.of, LiveCode.of and the like do from inside a statement.
                Queries.context(scan.scan()).memo("cli-index test", () -> "kept");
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
        assertThat(evaluator.prime(statement, job, () -> false)).isTrue();
        releasing[0].join(TimeUnit.MINUTES.toMillis(1));
        assertThat(Evaluator.known(scan.scan())).isFalse();
        assertThat(evaluator.forgotten()).isTrue();
    }

    /**
     * A statement queued on the scan's evaluator when the scan is released runs on that evaluator, whichever gets the
     * lock first, and registers no new one, even where the release wins the lock (its {@code Queries.context} must not
     * register a new evaluator then).
     */
    @Test
    void aStatementQueuedAtAReleaseLeavesNoEvaluator() throws Exception {
        String expected = unprimed(TARGETS).rendered();
        for (int attempt = 0; attempt < 4; attempt++) {
            int first = attempt % 2;
            FixtureScan made = fresh();
            Scan released = made.scan();
            Evaluator evaluator = Evaluator.of(released);
            Plan.Statement statement = statement(new CallSiteIndex(), released);
            String[] rendered = new String[1];
            Thread[] threads = new Thread[2];
            Primer.Job job = new Primer.Job() {
                @Override
                public boolean step(dev.crain.bjteprobe.query.schema.FunctionContext context, BooleanSupplier stop) {
                    threads[0] = new Thread(() -> rendered[0] = run(released, TARGETS).rendered());
                    threads[1] = new Thread(() -> Queries.release(released));
                    // Queued in either order: which one the monitor wakes first isn't specified.
                    long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                    for (int i : first == 0 ? new int[] {0, 1} : new int[] {1, 0}) {
                        threads[i].start();
                        while (!queued(threads[i]) && System.nanoTime() < deadline) {
                            Thread.onSpinWait();
                        }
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
            evaluator.prime(statement, job, () -> false);
            threads[0].join(TimeUnit.MINUTES.toMillis(2));
            threads[1].join(TimeUnit.MINUTES.toMillis(2));
            assertThat(rendered[0]).isEqualTo(expected);
            assertThat(Evaluator.known(released)).as("attempt " + attempt).isFalse();
            made.close();
        }
    }

    /**
     * Java code reading facts on another thread, inside a memo's compute (which holds the fact store's lock), reaches
     * {@code Queries.context} while a prime's step holds the evaluator's lock and waits for that store: no deadlock, since
     * {@code Evaluator.store} doesn't take the evaluator's lock.
     */
    @Test
    void javaCodeReadingFactsBesideAPrimeStepDoesntDeadlock() throws Exception {
        scan = fresh();
        Evaluator evaluator = Evaluator.of(scan.scan());
        Plan.Statement statement = statement(new CallSiteIndex(), scan.scan());
        java.util.concurrent.CountDownLatch holding = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch stepping = new java.util.concurrent.CountDownLatch(1);
        Thread java = new Thread(() -> Queries.context(scan.scan()).memo("cli-index java", () -> {
            holding.countDown();
            try {
                stepping.await();
                // Wait until the step is waiting for this store's lock.
                Thread.sleep(200);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            Queries.context(scan.scan());
            return "java";
        }));
        java.setDaemon(true);
        java.start();
        assertThat(holding.await(1, TimeUnit.MINUTES)).isTrue();
        Primer.Job job = new Primer.Job() {
            @Override
            public boolean step(dev.crain.bjteprobe.query.schema.FunctionContext context, BooleanSupplier stop) {
                stepping.countDown();
                context.memo("cli-index step", () -> "step");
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
        Thread step = new Thread(() -> evaluator.prime(statement, job, () -> false));
        step.setDaemon(true);
        step.start();
        step.join(TimeUnit.SECONDS.toMillis(30));
        java.join(TimeUnit.SECONDS.toMillis(30));
        if (step.isAlive() || java.isAlive()) {
            // Deadlocked: releasing the scan would wait for the step forever, so it is left to the JVM's end.
            scan = null;
        }
        assertThat(step.isAlive()).as("the prime's step finished").isFalse();
        assertThat(java.isAlive()).as("the Java code finished").isFalse();
    }

    @Test
    void aReleasedScanIsCollectedWithItsIndex() throws Exception {
        List<WeakReference<?>> refs = primedThenReleased(true);
        for (WeakReference<?> ref : refs) {
            assertThat(collected(ref)).as("collected: " + ref).isTrue();
        }
    }

    /** Builds a scan, runs a statement and a prime on it, releases it if {@code release}, and keeps only weak references. */
    private static List<WeakReference<?>> primedThenReleased(boolean release) throws Exception {
        FixtureScan made = fresh();
        Scan scan = made.scan();
        Prime prime = Queries.prime(scan).start();
        assertThat(prime.await(2, TimeUnit.MINUTES)).isTrue();
        run(scan, TARGETS);
        FlowSearch search = Flows.search(Queries.context(scan));
        List<WeakReference<?>> refs = List.of(new WeakReference<>(scan), new WeakReference<>(Evaluator.of(scan)), new WeakReference<>(search),
                new WeakReference<>(made.index()));
        if (release) {
            Queries.release(scan);
        }
        made.close();
        return refs;
    }

    private static boolean collected(WeakReference<?> ref) throws InterruptedException {
        for (int i = 0; i < 100 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(20);
        }
        return ref.get() == null;
    }

    private static void waitForProgress(Prime prime, int done) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.MINUTES.toNanos(2);
        while (prime.progress().done() < done && prime.state() != Prime.State.DONE && System.nanoTime() < deadline) {
            Thread.sleep(0, 100_000);
        }
    }

    /** True from the {@code n}th question on. */
    private static BooleanSupplier after(int n) {
        AtomicInteger asked = new AtomicInteger();
        return () -> asked.incrementAndGet() >= n;
    }

    private static Plan.Statement statement(Primer primer, Scan scan) {
        Parsed parsed = Queries.parse("<prime>", "with domain " + primer.domain() + " { " + primer.query() + " }");
        Checker.Checked checked = Checker.check(parsed.document(), parsed.spans(), Schema.installed(), Optional.of(scan));
        assertThat(checked.hasErrors()).isFalse();
        return checked.statements().getFirst();
    }

    /** The primed golden tasks run every class that runs a golden query file. */
    @Test
    void thePrimedGoldenTasksRunEveryGoldenClass() throws IOException {
        Set<String> running = new TreeSet<>();
        try (Stream<Path> files = Files.walk(Path.of("src/test/java"))) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                String name = file.getFileName().toString().replace(".java", "");
                if (!name.equals("QueryFile") && !name.equals("CallSiteIndexTest") && Files.readString(file).contains("QueryFile.run(")) {
                    running.add(name);
                }
            }
        }
        String build = Files.readString(Path.of("build.gradle.kts"));
        Matcher list = Pattern.compile("val goldenClasses = listOf\\(([^)]*)\\)").matcher(build);
        assertThat(list.find()).isTrue();
        Set<String> listed = new TreeSet<>();
        Matcher quoted = Pattern.compile("\"(\\w+)\"").matcher(list.group(1));
        while (quoted.find()) {
            listed.add(quoted.group(1));
        }
        assertThat(listed).isEqualTo(running);
    }
}
