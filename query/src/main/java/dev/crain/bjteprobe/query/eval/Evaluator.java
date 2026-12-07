package dev.crain.bjteprobe.query.eval;

import dev.crain.bjteprobe.core.Applicability;
import dev.crain.bjteprobe.core.Assumption;
import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Diagnostic;
import dev.crain.bjteprobe.core.Evidence;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Location;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.Builtins;
import dev.crain.bjteprobe.query.schema.AttrSym;
import dev.crain.bjteprobe.query.schema.CoarseKey;
import dev.crain.bjteprobe.query.schema.FlowDef;
import dev.crain.bjteprobe.query.schema.FunctionContext;
import dev.crain.bjteprobe.query.schema.ReadCheck;
import dev.crain.bjteprobe.query.schema.Reads;
import dev.crain.bjteprobe.query.schema.FunctionDef;
import dev.crain.bjteprobe.query.schema.Matcher;
import dev.crain.bjteprobe.query.schema.MultiAttr;
import dev.crain.bjteprobe.query.schema.MemberRef;
import dev.crain.bjteprobe.query.schema.PartialOrder;
import dev.crain.bjteprobe.query.schema.Primer;
import dev.crain.bjteprobe.query.schema.QType;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Rows;
import dev.crain.bjteprobe.query.schema.Domains;
import dev.crain.bjteprobe.query.schema.Schema;
import dev.crain.bjteprobe.query.schema.SettingDef;
import dev.crain.bjteprobe.query.text.Printer;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Runs checked statements against one scan. Facts come from a {@link FactStore} per version context: the scan's own,
 * and one for each set of versions statements assume. Each is extracted once and kept, whatever the query.
 *
 * <p>A row holds when all its bindings hold and its {@code where} is TRUE. Its label (completeness, evidence,
 * assumptions) is the union of everything that decided it: for {@code a and b} that is false because {@code a} is,
 * only {@code a}'s; likewise for {@code or}. A column whose value doesn't exist (a FALSE fact) drops its row too.
 */
public final class Evaluator {
    private static final Map<Scan, Evaluator> BY_SCAN = Collections.synchronizedMap(new WeakHashMap<>());
    /** The evaluator running a statement or prime step on this thread, if any ({@link #of}). */
    private static final ThreadLocal<Evaluator> RUNNING = new ThreadLocal<>();

    /** Weak, because the evaluator is the value of a weak map keyed by the scan. */
    private final WeakReference<Scan> scan;
    private final Schema schema;
    private final Map<List<Applicability.InRange>, FactStore> stores = new HashMap<>();
    private volatile ExtractionProbe probe;
    /**
     * For each partitioned relation's rows (one list per version context and settings, kept as long as the scan), what
     * its partitions marked partial or that a diagnostic is about share, and which diagnostics a read with some filter
     * values shows ({@link Run#shown}, {@link Run#declared}): both depend on the rows and those values alone, so they are
     * worked out once for the scan, not once per statement. Read and written under {@link #run}'s lock.
     */
    private final Map<Rows<?>, Map<Object, Map<Attr<?, ?>, Set<Object>>>> shared = new IdentityHashMap<>();
    private final Map<Rows<?>, Map<List<List<Map<Attr<?, ?>, Set<Object>>>>, List<Diagnostic>>> kept = new IdentityHashMap<>();
    /** Statements waiting for this evaluator's lock: a prime gives it up for them between two units of its work. */
    private final AtomicInteger waiting = new AtomicInteger();
    /** How to cancel each prime running on this scan: {@link #forget} cancels them. */
    private final Set<Runnable> primes = new CopyOnWriteArraySet<>();
    /** {@link #forget} has dropped this evaluator's scan: a prime stops, and none starts. */
    private volatile boolean forgotten;
    /**
     * The scan's lock: one statement or prime step at a time. A {@link ReentrantLock} rather than the evaluator's monitor,
     * so a statement waiting for it can be cancelled ({@link ReentrantLock#lockInterruptibly}).
     */
    private final ReentrantLock lock = new ReentrantLock();
    /**
     * A statement has started on this scan ({@link #run}): a prime's warming ({@link #warm}) is dropped for good from
     * here, and one running is cancelled. Written under {@link #warmingLock}.
     */
    private volatile boolean statementStarted;
    /** Guards {@link #warming} and {@link #warmingCancelled}, so the interrupt that drops a warming reaches no other work. */
    private final Object warmingLock = new Object();
    /** The thread running a prime's warming on this scan, if one is. */
    private Thread warming;
    /** Whether a statement or a cancel interrupted {@link #warming}'s thread to stop it: consumed when it ends. */
    private boolean warmingCancelled;

    private Evaluator(Scan scan, Schema schema) {
        this.scan = new WeakReference<>(scan);
        this.schema = schema;
    }

    /** The evaluator for {@code scan} with the installed schema, shared while the scan is reachable. */
    public static Evaluator of(Scan scan) {
        return of(scan, Schema.installed());
    }

    /** As {@link #of(Scan)}; a schema other than the one cached for the scan gets an evaluator of its own. */
    public static Evaluator of(Scan scan, Schema schema) {
        // Inside a statement or prime step, the scan's evaluator is the one running it, even once forget has dropped it:
        // a statement queued on it when the scan was released must not register a new one, which would keep the scan.
        Evaluator running = RUNNING.get();
        if (running != null && running.schema == schema && running.scan.get() == scan) {
            return running;
        }
        synchronized (BY_SCAN) {
            Evaluator known = BY_SCAN.get(scan);
            if (known != null && known.schema == schema) {
                return known;
            }
            Evaluator created = new Evaluator(scan, schema);
            if (known == null) {
                BY_SCAN.put(scan, created);
            }
            return created;
        }
    }

    /**
     * Forgets {@code scan}: its evaluator is no longer shared, every prime running on it is cancelled, and the facts and
     * memos it kept are dropped, once a statement running on it has finished. A front end calls it when it drops a scan,
     * so the scan and what was built for it can be collected even where a memo holds the scan itself, which would keep
     * the weak map's entry. Returns whether the scan had an evaluator.
     */
    public static boolean forget(Scan scan) {
        Evaluator known = BY_SCAN.get(scan);
        if (known == null) {
            return false;
        }
        known.forgotten = true;
        known.primes.forEach(Runnable::run);
        known.lock.lock();
        try {
            // Removed only once a running statement or prime step has finished: until then, its own Evaluator.of (through
            // Queries.context, say) finds this evaluator rather than registering a new one that would keep the scan.
            BY_SCAN.remove(scan, known);
            synchronized (known.stores) {
                known.stores.clear();
            }
            known.shared.clear();
            known.kept.clear();
        } finally {
            known.lock.unlock();
        }
        return true;
    }

    /** Whether {@code scan} has a shared evaluator: for tests of {@link #forget}. */
    public static boolean known(Scan scan) {
        return BY_SCAN.containsKey(scan);
    }

    /**
     * One step of a prime ({@link Primer.Job#step}), under this evaluator's lock, with {@code statement}'s context as a
     * statement running it would have, though its query isn't run: what the step memoises is what that statement would.
     * The step returns early once {@code stop} says so or a statement is waiting for the lock, so a statement waits for
     * at most one unit of the prime's work. Returns whether the prime's work is all done.
     */
    public boolean prime(Plan.Statement statement, Primer.Job job, BooleanSupplier stop) {
        lock.lock();
        try {
            if (forgotten) {
                return false;
            }
            return running(() -> job.step(new Run(statement), () -> waiting.get() > 0 || stop.getAsBoolean()));
        } finally {
            lock.unlock();
        }
    }

    /** {@code work}, with this evaluator as the one {@link #of} gives on this thread for its scan. */
    private <T> T running(Supplier<T> work) {
        Evaluator outer = RUNNING.get();
        RUNNING.set(this);
        try {
            return work.get();
        } finally {
            if (outer == null) {
                RUNNING.remove();
            } else {
                RUNNING.set(outer);
            }
        }
    }

    /** What {@link #warm} did. */
    public enum Warmed {
        /** The statement ran, and what it builds on first use is built. */
        RAN,
        /** A user statement had started on the scan, before or during it: warming is dropped for good. */
        DROPPED,
        /** {@link #forget} had dropped the scan. */
        FORGOTTEN,
        /** The prime running it was cancelled ({@link #cancelWarming}). */
        CANCELLED
    }

    /**
     * A prime's warming: runs {@code statement} under this evaluator's lock as {@link #run} would and drops its
     * result, so whatever such a statement builds on first use is built. It is dropped for good once a user statement has
     * started on the scan ({@link #run}): not started after that, and cancelled where it runs, a statement starting
     * interrupting this thread for it (what it finished building, nested memos, stays; the memo it was computing isn't
     * stored). That interrupt is consumed here, so it reaches nothing after the warming. A statement waiting meanwhile
     * isn't counted: a prime never waits for itself.
     */
    public Warmed warm(Plan.Statement statement) {
        return warm(statement, () -> false);
    }

    /**
     * As {@link #warm(Plan.Statement)}, for a prime that can be cancelled: {@code cancelled} is read once this thread is
     * registered as the warming's, so a cancel that set it before then is seen here, and one after interrupts the warming
     * ({@link #cancelWarming}).
     */
    public Warmed warm(Plan.Statement statement, BooleanSupplier cancelled) {
        synchronized (warmingLock) {
            if (forgotten) {
                return Warmed.FORGOTTEN;
            }
            if (statementStarted) {
                return Warmed.DROPPED;
            }
            if (cancelled.getAsBoolean()) {
                return Warmed.CANCELLED;
            }
            warming = Thread.currentThread();
            warmingCancelled = false;
        }
        boolean stopped = false;
        try {
            lock.lock();
            try {
                if (forgotten) {
                    return Warmed.FORGOTTEN;
                }
                if (statementStarted) {
                    return Warmed.DROPPED;
                }
                runLocked(statement);
                return Warmed.RAN;
            } finally {
                lock.unlock();
            }
        } catch (Cancellation.Cancelled interrupted) {
            stopped = true;
            synchronized (warmingLock) {
                if (!warmingCancelled) {
                    // Not a statement's or a cancel's doing: the prime's own thread was interrupted, which the prime answers.
                    throw interrupted;
                }
            }
            return forgotten ? Warmed.FORGOTTEN : statementStarted ? Warmed.DROPPED : Warmed.CANCELLED;
        } finally {
            synchronized (warmingLock) {
                warming = null;
                if (warmingCancelled && !stopped) {
                    // The statement's interrupt came after the warming's last check site: consumed, so it stops nothing else.
                    Thread.interrupted();
                }
                warmingCancelled = false;
            }
        }
    }

    /**
     * Stops the warming {@code runner} is running on this scan, if it is running one: what a prime's {@code cancel} (and
     * so {@link #forget}) does, so neither waits for a whole warming. The interrupt is confined to the warming, as a
     * statement's is ({@link #warm} returns {@link Warmed#CANCELLED}, or {@link Warmed#FORGOTTEN} once the scan is dropped).
     */
    public void cancelWarming(Thread runner) {
        synchronized (warmingLock) {
            if (warming != null && warming == runner && !warmingCancelled) {
                warmingCancelled = true;
                warming.interrupt();
            }
        }
    }

    /** Whether a user statement has started on this scan, so a prime's warming is dropped. */
    public boolean statementStarted() {
        return statementStarted;
    }

    /** Marks a user statement as started on this scan: a warming not yet run is dropped, and one running is cancelled. */
    private void statementStarts() {
        if (statementStarted) {
            return;
        }
        synchronized (warmingLock) {
            statementStarted = true;
            if (warming != null && !warmingCancelled) {
                warmingCancelled = true;
                warming.interrupt();
            }
        }
    }

    /** Whether {@link #forget} has dropped this evaluator's scan. */
    public boolean forgotten() {
        return forgotten;
    }

    /** How many statements are waiting for this evaluator's lock: a prime waits for none to be left before its next step. */
    public int waiting() {
        return waiting.get();
    }

    /** Registers how to cancel a prime running on this scan, for {@link #forget}; {@link #primeEnded} removes it. */
    public void primeStarted(Runnable cancel) {
        primes.add(cancel);
    }

    public void primeEnded(Runnable cancel) {
        primes.remove(cancel);
    }

    /**
     * For measuring: tells {@code probe} when each strategy extracting this scan's facts starts and finishes, in every
     * version context; null removes it. Only this scan's extraction reaches it.
     */
    public void probe(ExtractionProbe probe) {
        this.probe = probe;
    }

    /**
     * A relation's rows as the scan itself says, with no assumptions and default settings: for Java code that reads
     * facts directly.
     */
    public <T> Rows<T> rows(RelationDef<T> relation) {
        return store(List.of()).rows(relation, Map.of());
    }

    /**
     * A function context for Java code outside any statement (dataflow setup, tests): facts in the version context
     * {@code assumptions} name, functions that read {@code assumptions}, and every setting at its default.
     */
    public FunctionContext context(List<Assumption> assumptions) {
        FactStore store = store(assumptions.stream().filter(Applicability.InRange.class::isInstance).map(Applicability.InRange.class::cast).toList());
        List<Assumption> copy = List.copyOf(assumptions);
        return new FunctionContext() {
            @Override
            public Scan scan() {
                return store.scan();
            }

            @Override
            public List<Assumption> assumptions() {
                return copy;
            }

            @Override
            public <T> List<Fact<T>> rows(RelationDef<T> relation) {
                ReadCheck.raw(relation);
                return store.rows(relation, Map.of()).facts();
            }

            @Override
            public <T> T memo(Object key, Supplier<T> compute) {
                return store.memo(key, compute);
            }

            @Override
            public <V> V setting(SettingDef<V> setting) {
                return setting.defaultValue();
            }
        };
    }

    /**
     * Under the stores' own lock, not the evaluator's: Java code reading facts on another thread ({@link #context},
     * {@link #rows}) from inside a memo's compute, which holds a {@link FactStore}'s lock, must not wait for a statement
     * or prime step that holds the evaluator's and waits for that store.
     */
    private FactStore store(List<Applicability.InRange> versions) {
        List<Applicability.InRange> key = versions.stream().sorted().map(Applicability.InRange.class::cast).toList();
        synchronized (stores) {
            return storeLocked(key);
        }
    }

    private FactStore storeLocked(List<Applicability.InRange> key) {
        return stores.computeIfAbsent(key, assumed -> new FactStore(Objects.requireNonNull(scan.get(), "The scan is gone"), schema, assumed, () -> probe));
    }

    /**
     * Runs {@code statement} under this evaluator's lock. It can be cancelled: interrupting the thread running it
     * ({@link Thread#interrupt}) ends it with {@link Cancellation.Cancelled}, at its next check site, or at once while it
     * waits for the lock; the interrupt is consumed (cleared). An interrupt that comes after its last check site still
     * cancels it, here at the end, so none outlives the call; one already set when it is called cancels it before it
     * starts. After a cancel the evaluator is as usable as before: what the statement finished building stays, and what
     * it was building is built again by the next statement that needs it.
     *
     * <p>A user statement starting drops the scan's warming for good ({@link #warm}).
     */
    public Result run(Plan.Statement statement) {
        statementStarts();
        // Counted while waiting for the lock, so a prime holding it gives it up after its current unit of work.
        waiting.incrementAndGet();
        try {
            lock.lockInterruptibly();
        } catch (InterruptedException interrupted) {
            throw new Cancellation.Cancelled();
        } finally {
            waiting.decrementAndGet();
        }
        try {
            // Cancelled while it waited (lockInterruptibly checks only on entry and while parked).
            Cancellation.check();
            Result result = runLocked(statement);
            Cancellation.check();
            return result;
        } finally {
            lock.unlock();
        }
    }

    private Result runLocked(Plan.Statement statement) {
        return running(() -> runStatement(statement));
    }

    /**
     * Runs a statement under its {@code timeout} ({@link Schema#TIMEOUT}): past it, the statement stops at its next check
     * site and keeps what it finished ({@link Run#timedOut}).
     */
    private Result runStatement(Plan.Statement statement) {
        Run run = new Run(statement);
        try (Cancellation.Deadline deadline = Cancellation.Deadline.arm(FactStore.value(Schema.TIMEOUT, statement.settings()))) {
            return switch (statement.query()) {
                case Plan.Select select -> {
                    List<Fact<List<Object>>> rows;
                    try {
                        rows = run.select(select, Map.of(), true);
                        run.declared(select);
                    } catch (Cancellation.TimedOut timedOut) {
                        if (!timedOut.of(deadline)) {
                            throw timedOut;
                        }
                        rows = run.timedOut(select, timedOut);
                    } catch (StackOverflowError overflow) {
                        rows = run.overflowed(select);
                    }
                    yield new Result.Table(statement.text(), select.columnNames(), select.columns().stream().<QType<?>>map(Plan.Value::type).toList(),
                            rows, run.completeness, run.diagnostics, run.read, statement.configurations(),
                            FactStore.value(Schema.VERBOSITY, statement.settings()));
                }
                case Plan.Exists exists -> {
                    Fact<Tri> answer;
                    try {
                        answer = run.exists(exists, Map.of(), "exists");
                        run.declared(exists);
                    } catch (Cancellation.TimedOut timedOut) {
                        if (!timedOut.of(deadline)) {
                            throw timedOut;
                        }
                        answer = run.timedOut(timedOut);
                    } catch (StackOverflowError overflow) {
                        answer = run.overflowed();
                    }
                    yield new Result.Truth(statement.text(), answer, run.completeness, run.diagnostics, run.read, statement.configurations(),
                            FactStore.value(Schema.VERBOSITY, statement.settings()));
                }
            };
        }
    }

    /**
     * One statement's run: its assumptions, its version context and settings, what the relations it read reported,
     * and which settings it read.
     */
    private final class Run implements FunctionContext {
        private final Plan.Statement statement;
        private final FactStore store;
        private final List<Diagnostic> diagnostics = new ArrayList<>();
        private final Map<String, String> read = new TreeMap<>();
        /** Rows bucketed for a keyed call, by the identity of the list of rows: a relation's rows are one list. */
        private final Map<List<? extends Fact<?>>, Map<Levels.Bucketing, Map<Object, int[]>>> buckets = new IdentityHashMap<>();
        /** By the identity of a query's bindings and where clause. */
        private final Map<List<Plan.Binding>, Map<Optional<Plan.Value>, Levels>> analysed = new IdentityHashMap<>();
        /**
         * What each definition call and subquery gave, by its plan node and then by the values it reads (its
         * arguments, or the variables a subquery reads from around it) and the statement's completeness when it ran.
         */
        private final Map<Object, Map<List<Object>, Replay>> memo = new IdentityHashMap<>();
        /** The variables each subquery reads from around it, by its plan node. */
        private final Map<Plan.Nested, List<String>> outside = new IdentityHashMap<>();
        /** Each regular expression {@code matches} was given, compiled once per statement, or why it doesn't compile. */
        private final Map<String, Object> regexes = new HashMap<>();
        /** Each partitioned relation's partitions marked partial, with the values of the attributes they share, by rows. */
        private final Map<Rows<?>, Map<Object, Map<Attr<?, ?>, Set<Object>>>> shared = Evaluator.this.shared;
        /**
         * The diagnostics a read of a partitioned relation's rows shows ({@link #shown}), by the rows and then the values
         * its filters allow of the shared attributes: a statement that reads {@code trace} once per chain, each read narrowed
         * to one grammar, works them out once.
         */
        private final Map<Rows<?>, Map<List<List<Map<Attr<?, ?>, Set<Object>>>>, List<Diagnostic>>> kept = Evaluator.this.kept;
        /** What the statement read: partial when anything it read may be missing rows. */
        private Completeness completeness = Completeness.COMPLETE;
        /**
         * What the innermost {@code exists} being evaluated read through its own sources, which decides whether its no
         * rows are FALSE: an {@code exists} inside it answers for its own reads.
         */
        private Completeness deciding = Completeness.COMPLETE;
        private static final int[] NONE = new int[0];
        /** {@link #lookedUp}'s "bind every row". */
        private static final Object UNBUCKETED = new Object();

        Run(Plan.Statement statement) {
            this.statement = statement;
            this.store = store(statement.assumptions().stream().filter(Applicability.InRange.class::isInstance)
                    .map(Applicability.InRange.class::cast).toList());
            diagnostics.addAll(store.hypothetical());
        }

        @Override
        public Scan scan() {
            return store.scan();
        }

        @Override
        public List<Assumption> assumptions() {
            return statement.assumptions();
        }

        @Override
        public Domains domains() {
            return FactStore.value(Schema.DOMAIN, statement.settings());
        }

        @Override
        public <T> List<Fact<T>> rows(RelationDef<T> relation) {
            ReadCheck.raw(relation);
            return relation(relation).facts();
        }

        @Override
        public <T> T memo(Object key, Supplier<T> compute) {
            return store.memo(key, compute);
        }

        @Override
        public <V> V setting(SettingDef<V> setting) {
            V value = FactStore.value(setting, statement.settings());
            // A flag off (ignoreDeadCode, say) is the engine's default: the header names a flag only where it is on.
            if (!setting.isFlag() || Boolean.TRUE.equals(value)) {
                read.put(setting.name(), setting.render(value));
            }
            return value;
        }

        /** A relation's rows under this statement's settings; the result says which settings they were read under. */
        private <T> Rows<T> relation(RelationDef<T> relation) {
            schema.settings(relation).forEach(this::setting);
            return store.rows(relation, statement.settings());
        }

        List<Fact<List<Object>>> select(Plan.Select query, Map<String, Object> env) {
            return select(query, env, false);
        }

        /**
         * A select's rows; {@code top} for the statement's own, whose rows so far a timeout keeps ({@link #timedOut}):
         * each row is added whole, with its ordering keys, or not at all.
         */
        List<Fact<List<Object>>> select(Plan.Select query, Map<String, Object> env, boolean top) {
            if (query.grouped()) {
                Map<List<Object>, List<Member>> groups = new LinkedHashMap<>();
                if (top) {
                    topGroups = groups;
                }
                collect(query, env, groups);
                return grouped(query, groups, false);
            }
            List<Fact<List<Object>>> out = new ArrayList<>();
            List<List<SortKey>> keys = new ArrayList<>();
            if (top) {
                topRows = out;
                topKeys = keys;
            }
            bind(query.bindings(), 0, env, Fact.of(null), (kept, keptLabel) -> spread(query.spreads(), 0, kept, keptLabel, (rowEnv, label) -> {
                Fact<Object> row = label;
                List<Object> values = new ArrayList<>();
                for (Plan.Value column : query.columns()) {
                    Fact<?> value = value(column, rowEnv);
                    values.add(value.value());
                    row = row.and(value);
                }
                if (row.truth() != Tri.FALSE) {
                    // Ordering moves a row, so its key decides nothing: a key with no value doesn't drop the row.
                    List<SortKey> key = query.orderedBy().stream().map(order -> sortKey(order, each -> SortKey.of(value(each, rowEnv), each.type()))).toList();
                    out.add(row.withValue(values));
                    keys.add(key);
                }
            }), query.where());
            return ordered(out, keys);
        }

        /** The statement's own rows so far, for a timeout: a select's, with their ordering keys, or a grouped one's groups. */
        private List<Fact<List<Object>>> topRows = List.of();
        private List<List<SortKey>> topKeys = List.of();
        private Map<List<Object>, List<Member>> topGroups;

        /**
         * The rows a select finished before its statement's timeout: partial, with a {@code TIMEOUT} warning, under the
         * timeout it stopped at. They are ordered as {@code orderedBy} says, among themselves; a grouped select gives the
         * groups it saw, a group TRUE where a row of it was, and each {@code count()} UNKNOWN, since more rows may count.
         * What the statement declares it reads isn't read, as it stopped.
         */
        List<Fact<List<Object>>> timedOut(Plan.Select query, Cancellation.TimedOut timedOut) {
            stopped(timedOut, "the statement stopped after " + timedOut.seconds() + " s, its timeout: the rows after these weren't read");
            return topGroups != null ? grouped(query, topGroups, true) : ordered(topRows, topKeys);
        }

        /** An {@code exists} with no TRUE row before its statement's timeout: UNKNOWN, partial, never FALSE. */
        Fact<Tri> timedOut(Cancellation.TimedOut timedOut) {
            String why = "exists stopped after " + timedOut.seconds() + " s, its timeout, with no TRUE row: the rows after it weren't read";
            stopped(timedOut, why);
            return Fact.of(Tri.UNKNOWN).because(new Evidence(why, Location.NOWHERE)).partial();
        }

        /**
         * A select whose evaluation ran out of Java stack: the rows it found before, partial. Nothing it was computing
         * was kept (a memo stores a value only once computed), so the other statements read as they would have.
         */
        List<Fact<List<Object>>> overflowed(Plan.Select query) {
            overflow("the statement ran out of Java stack: the rows after these weren't read");
            return topGroups != null ? grouped(query, topGroups, true) : ordered(topRows, topKeys);
        }

        /** An {@code exists} whose evaluation ran out of Java stack with no TRUE row: UNKNOWN, partial, never FALSE. */
        Fact<Tri> overflowed() {
            String why = "exists ran out of Java stack with no TRUE row: the rows after it weren't read";
            overflow(why);
            return Fact.of(Tri.UNKNOWN).because(new Evidence(why, Location.NOWHERE)).partial();
        }

        private void overflow(String why) {
            completeness = Completeness.PARTIAL;
            String unread = ", so their completeness and diagnostics aren't in this result";
            diagnostics.add(Diagnostic.warning("STACK_OVERFLOW", why + unread, Location.NOWHERE));
        }

        private void stopped(Cancellation.TimedOut timedOut, String why) {
            completeness = Completeness.PARTIAL;
            read.put(Schema.TIMEOUT.name(), Schema.TIMEOUT.render(timedOut.seconds()));
            diagnostics.add(Diagnostic.warning("TIMEOUT", why + ", so their completeness and diagnostics aren't in this result", Location.NOWHERE));
        }

        /**
         * {@code sink} for each row of a select's spreads ({@code m.tags*}), bound in turn after the where clause kept the
         * row: one per element of each, so a row per combination of their elements, and none where a list is empty.
         */
        private void spread(List<Plan.Binding> spreads, int index, Map<String, Object> env, Fact<Object> label, RowSink sink) {
            if (index == spreads.size()) {
                sink.accept(env, label);
                return;
            }
            Plan.Binding spread = spreads.get(index);
            for (Fact<?> element : rows(spread.source(), env)) {
                Map<String, Object> inner = new HashMap<>(env);
                inner.put(spread.name(), element.value());
                spread(spreads, index + 1, inner, label.and(element), sink);
            }
        }

        /**
         * One row per group of rows with equal {@code groupedBy} values, in the order groups first appear. A group
         * holds when one of its rows is TRUE; {@code count()} is how many are. Where a group also has UNKNOWN rows,
         * its count keeps its value, UNKNOWN ("3, maybe more"), with those rows as evidence. A group whose key is
         * undetermined (no value, or the Bool UNKNOWN) is UNKNOWN, since its rows may belong to any. Without {@code groupedBy}, all the rows
         * are one group, even none: {@code count()} is then 0.
         */
        private void collect(Plan.Select query, Map<String, Object> env, Map<List<Object>, List<Member>> groups) {
            List<Plan.Binding> variables = Stream.concat(query.bindings().stream(), query.spreads().stream()).toList();
            bind(query.bindings(), 0, env, Fact.of(null), (kept, keptLabel) -> spread(query.spreads(), 0, kept, keptLabel, (rowEnv, label) -> {
                Fact<Object> row = label;
                List<Object> key = new ArrayList<>();
                for (Plan.Value groupedBy : query.groupedBy()) {
                    Fact<?> value = value(groupedBy, rowEnv);
                    key.add(value.value());
                    row = row.and(value);
                }
                if (row.truth() != Tri.FALSE) {
                    Member member = new Member(row, variables.stream()
                            .map(binding -> binding.name() + " = " + render(binding.source().element(), rowEnv.get(binding.name())))
                            .collect(Collectors.joining(", ")));
                    groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(member);
                }
            }), query.where());
        }

        /**
         * The groups' rows; {@code timedOut} where the statement stopped before reading every row, so each count may be
         * short: UNKNOWN, saying so.
         */
        private List<Fact<List<Object>>> grouped(Plan.Select query, Map<List<Object>, List<Member>> groups, boolean timedOut) {
            if (query.groupedBy().isEmpty() && groups.isEmpty()) {
                groups.put(List.of(), List.of());
            }
            boolean counts = Stream.concat(query.columns().stream(), query.orderedBy().stream().flatMap(Run::leaves))
                    .anyMatch(Plan.Count.class::isInstance);
            List<Fact<List<Object>>> out = new ArrayList<>();
            List<List<SortKey>> keys = new ArrayList<>();
            groups.forEach((key, rows) -> {
                Fact<Object> label = Fact.of(null);
                long holding = 0;
                boolean unknown = false;
                for (Member member : rows) {
                    label = label.and(member.row());
                    if (member.row().truth() == Tri.TRUE) {
                        holding++;
                    } else {
                        unknown = true;
                        label = label.because(new Evidence("may also " + (counts ? "count" : "be in this group") + ": " + member.described(),
                                Location.NOWHERE));
                    }
                }
                boolean undetermined = key.stream().anyMatch(value -> value == null || value == Tri.UNKNOWN);
                if (counts && timedOut) {
                    unknown = true;
                    label = label.because(new Evidence("the statement stopped at its timeout, so more rows may count", Location.NOWHERE));
                }
                Tri truth = undetermined || (counts ? unknown : holding == 0) ? Tri.UNKNOWN : Tri.TRUE;
                if (undetermined) {
                    label = label.because(new Evidence("its groupedBy key is undetermined, so its rows may belong to other groups", Location.NOWHERE));
                }
                if (counts && completeness == Completeness.PARTIAL) {
                    label = label.partial();
                }
                long count = holding;
                java.util.function.Function<Plan.Value, Object> of = value -> value instanceof Plan.GroupKey groupKey ? key.get(groupKey.index()) : count;
                out.add(label.withTruth(truth).withValue(query.columns().stream().map(of).toList()));
                // A group's key or count is never "no value": a group key without one is undetermined.
                keys.add(query.orderedBy().stream().map(order -> sortKey(order, value -> SortKey.of(of.apply(value), Tri.UNKNOWN, value.type())))
                        .toList());
            });
            return ordered(out, keys);
        }

        /** The values an {@code orderedBy} key reads. */
        private static Stream<Plan.Value> leaves(Plan.Order order) {
            return switch (order) {
                case Plan.Key key -> Stream.of(key.value());
                case Plan.Merge merge -> Stream.concat(leaves(merge.left()), leaves(merge.right()));
            };
        }

        /** A row of a group, and its variables as evidence would describe them. */
        private record Member(Fact<Object> row, String described) {
        }

        private static String render(QType<?> type, Object value) {
            return value == null ? Tri.UNKNOWN.name() : type.renderObject(value);
        }

        /**
         * Where a row goes for one {@code orderedBy} key. A value; or undetermined ({@link Absent#UNDETERMINED}: the value
         * can't be determined, so the row may have one, or the {@code Bool} UNKNOWN); or none ({@link Absent#NONE}: a
         * FALSE fact, or no value and nothing in doubt, as a qualified attribute on another annotation's row).
         */
        private sealed interface SortKey {
            /** A row's key from its value's fact. */
            static SortKey of(Fact<?> fact, QType<?> type) {
                if (fact.truth() == Tri.FALSE) {
                    return Absent.NONE;
                }
                return of(fact.value(), fact.truth() == Tri.UNKNOWN ? Tri.UNKNOWN : Tri.FALSE, type);
            }

            /** A key from a value alone: {@code inDoubt} UNKNOWN when no value means undetermined, FALSE when it means none. */
            static SortKey of(Object value, Tri inDoubt, QType<?> type) {
                if (value == null) {
                    return inDoubt == Tri.UNKNOWN ? Absent.UNDETERMINED : Absent.NONE;
                }
                return value == Tri.UNKNOWN ? Absent.UNDETERMINED : new Value(value, type);
            }
        }

        /** In the order rows go for one key, after the rows it has a value for: the undetermined, then those with none. */
        private enum Absent implements SortKey { UNDETERMINED, NONE }

        private record Value(Object value, QType<?> type) implements SortKey {
        }

        /**
         * A row's key for {@code order}, its values read by {@code leaf}. {@code a and b}: {@code a}'s value, else
         * {@code b}'s where {@code a} has none; undetermined when {@code a} is.
         */
        private static SortKey sortKey(Plan.Order order, java.util.function.Function<Plan.Value, SortKey> leaf) {
            return switch (order) {
                case Plan.Key key -> leaf.apply(key.value());
                case Plan.Merge merge -> {
                    SortKey left = sortKey(merge.left(), leaf);
                    yield left == Absent.NONE ? sortKey(merge.right(), leaf) : left;
                }
            };
        }

        /**
         * {@code rows} by their {@code orderedBy} keys, one rule for each key after the first (a comma or {@code then}
         * in text). Ascending by the first key: the rows it has a value for, in its order,
         * their ties ordered by the next key; then the rows whose key is undetermined (they may have one), which stay
         * with this key's rows, after their values, ordered by the next key; then the rows it has no value for, which
         * move on to the next key, in its order. Rows equal on every key keep the order they came in, and every row
         * keeps its label. Ints compare as numbers, strings by their characters, FALSE before TRUE, a type with a
         * {@link PartialOrder} as it lists them, and anything else as it prints. Rows whose order a partial order leaves
         * undetermined are labelled UNKNOWN ({@link #undetermined}).
         */
        private static List<Fact<List<Object>>> ordered(List<Fact<List<Object>>> rows, List<List<SortKey>> keys) {
            if (keys.isEmpty() || keys.getFirst().isEmpty()) {
                return rows;
            }
            List<Integer> order = new ArrayList<>();
            for (int i = 0; i < rows.size(); i++) {
                order.add(i);
            }
            order.sort((a, b) -> {
                for (int k = 0; k < keys.get(a).size(); k++) {
                    int compared = compare(keys.get(a).get(k), keys.get(b).get(k));
                    if (compared != 0) {
                        return compared;
                    }
                }
                return 0;
            });
            return undetermined(order.stream().map(rows::get).toList(), order.stream().map(keys::get).toList());
        }

        /**
         * {@code rows}, sorted, with a row labelled UNKNOWN where its place among the rows tied with it on every key
         * before a partially ordered one isn't known: the key's values for it and one of them are undetermined
         * ({@link PartialOrder#undetermined}), which the evidence says. Beans of
         * equal order are listed by where they are registered, and those from different classes are UNKNOWN, since
         * Spring's registration order decides between them. Rows are tied when every earlier key puts them together:
         * equal values, both undetermined, or both without a value. A key with no partial order leaves no two of its values
         * undetermined, so its position is skipped: the pairs are compared only where a partial order can answer, and an
         * orderedBy over Ints or strings stays linear.
         */
        private static List<Fact<List<Object>>> undetermined(List<Fact<List<Object>>> rows, List<List<SortKey>> keys) {
            List<Fact<List<Object>>> out = new ArrayList<>(rows);
            int positions = keys.isEmpty() ? 0 : keys.getFirst().size();
            for (int k = 0; k < positions; k++) {
                if (!partiallyOrdered(keys, k)) {
                    continue;
                }
                int start = 0;
                while (start < rows.size()) {
                    int end = start + 1;
                    while (end < rows.size() && tied(keys.get(start), keys.get(end), k)) {
                        end++;
                    }
                    for (int i = start; i < end; i++) {
                        for (int j = i + 1; j < end; j++) {
                            Optional<String> why = undetermined(keys.get(i).get(k), keys.get(j).get(k));
                            if (why.isPresent()) {
                                Evidence evidence = new Evidence(why.get(), Location.NOWHERE);
                                out.set(i, out.get(i).withTruth(out.get(i).truth().and(Tri.UNKNOWN)).because(evidence));
                                out.set(j, out.get(j).withTruth(out.get(j).truth().and(Tri.UNKNOWN)).because(evidence));
                            }
                        }
                    }
                    start = end;
                }
            }
            return out;
        }

        /** Whether any row's key at position {@code k} is of a type with a partial order. */
        private static boolean partiallyOrdered(List<List<SortKey>> keys, int k) {
            for (List<SortKey> row : keys) {
                if (ordered(row.get(k))) {
                    return true;
                }
            }
            return false;
        }

        private static boolean ordered(SortKey key) {
            return key instanceof Value(Object value, QType<?> type) && type.order().isPresent();
        }

        /** Whether two rows are tied before position {@code k} (every earlier key puts them together), and both have a value at it. */
        private static boolean tied(List<SortKey> left, List<SortKey> right, int k) {
            for (int m = 0; m < k; m++) {
                if (compare(left.get(m), right.get(m)) != 0) {
                    return false;
                }
            }
            return left.get(k) instanceof Value && right.get(k) instanceof Value;
        }

        /** Why two values of one key position, under a partial order, are in an undetermined order; empty otherwise. */
        @SuppressWarnings("unchecked")
        private static Optional<String> undetermined(SortKey left, SortKey right) {
            if (left instanceof Value(Object one, QType<?> type) && right instanceof Value(Object other, QType<?> ignored)
                    && type.order().isPresent()) {
                return ((PartialOrder<Object>) type.order().get()).undetermined(one, other);
            }
            return Optional.empty();
        }

        private static int compare(SortKey left, SortKey right) {
            if (left instanceof Absent || right instanceof Absent) {
                // A value first, then undetermined, then none; two rows both undetermined, or both without one, are equal here.
                return Integer.compare(left instanceof Absent first ? 1 + first.ordinal() : 0, right instanceof Absent second ? 1 + second.ordinal() : 0);
            }
            if (!(left instanceof Value(Object one, QType<?> type)) || !(right instanceof Value(Object other, QType<?> ignored))) {
                throw new IllegalStateException("Keys of one orderedBy position have one shape: " + left + ", " + right);
            }
            if (type.order().isPresent()) {
                @SuppressWarnings("unchecked")
                PartialOrder<Object> partial = (PartialOrder<Object>) type.order().get();
                return partial.compare(one, other);
            }
            return switch (one) {
                case Long number when other instanceof Long second -> Long.compare(number, second);
                case String text when other instanceof String second -> text.compareTo(second);
                case Tri truth when other instanceof Tri second -> Boolean.compare(truth.isTrue(), second.isTrue());
                case Enum<?> constant when other instanceof Enum<?> second -> Integer.compare(constant.ordinal(), second.ordinal());
                default -> type.renderObject(one).compareTo(type.renderObject(other));
            };
        }

        /** Thrown from an {@code exists}'s sink at its first TRUE row, to stop binding; caught by that {@code exists}. */
        private static final class FirstMatch extends RuntimeException {
            private final transient Object owner;
            private final transient Fact<Object> row;

            FirstMatch(Object owner, Fact<Object> row) {
                super(null, null, false, false);
                this.owner = owner;
                this.row = row;
            }
        }

        /**
         * TRUE if a row is TRUE; FALSE only if there are no rows and every relation this {@code exists} read (itself, or
         * through what it calls) was complete, where it read: a read restricted to one partition (one trace chain) is as
         * complete as that partition. What the rest of the statement read doesn't decide it, but its reads still make
         * the statement's completeness.
         *
         * <p>It stops at its first TRUE row: the answer is that row's, the same as reading every row would give, and
         * the rows after it aren't read, so the statement's completeness and diagnostics are those of what was read.
         * The result says so with an INFO diagnostic, {@code STOPPED_AT_MATCH}, naming {@code what} (the statement's
         * {@code exists}, or a definition's), once each per statement. Anything but a TRUE row reads every row.
         */
        Fact<Tri> exists(Plan.Exists query, Map<String, Object> env, String what) {
            Completeness outer = completeness;
            Completeness outerDeciding = deciding;
            completeness = Completeness.COMPLETE;
            deciding = Completeness.COMPLETE;
            List<Fact<Object>> rows = new ArrayList<>();
            Object self = new Object();
            Fact<Object> match = null;
            Completeness read;
            Completeness decided;
            try {
                bind(query.bindings(), 0, env, Fact.of(null), (rowEnv, label) -> {
                    if (label.truth() == Tri.TRUE) {
                        throw new FirstMatch(self, label);
                    }
                    rows.add(label);
                }, query.where());
            } catch (FirstMatch found) {
                if (found.owner != self) {
                    throw found;
                }
                match = found.row;
            } finally {
                read = completeness;
                decided = deciding;
                completeness = outer.and(read);
                // This exists answers for what it read: TRUE, FALSE only where its reads were complete, else UNKNOWN. An
                // exists around it reads that answer, not its rows.
                deciding = outerDeciding;
            }
            if (match != null) {
                diagnostics.add(Diagnostic.info("STOPPED_AT_MATCH", what + " stopped at its first TRUE row: the rows after it weren't read, so "
                        + "their completeness and diagnostics aren't in this result", Location.NOWHERE));
                return match.withValue(Tri.TRUE).withTruth(Tri.TRUE);
            }
            if (rows.isEmpty()) {
                Fact<Tri> none = Fact.of(decided == Completeness.COMPLETE ? Tri.FALSE : Tri.UNKNOWN);
                return decided == Completeness.COMPLETE ? none : none.partial();
            }
            Fact<Object> unknown = rows.getFirst();
            for (Fact<Object> row : rows.subList(1, rows.size())) {
                unknown = unknown.and(row);
            }
            return unknown.withValue(Tri.UNKNOWN).withTruth(Tri.TRUE);
        }

        private interface RowSink {
            void accept(Map<String, Object> env, Fact<Object> label);
        }

        /**
         * The positions of the rows of {@code facts}, bound to {@code name}, whose bucket (a keyed call's argument, or
         * the value an equality compares) matches the bucket of the value they are compared with here, or is
         * {@code ANY}, in order; null for every row (that value's bucket is {@code ANY}, or reading it reported
         * something new: {@link #lookedUp}). The rows of a list that is
         * read again ({@code kept}: a relation's, a memoised definition's or subquery's) are bucketed once per
         * statement; any other list, made for this outer row, is filtered as it is.
         */
        private int[] positions(List<? extends Fact<?>> facts, boolean kept, Levels.Bucketing bucketing, String name, Map<String, Object> env) {
            Object bucket = bucketing.outerPure() ? bucketing.key().outer(value(bucketing.outer(), env).value()) : lookedUp(bucketing, env);
            if (bucket == UNBUCKETED) {
                return null;
            }
            if (bucket == CoarseKey.ANY) {
                return null;
            }
            if (!kept) {
                int[] matching = new int[facts.size()];
                int found = 0;
                for (int i = 0; i < facts.size(); i++) {
                    // A cancellation check site: each row bucketed, as each row bound (the buckets are this statement's
                    // own).
                    Cancellation.check();
                    Object own = bucketing.key().inner(value(bucketing.inner(), Env.bind(Map.of(), name, facts.get(i).value())).value());
                    if (own == CoarseKey.ANY || own.equals(bucket)) {
                        matching[found++] = i;
                    }
                }
                return Arrays.copyOf(matching, found);
            }
            Map<Object, int[]> index = buckets.computeIfAbsent(facts, ignored -> new IdentityHashMap<>()).computeIfAbsent(bucketing, ignored -> {
                Map<Object, List<Integer>> byBucket = new HashMap<>();
                for (int i = 0; i < facts.size(); i++) {
                    Cancellation.check();
                    Object own = bucketing.key().inner(value(bucketing.inner(), Env.bind(Map.of(), name, facts.get(i).value())).value());
                    byBucket.computeIfAbsent(own, key -> new ArrayList<>()).add(i);
                }
                Map<Object, int[]> built = new HashMap<>();
                byBucket.forEach((key, positions) -> built.put(key, positions.stream().mapToInt(Integer::intValue).toArray()));
                return built;
            });
            int[] same = index.getOrDefault(bucket, NONE);
            int[] any = index.getOrDefault(CoarseKey.ANY, NONE);
            if (any.length == 0) {
                return same;
            }
            // Both in order, so the rows come in the order they would without buckets.
            int[] merged = new int[same.length + any.length];
            for (int i = 0, j = 0, k = 0; k < merged.length; k++) {
                merged[k] = j >= any.length || (i < same.length && same[i] < any[j]) ? same[i++] : any[j++];
            }
            return merged;
        }

        /**
         * The bucket of an outer value that looks something up (a keyed call's argument such as {@code m.request}), or
         * null to bind every row. The call reads it for any row it is made for, so
         * reading it here once more changes nothing, unless no row would have reached the call: so where reading it
         * reported anything the statement hadn't reported yet (its completeness, the innermost exists's, a diagnostic, a
         * setting read), or it failed, that is taken back, and every row is bound as without buckets, the call reading it
         * again where it is made ({@link #UNBUCKETED}).
         */
        private Object lookedUp(Levels.Bucketing bucketing, Map<String, Object> env) {
            Completeness wasComplete = completeness;
            Completeness wasDeciding = deciding;
            int diagnosed = diagnostics.size();
            Map<String, String> settings = new TreeMap<>(read);
            Object value;
            try {
                value = value(bucketing.outer(), env).value();
            } catch (RuntimeException e) {
                // A cancellation unwinds the statement: it isn't the read failing.
                Cancellation.rethrowIfCancelled(e);
                // Without keys it is read only where a row reaches the call: let that read fail, if it does.
                value = UNBUCKETED;
            }
            if (value != UNBUCKETED && completeness == wasComplete && deciding == wasDeciding && diagnostics.size() == diagnosed
                    && read.equals(settings)) {
                return bucketing.key().outer(value);
            }
            completeness = wasComplete;
            deciding = wasDeciding;
            diagnostics.subList(diagnosed, diagnostics.size()).clear();
            read.clear();
            read.putAll(settings);
            return UNBUCKETED;
        }

        /** What a query's where clause says about each of its bindings, worked out once per query. */
        private Levels levels(List<Plan.Binding> bindings, Optional<Plan.Value> where) {
            return analysed.computeIfAbsent(bindings, ignored -> new IdentityHashMap<>()).computeIfAbsent(where, ignored -> Levels.of(bindings, where));
        }

        /** Binds each variable in turn to each row of its source, then filters by {@code where}. */
        private void bind(List<Plan.Binding> bindings, int index, Map<String, Object> env, Fact<Object> label, RowSink sink,
                java.util.Optional<Plan.Value> where) {
            if (index == bindings.size()) {
                Fact<Object> row = label;
                if (where.isPresent()) {
                    Fact<?> condition = value(where.get(), env);
                    row = row.and(condition).withTruth(row.truth().and((Tri) condition.value()));
                }
                if (row.truth() != Tri.FALSE) {
                    sink.accept(env, row);
                }
                return;
            }
            Plan.Binding binding = bindings.get(index);
            Levels levels = levels(bindings, where);
            List<? extends Fact<?>> facts = rows(binding.source(), env, levels.partition(index));
            // A relation's rows are one list for the statement, and so are a memoised definition's or subquery's for its values.
            boolean kept = binding.source() instanceof Plan.RelationScan || binding.source() instanceof Plan.DefRows || binding.source() instanceof Plan.Nested;
            int[] positions = levels.bucket(index).map(bucketing -> positions(facts, kept, bucketing, binding.name(), env)).orElse(null);
            for (int at = 0; at < (positions == null ? facts.size() : positions.length); at++) {
                // A cancellation check site: each row of each binding, so a long join stops within one row's work.
                Cancellation.check();
                Fact<?> fact = facts.get(positions == null ? at : positions[at]);
                if (fact.truth() == Tri.FALSE) {
                    continue;
                }
                bind(bindings, index + 1, Env.bind(env, binding.name(), fact.value()), label.and(fact), sink, where);
            }
        }

        private List<? extends Fact<?>> rows(Plan.Source source, Map<String, Object> env) {
            return rows(source, env, Levels.Restriction.NONE);
        }

        /**
         * A source's rows. For a relation read restricted to one partition (the value its rows' partition key must
         * equal), what it may be missing is that partition's: a relation partial in one trace chain is complete for a
         * read of another. A read narrowed to the partitions' heads, or to partitions with some values of an attribute
         * they share, is as complete as those ({@link Levels}).
         */
        private List<? extends Fact<?>> rows(Plan.Source source, Map<String, Object> env, Levels.Restriction partition) {
            return switch (source) {
                case Plan.RelationScan scanOf -> {
                    Rows<?> rows = relation(scanOf.relation());
                    read(partition.none() ? rows.completeness() : completeness(scanOf.relation(), rows, partition, env));
                    shown(scanOf.relation(), rows, partition, env);
                    yield rows.facts();
                }
                case Plan.DefRows call -> {
                    List<Object> args = values(call.args(), env);
                    yield once(call.definition(), args, () -> select((Plan.Select) call.definition().body(), arguments(call.definition(), args))
                            .stream().map(row -> row.withValue(row.value().getFirst())).toList());
                }
                case Plan.Nested nested -> {
                    List<Object> read = new ArrayList<>();
                    outside.computeIfAbsent(nested, ignored -> Levels.outside(nested.query())).forEach(name -> read.add(env.get(name)));
                    yield once(nested, read, () -> select(nested.query(), env).stream().map(row -> row.withValue(row.value().getFirst())).toList());
                }
                case Plan.FlowRows flow -> {
                    Fact<?> subject = value(flow.subject(), env);
                    FlowDef.Request request = new FlowDef.Request(subject.value(), flow.source().map(endpoint -> endpoint(endpoint, env)),
                            flow.through().stream().map(endpoint -> endpoint(endpoint, env)).toList(), flow.shape(),
                            flow.sink().map(endpoint -> endpoint(endpoint, env)), flow.param(), flow.returns());
                    Rows<?> rows = checked(flow.flow(), null, () -> flow.flow().evaluate(request, this));
                    read(rows.completeness());
                    diagnostics.addAll(rows.diagnostics());
                    yield rows.facts();
                }
                case Plan.Navigate navigate -> {
                    // The rows of the value the target has; when it has none (it is undetermined), they may be missing.
                    Fact<?> target = value(navigate.target(), env);
                    if (target.value() == null) {
                        read(Completeness.PARTIAL);
                        yield List.of();
                    }
                    Rows<?> rows = checked(navigate.attribute(), target.value(),
                            () -> navigate.attribute().rowsFrom(target.value(), this));
                    read(rows.completeness());
                    diagnostics.addAll(rows.diagnostics());
                    yield rows.facts().stream().map(fact -> fact.and(target)).toList();
                }
                case Plan.Elements elements -> {
                    // A row per element, with the list's label. A list that doesn't exist, or has no value with nothing in
                    // doubt, has none; an undetermined one (it may have elements) a row with no element, UNKNOWN.
                    Fact<?> list = value(elements.list(), env);
                    if (list.truth() == Tri.FALSE) {
                        yield List.of();
                    }
                    if (list.value() == null) {
                        yield list.truth() == Tri.UNKNOWN ? List.of(list) : List.of();
                    }
                    yield ((List<?>) list.value()).stream().map(list::withValue).toList();
                }
                case Plan.Guarded guarded -> {
                    // Where the narrowing is FALSE the where clause drops the row anyway: the source isn't read.
                    Fact<?> narrowed = value(guarded.guard(), env);
                    yield narrowed.value() == Tri.FALSE ? List.of() : rows(guarded.source(), env, partition);
                }
                case Plan.Invalid ignored -> throw new IllegalStateException("A plan with errors was run");
            };
        }

        /**
         * How complete a read of {@code relation}'s {@code rows} restricted by {@code partition} is: the strategies'
         * ({@link Rows.Partitions#rest}), and partial where a partition marked partial may be missing a row the read
         * could keep. That is the key's partition, for a read restricted to one; else any. A missing row is one the read
         * could keep if it may satisfy some alternative of every filter ({@link Levels.Restriction}): the partitions'
         * heads are never missing; a partition marked partial only outside some values of the scope ({@link
         * RelationDef#scopedBy}) misses no row with them; and a partition's missing rows share its rows' values of the
         * attributes the partitions share ({@link RelationDef#sharing}). A value that can't be determined restricts
         * nothing.
         */
        private Completeness completeness(RelationDef<?> relation, Rows<?> rows, Levels.Restriction partition, Map<String, Object> env) {
            if (rows.partitions().isEmpty()) {
                return rows.completeness();
            }
            Rows.Partitions partitions = rows.partitions().get();
            if (partitions.rest() == Completeness.PARTIAL || partitions.incomplete().isEmpty()) {
                return partitions.rest();
            }
            Collection<Object> candidates = partitions.incomplete();
            if (partition.key().isPresent()) {
                Object key = value(partition.key().get(), env).value();
                if (key != null) {
                    candidates = partitions.incomplete().contains(key) ? List.of(key) : List.of();
                }
            }
            if (candidates.isEmpty()) {
                return partitions.rest();
            }
            // The filters, with their values: per alternative, per constraint, the values it allows (null: any).
            List<List<List<Map.Entry<Attr<?, ?>, Set<Object>>>>> filters = new ArrayList<>();
            for (List<List<Levels.Shared>> filter : partition.filters()) {
                List<List<Map.Entry<Attr<?, ?>, Set<Object>>>> alternatives = new ArrayList<>();
                for (List<Levels.Shared> alternative : filter) {
                    List<Map.Entry<Attr<?, ?>, Set<Object>>> constraints = new ArrayList<>();
                    for (Levels.Shared constraint : alternative) {
                        if (!relevant(relation, constraint.attribute())) {
                            continue;
                        }
                        Set<Object> values = new HashSet<>();
                        for (Plan.Value value : constraint.values()) {
                            values.add(value(value, env).value());
                        }
                        // A value that can't be determined (no value, the Bool UNKNOWN) may equal any: it restricts nothing.
                        if (!values.contains(null) && !values.contains(Tri.UNKNOWN)) {
                            constraints.add(Map.entry(constraint.attribute(), values));
                        }
                    }
                    alternatives.add(constraints);
                }
                filters.add(alternatives);
            }
            for (Object key : candidates) {
                if (filters.stream().allMatch(filter -> filter.stream().anyMatch(alternative -> mayMiss(relation, rows, partitions, key, alternative)))) {
                    return Completeness.PARTIAL;
                }
            }
            return partitions.rest();
        }

        /**
         * Adds the diagnostics a read of {@code relation}'s {@code rows} restricted by {@code partition} shows: each
         * one about the relation as a whole, and each one about some partitions ({@link Rows.Partitions#about}) where
         * the read may keep a row of one of them. That is where the partition's values of the attributes the partitions
         * share ({@link RelationDef#sharing}) may satisfy some alternative of every filter, as {@link #completeness}
         * reads them, but on those attributes alone: a read narrowed to some grammars ({@code s.grammar ==
         * "httpSecurity"}) shows those grammars' chains' problems, and no other's, so a statement shows only the
         * problems of the grammars it reads. Where that can't be told it shows them: a read with no such filter, a
         * value that can't be determined, a partition with no rows or with a value that can't be.
         * <p>
         * Only the attributes the partitions share narrow, not the key ({@code s.root == c.root}) nor the head or
         * scope. What a statement's relations, functions and attributes read besides its own reads adds the problems
         * they declare ({@link #declared}).
         * <p>
         * What it keeps is worked out once per rows and filter values ({@link #kept}).
         */
        private void shown(RelationDef<?> relation, Rows<?> rows, Levels.Restriction partition, Map<String, Object> env) {
            if (partition.filters().isEmpty() || relation.shared().isEmpty() || rows.partitions().isEmpty()
                    || rows.partitions().get().about().isEmpty()) {
                diagnostics.addAll(rows.diagnostics());
                return;
            }
            // Per filter, per alternative, the values it allows of each shared attribute it constrains.
            List<List<Map<Attr<?, ?>, Set<Object>>>> filters = new ArrayList<>();
            for (List<List<Levels.Shared>> filter : partition.filters()) {
                List<Map<Attr<?, ?>, Set<Object>>> alternatives = new ArrayList<>();
                for (List<Levels.Shared> alternative : filter) {
                    Map<Attr<?, ?>, Set<Object>> constraints = new HashMap<>();
                    for (Levels.Shared constraint : alternative) {
                        if (!relation.shared().contains(constraint.attribute())) {
                            continue;
                        }
                        Set<Object> values = new HashSet<>();
                        for (Plan.Value value : constraint.values()) {
                            values.add(value(value, env).value());
                        }
                        if (!values.contains(null) && !values.contains(Tri.UNKNOWN)) {
                            // Two constraints on one attribute: a row must satisfy both.
                            constraints.merge(constraint.attribute(), values, (one, other) -> {
                                Set<Object> both = new HashSet<>(one);
                                both.retainAll(other);
                                return both;
                            });
                        }
                    }
                    alternatives.add(constraints);
                }
                filters.add(alternatives);
            }
            diagnostics.addAll(kept.computeIfAbsent(rows, ignored -> new HashMap<>()).computeIfAbsent(filters, ignored -> {
                List<Diagnostic> shown = new ArrayList<>();
                Rows.Partitions partitions = rows.partitions().get();
                Map<Object, Map<Attr<?, ?>, Set<Object>>> has = sharedValues(relation, rows);
                for (Diagnostic diagnostic : rows.diagnostics()) {
                    Optional<Set<Object>> about = partitions.about(diagnostic);
                    if (about.isEmpty() || about.get().stream().anyMatch(key -> filters.stream()
                            .allMatch(filter -> filter.stream().anyMatch(alternative -> mayKeep(has.get(key), alternative))))) {
                        shown.add(diagnostic);
                    }
                }
                return List.copyOf(shown);
            }));
        }

        /**
         * Adds the problems of the partitions the statement's relations, functions and attributes declare they read
         * ({@link Reads}, {@link Uses}): each one about such a partition (its rows' value of the shared attribute is
         * one declared, or can't be told), and each one about the relation as a whole, as a read narrowed to those
         * values shows ({@link #shown}). {@code role("ADMIN") > role("USER")} reads the {@code authority} chains, so a
         * statement that compares roles shows their problems, whatever grammars its own {@code trace} reads name: a
         * relation or function declares the grammars it reads, and a statement shows them, through definitions too. A
         * declaration of the receivers' own partitions adds nothing: the read that bound the receiver shows them. The
         * rows read change nothing else: the statement's rows and completeness are what it read itself.
         * <p>
         * It reads the declared relation's rows as the statement would, so a statement that reads only {@code handler}
         * makes the scan's {@code trace} relation, every grammar's chains, once: a fresh JVM's first
         * {@code from handler h}, on a four-service Spring Security corpus, 0.41 s to 1.33 s. Not done: extracting a
         * relation's partitions by the shared attribute's value (a strategy per grammar), so that the router chains'
         * problems would need only the router chains.
         */
        void declared(Plan.Query query) {
            for (Reads reads : Uses.of(schema, query)) {
                if (reads.receivers()) {
                    continue;
                }
                RelationDef<?> relation = reads.relation();
                Rows<?> rows = relation(relation);
                if (rows.partitions().isEmpty() || rows.partitions().get().about().isEmpty()) {
                    diagnostics.addAll(rows.diagnostics());
                    continue;
                }
                List<Map<Attr<?, ?>, Set<Object>>> alternative = List.of(Map.of(reads.by(), reads.values()));
                diagnostics.addAll(kept.computeIfAbsent(rows, ignored -> new HashMap<>()).computeIfAbsent(List.of(alternative), ignored -> {
                    List<Diagnostic> shown = new ArrayList<>();
                    Rows.Partitions partitions = rows.partitions().get();
                    Map<Object, Map<Attr<?, ?>, Set<Object>>> has = sharedValues(relation, rows);
                    for (Diagnostic diagnostic : rows.diagnostics()) {
                        Optional<Set<Object>> about = partitions.about(diagnostic);
                        if (about.isEmpty() || about.get().stream().anyMatch(key -> mayKeep(has.get(key), alternative.getFirst()))) {
                            shown.add(diagnostic);
                        }
                    }
                    return List.copyOf(shown);
                }));
            }
        }

        /** Whether a partition whose rows have {@code has}'s shared values may have a row that satisfies {@code constraints}. */
        private static boolean mayKeep(Map<Attr<?, ?>, Set<Object>> has, Map<Attr<?, ?>, Set<Object>> constraints) {
            if (has == null) {
                return true;
            }
            for (Map.Entry<Attr<?, ?>, Set<Object>> constraint : constraints.entrySet()) {
                if (has.getOrDefault(constraint.getKey(), Set.of()).stream()
                        .noneMatch(value -> value == null || value == Tri.UNKNOWN || constraint.getValue().contains(value))) {
                    return false;
                }
            }
            return true;
        }

        /** Whether a constraint on {@code attribute} can tell a partition's missing rows apart: the head's, the scope, a shared one. */
        private static boolean relevant(RelationDef<?> relation, Attr<?, ?> attribute) {
            return relation.head().map(head -> head.attribute() == attribute).orElse(false) || relation.scope().map(scope -> scope == attribute).orElse(false)
                    || relation.shared().contains(attribute);
        }

        /** Whether partition {@code key} may be missing a row that satisfies every one of {@code constraints}. */
        private boolean mayMiss(RelationDef<?> relation, Rows<?> rows, Rows.Partitions partitions, Object key,
                List<Map.Entry<Attr<?, ?>, Set<Object>>> constraints) {
            for (Map.Entry<Attr<?, ?>, Set<Object>> constraint : constraints) {
                Attr<?, ?> attribute = constraint.getKey();
                Set<Object> values = constraint.getValue();
                boolean head = relation.head().isPresent() && relation.head().get().attribute() == attribute;
                boolean scope = relation.scope().isPresent() && relation.scope().get() == attribute;
                // A head is never missing; nor is a row with a scope value the partition has all of. One attribute may be both.
                if (head || scope) {
                    if (values.stream().allMatch(value -> head && relation.head().get().value().equals(value)
                            || scope && partitions.completeIn(key).contains(value))) {
                        return false;
                    }
                } else {
                    // A partition with no rows here can't be placed: it may have any value; nor can one whose rows have a
                    // value that can't be determined, which compares as UNKNOWN with every value.
                    Map<Attr<?, ?>, Set<Object>> has = sharedValues(relation, rows).get(key);
                    if (has != null && has.getOrDefault(attribute, Set.of()).stream()
                            .noneMatch(value -> value == null || value == Tri.UNKNOWN || values.contains(value))) {
                        return false;
                    }
                }
            }
            return true;
        }

        /**
         * For each partition marked partial or that a diagnostic is about, the values its rows have of each attribute the
         * partitions share; once per rows.
         */
        @SuppressWarnings("unchecked")
        private Map<Object, Map<Attr<?, ?>, Set<Object>>> sharedValues(RelationDef<?> relation, Rows<?> rows) {
            return shared.computeIfAbsent(rows, ignored -> {
                Set<Object> incomplete = new HashSet<>(rows.partitions().orElseThrow().incomplete());
                rows.partitions().orElseThrow().about().values().forEach(incomplete::addAll);
                Attr<Object, ?> key = (Attr<Object, ?>) relation.partition().orElseThrow();
                Map<Object, Map<Attr<?, ?>, Set<Object>>> found = new HashMap<>();
                for (Fact<?> fact : rows.facts()) {
                    Object partitionKey = key.getFrom(fact.value(), this);
                    if (!incomplete.contains(partitionKey)) {
                        continue;
                    }
                    Map<Attr<?, ?>, Set<Object>> values = found.computeIfAbsent(partitionKey, ignoredKey -> new HashMap<>());
                    for (Attr<?, ?> attribute : relation.shared()) {
                        values.computeIfAbsent(attribute, ignoredAttribute -> new HashSet<>()).add(((Attr<Object, ?>) attribute).getFrom(fact.value(), this));
                    }
                }
                return found;
            });
        }

        private FlowDef.Endpoint endpoint(Plan.Endpoint endpoint, Map<String, Object> env) {
            return switch (endpoint) {
                case Plan.MethodReference reference -> new FlowDef.Ref((MemberRef.Method) value(reference.method(), env).value());
                case Plan.MethodRows methods -> new FlowDef.Methods(rows(methods.methods(), env).stream()
                        .filter(fact -> fact.truth() != Tri.FALSE).<Fact<?>>map(fact -> fact).toList());
                case Plan.ParameterRows parameters -> new FlowDef.Parameters(rows(parameters.parameters(), env).stream()
                        .filter(fact -> fact.truth() != Tri.FALSE).<Fact<?>>map(fact -> fact).toList());
                case Plan.CallRows calls -> new FlowDef.Calls(rows(calls.calls(), env).stream()
                        .filter(fact -> fact.truth() != Tri.FALSE).<Fact<?>>map(fact -> fact).toList());
            };
        }

        /** The values of a call's arguments, in order; each is evaluated at every call, whatever the memo holds. */
        private List<Object> values(List<Plan.Value> args, Map<String, Object> env) {
            List<Object> values = new ArrayList<>(args.size());
            for (Plan.Value arg : args) {
                values.add(value(arg, env).value());
            }
            return values;
        }

        /** A definition's parameters bound to {@code values}: all its body sees. */
        private Map<String, Object> arguments(Plan.Definition definition, List<Object> values) {
            Map<String, Object> bound = new HashMap<>();
            for (int i = 0; i < values.size(); i++) {
                bound.put(definition.params().get(i).name(), values.get(i));
            }
            return bound;
        }

        /** What {@code read} may be missing adds to what the statement, and the innermost {@code exists}, read. */
        private void read(Completeness read) {
            completeness = completeness.and(read);
            deciding = deciding.and(read);
        }

        /**
         * What a definition call or subquery gave, and what running it added to the statement's completeness, to the
         * innermost {@code exists}'s (its own sources' reads), and to the diagnostics.
         */
        private record Replay(Object value, Completeness completeness, Completeness deciding, List<Diagnostic> diagnostics) {
        }

        /**
         * {@code run}'s value, computed once per statement for each {@code node} (a definition, or a subquery) and the
         * values it reads, {@code read}. A definition sees only its parameters, and a subquery only its own bindings
         * and the variables it reads from around it, so with the statement's settings and assumptions these decide
         * what it gives, and what it reads. The one other thing it may see is the statement's completeness so far (a
         * count in a grouped select is partial when something read was), so that is part of the key. Each later call
         * replays the first: its value, the completeness the statement had after it, and the diagnostics it added, so
         * the result is the same as running it again. In short: the memo lasts one statement, keyed by the node, the
         * values read (compared with {@code equals}) and the completeness, and replays the diagnostics.
         */
        @SuppressWarnings("unchecked")
        private <T> T once(Object node, List<Object> read, Supplier<T> run) {
            List<Object> key = new ArrayList<>(read.size() + 1);
            key.add(completeness);
            key.addAll(read);
            Map<List<Object>, Replay> calls = memo.computeIfAbsent(node, ignored -> new HashMap<>());
            Replay known = calls.get(key);
            if (known != null) {
                completeness = known.completeness();
                read(known.deciding());
                diagnostics.addAll(known.diagnostics());
                return (T) known.value();
            }
            int added = diagnostics.size();
            Completeness outerDeciding = deciding;
            deciding = Completeness.COMPLETE;
            T value;
            Completeness own;
            try {
                value = run.get();
            } finally {
                own = deciding;
                deciding = outerDeciding.and(own);
            }
            calls.put(key, new Replay(value, completeness, own, diagnostics.size() == added ? List.of()
                    : List.copyOf(diagnostics.subList(added, diagnostics.size()))));
            return value;
        }

        private Fact<?> value(Plan.Value value, Map<String, Object> env) {
            return switch (value) {
                case Plan.Literal literal -> Fact.of(literal.value());
                case Plan.Variable variable -> Fact.of(env.get(variable.name()));
                case Plan.Get get -> attribute(get, value(get.target(), env));
                // A row of another annotation, or of a variant the read doesn't list, has no value, nothing in doubt.
                case Plan.SymbolGet get -> operand(get, env).fact();
                case Plan.VariantGet get -> operand(get, env).fact();
                case Plan.Shorthand shorthand -> shorthand(shorthand, env);
                case Plan.Element element -> {
                    // Past the end there is no element: a FALSE fact, so the row drops where it is selected.
                    Operand read = operand(element, env);
                    yield read.missing() ? read.fact().withTruth(Tri.FALSE) : read.fact();
                }
                case Plan.Slice slice -> slice(slice, value(slice.list(), env));
                case Plan.Call call -> {
                    // No value, nothing in doubt: a FALSE fact, which drops the row where it is selected.
                    Operand called = operand(call, env);
                    yield called.missing() ? called.fact().withTruth(Tri.FALSE) : called.fact();
                }
                case Plan.OrUnknown call -> {
                    Fact<?> result = value(call.call(), env);
                    yield result.truth() == Tri.FALSE ? result.undetermined() : result;
                }
                case Plan.Builtin builtin when builtin.function().stringTest() -> stringTest(builtin, env);
                case Plan.Builtin builtin when builtin.function() == Builtins.Function.EXISTS -> present(operand(builtin.args().getFirst(), env));
                case Plan.Builtin builtin when builtin.function() == Builtins.Function.SIZE -> {
                    // A list that doesn't exist has no size: a FALSE fact, which drops the row where it is selected.
                    Operand size = operand(builtin, env);
                    yield size.missing() ? size.fact().withTruth(Tri.FALSE) : size.fact();
                }
                case Plan.Builtin builtin -> builtin(builtin, value(builtin.args().getFirst(), env));
                case Plan.DefTruth truth -> {
                    List<Object> args = values(truth.args(), env);
                    yield once(truth.definition(), args, () -> exists((Plan.Exists) truth.definition().body(), arguments(truth.definition(), args),
                            truth.definition().name() + "'s exists"));
                }
                case Plan.And and -> {
                    Fact<?> left = value(and.left(), env);
                    if (left.value() == Tri.FALSE) {
                        yield left;
                    }
                    Fact<?> right = value(and.right(), env);
                    if (right.value() == Tri.FALSE) {
                        yield right;
                    }
                    yield left.and(right).withValue(((Tri) left.value()).and((Tri) right.value()));
                }
                case Plan.Or or -> {
                    Fact<?> left = value(or.left(), env);
                    if (left.value() == Tri.TRUE) {
                        yield left;
                    }
                    Fact<?> right = value(or.right(), env);
                    if (right.value() == Tri.TRUE) {
                        yield right;
                    }
                    yield left.and(right).withValue(((Tri) left.value()).or((Tri) right.value()));
                }
                case Plan.Not not -> {
                    Fact<?> operand = value(not.operand(), env);
                    yield operand.withValue(((Tri) operand.value()).not());
                }
                case Plan.Equals equals -> {
                    Operand left = operand(equals.left(), env);
                    Operand right = operand(equals.right(), env);
                    // A value that doesn't exist equals nothing; one the engine can't determine (null) equals nothing for sure.
                    Tri same = left.missing() || right.missing() ? Tri.FALSE : same(left.fact().value(), right.fact().value());
                    yield left.fact().and(right.fact()).withValue(equals.negated() ? same.not() : same);
                }
                case Plan.Less less -> {
                    Operand leftRead = operand(less.left(), env);
                    Operand rightRead = operand(less.right(), env);
                    Fact<?> left = leftRead.fact();
                    Fact<?> right = rightRead.fact();
                    if (leftRead.missing() || rightRead.missing()) {
                        // A value that doesn't exist is neither before nor after anything.
                        yield left.and(right).withValue(Tri.FALSE);
                    }
                    if (left.value() == null || right.value() == null) {
                        yield left.and(right).withValue(Tri.UNKNOWN);
                    }
                    @SuppressWarnings("unchecked")
                    Optional<PartialOrder<Object>> order = less.left().type().order().map(partial -> (PartialOrder<Object>) partial);
                    if (order.isEmpty()) {
                        yield left.and(right).withValue(Tri.of((Long) left.value() < (Long) right.value()));
                    }
                    // A partial order: TRUE or FALSE where it says, UNKNOWN where it leaves the two undetermined.
                    Optional<String> why = order.get().undetermined(left.value(), right.value());
                    if (why.isPresent()) {
                        yield left.and(right).withValue(Tri.UNKNOWN).because(new Evidence(why.get(), Location.NOWHERE));
                    }
                    yield left.and(right).withValue(Tri.of(order.get().compare(left.value(), right.value()) < 0));
                }
                case Plan.In in -> {
                    Operand sought = operand(in.value(), env);
                    Operand list = operand(in.list(), env);
                    Fact<?> label = sought.fact().and(list.fact());
                    if (sought.missing() || list.missing()) {
                        yield label.withValue(Tri.FALSE);
                    }
                    if (list.fact().value() == null) {
                        yield label.withValue(Tri.UNKNOWN);
                    }
                    // The or of == with each element: an empty list holds nothing, whatever the value.
                    Tri holds = Tri.FALSE;
                    for (Object element : (List<?>) list.fact().value()) {
                        holds = holds.or(same(sought.fact().value(), element));
                        if (holds == Tri.TRUE) {
                            break;
                        }
                    }
                    yield label.withValue(holds);
                }
                case Plan.Match match -> {
                    Operand read = operand(match.value(), env);
                    Fact<?> entity = read.fact();
                    Fact<?> symbol = value(match.symbol(), env);
                    if (read.missing()) {
                        // A value that doesn't exist is no type and no annotation.
                        yield entity.and(symbol).withValue(match.negated() ? Tri.TRUE : Tri.FALSE);
                    }
                    Fact<Tri> matched = !ReadCheck.ON ? match.matcher().match(entity.value(), symbol.value(), match.reach(), this)
                            : checked(match.matcher(), entity.value(), () -> match.matcher().match(entity.value(), symbol.value(), match.reach(), this));
                    yield matched.and(entity).and(symbol).withValue(match.negated() ? matched.value().not() : matched.value());
                }
                case Plan.GroupKey ignored -> throw new IllegalStateException("A group key outside a grouped select");
                case Plan.Count ignored -> throw new IllegalStateException("count() outside a grouped select");
                case Plan.Invalid ignored -> throw new IllegalStateException("A plan with errors was run");
            };
        }

        /**
         * What a comparison reads from one side ({@code ==}, {@code !=}, {@code <}, {@code >}, {@code in} and the string
         * tests). {@code missing} for a value that doesn't exist, with nothing in doubt, which equals nothing:
         * <ul>
         *   <li>an element past the end of a list that has a value ({@code x[5]} of a list of two);</li>
         *   <li>a call whose function says it has no value (a FALSE fact), its library present: {@code getOrder(b.class)} for
         *   a class that isn't {@code Ordered}. A function whose library is absent from the classpath has no value too, but
         *   compares as UNKNOWN in the query, and {@code !f(x)} turns no value into UNKNOWN;</li>
         *   <li>a qualified attribute on a row that is definitely another annotation ({@code a.@PreFilter.filterTarget} on a
         *   {@code @PostFilter} row), or a variant's attribute on a row of a variant the read doesn't list
         *   ({@code s.*httpSecurity.anchorType} on a {@code serverHttpSecurity} step);</li>
         *   <li>an attribute, element, slice, {@code type(..)} or {@code str(..)} of a missing value.</li>
         * </ul>
         * Its fact keeps the label of what it was read from, saying why, rather than the FALSE that drops a row where the
         * value is selected. An undetermined value isn't missing, nor is one a reading leaves out ({@code matcherKind} on an
         * {@code Access} step), which compares as UNKNOWN.
         */
        private record Operand(Fact<?> fact, boolean missing) {
        }

        private Operand operand(Plan.Value value, Map<String, Object> env) {
            return switch (value) {
                case Plan.Element element -> {
                    // A list of no value has no element, and nothing past the end of one that has.
                    Operand list = operand(element.list(), env);
                    if (list.missing() || list.fact().value() == null) {
                        yield list;
                    }
                    List<?> items = (List<?>) list.fact().value();
                    if (element.index() < items.size() && items.get((int) element.index()) == null) {
                        // An element the list holds undetermined: no value, in doubt.
                        yield new Operand(list.fact().undetermined().because(new Evidence(element.unset()
                                .orElse("element " + element.index() + " of the list has no value"), Location.NOWHERE)), false);
                    }
                    if (element.index() < items.size()) {
                        yield new Operand(list.fact().withValue(items.get((int) element.index())), false);
                    }
                    yield new Operand(list.fact().withValue(null).because(new Evidence("the list has " + items.size()
                            + (items.size() == 1 ? " element" : " elements") + ", so no element " + element.index(), Location.NOWHERE)), true);
                }
                case Plan.Call call -> call(call.function(), call.args(), env);
                case Plan.SymbolGet get -> {
                    // The attribute of the first annotation the row is, as a branch. Definitely none of them: no value,
                    // nothing in doubt. A row the narrowing left UNKNOWN may be one: no value, in doubt.
                    Fact<?> target = value(get.target(), env);
                    if (target.value() == null) {
                        yield new Operand(target, false);
                    }
                    boolean doubt = false;
                    for (AttrSym<?> attribute : get.attributes()) {
                        Tri matched = (!ReadCheck.ON ? get.matcher().match(target.value(), attribute.owner(), Matcher.Reach.BRANCH, this)
                                : checked(get.matcher(), target.value(), () -> get.matcher().match(target.value(), attribute.owner(), Matcher.Reach.BRANCH, this)))
                                .value();
                        if (matched == Tri.TRUE) {
                            yield new Operand(target.withValue((!ReadCheck.ON ? get.matcher().read(target.value(), attribute, this)
                                    : checked(get.matcher(), target.value(), () -> get.matcher().read(target.value(), attribute, this))).value()), false);
                        }
                        doubt |= matched != Tri.FALSE;
                    }
                    yield new Operand(target.withValue(null), !doubt);
                }
                case Plan.VariantGet get -> {
                    Fact<?> target = value(get.target(), env);
                    Object row = target.value();
                    if (row == null) {
                        yield new Operand(target, false);
                    }
                    Attr<?, ?> attribute = get.attributes().get(get(get.discriminator(), row));
                    yield attribute == null ? new Operand(target.withValue(null), true) : new Operand(target.withValue(get(attribute, row)), false);
                }
                // What is read from a missing value is missing too.
                case Plan.Get get -> {
                    Operand target = operand(get.target(), env);
                    yield target.missing() ? target : new Operand(attribute(get, target.fact()), false);
                }
                case Plan.Slice slice -> {
                    Operand list = operand(slice.list(), env);
                    yield list.missing() ? list : new Operand(slice(slice, list.fact()), false);
                }
                case Plan.Builtin builtin when builtin.function().anyType() -> {
                    Operand arg = operand(builtin.args().getFirst(), env);
                    yield arg.missing() ? arg : new Operand(builtin(builtin, arg.fact()), false);
                }
                case Plan.Builtin builtin when builtin.function() == Builtins.Function.SIZE -> {
                    Operand list = operand(builtin.args().getFirst(), env);
                    yield list.missing() ? list : new Operand(size(list.fact()), false);
                }
                default -> new Operand(value(value, env), false);
            };
        }

        /** {@code attribute} of {@code row}; in the test build, one that looks something up is checked for what it reads. */
        private Object get(Attr<?, ?> attribute, Object row) {
            if (!ReadCheck.ON || !attribute.looksUp()) {
                return attribute.getFrom(row, this);
            }
            return checked(attribute, row, () -> attribute.getFrom(row, this));
        }

        /**
         * {@code body}, the work of {@code handle}; in the test build, a frame that fails where it reads partitions of a
         * relation {@code handle} doesn't declare ({@link ReadCheck}). {@code receiver}: the value an attribute, navigation
         * or matcher was read of.
         */
        private <V> V checked(Object handle, Object receiver, Supplier<V> body) {
            if (!ReadCheck.ON) {
                return body.get();
            }
            return ReadCheck.recording(body, read -> ReadCheck.check(reader(handle), read, schema.reads(handle), List.of(), receiver));
        }

        /** How a guard's message names {@code handle}. */
        private String reader(Object handle) {
            return switch (handle) {
                case FunctionDef function -> "Function " + store.qualified(function);
                case MultiAttr<?, ?> navigation -> "Navigation " + navigation;
                case Attr<?, ?> attribute -> "Attribute " + attribute;
                case Matcher<?, ?> matcher -> "Matcher " + matcher;
                default -> "flow";
            };
        }

        /** An attribute of {@code target}'s value; of no value, no value. */
        private Fact<?> attribute(Plan.Get get, Fact<?> target) {
            return target.withValue(target.value() == null ? null : get(get.attribute(), target.value()));
        }

        /** The slice of {@code list}'s value; of no value, no value. */
        private static Fact<?> slice(Plan.Slice slice, Fact<?> list) {
            if (list.value() == null) {
                return list;
            }
            List<?> items = (List<?>) list.value();
            int from = (int) Math.min(slice.from().orElse(0L), items.size());
            int to = (int) Math.min(slice.to().orElse((long) items.size()), items.size());
            return list.withValue(List.copyOf(items.subList(from, Math.max(from, to))));
        }

        /**
         * {@code exists(x)}: TRUE where {@code x} has a value; FALSE where it doesn't exist ({@link Operand}: a call
         * with no value, an element past the end), kept as a value so a column shows it rather than dropping the row;
         * UNKNOWN where it is undetermined, or is the {@code Bool} UNKNOWN. Labelled by the argument.
         */
        private static Fact<?> present(Operand arg) {
            Fact<?> fact = arg.fact();
            if (arg.missing() || fact.truth() == Tri.FALSE) {
                return fact.withTruth(Tri.TRUE).withValue(Tri.FALSE);
            }
            return fact.withValue(fact.value() == null || fact.value() == Tri.UNKNOWN ? Tri.UNKNOWN : Tri.TRUE);
        }

        /** {@code size(list)} of {@code list}'s value, as an {@code Int}; of no value, no value, undetermined unless it doesn't exist. */
        private static Fact<?> size(Fact<?> list) {
            if (list.value() == null) {
                return list.truth() == Tri.FALSE ? list : list.undetermined();
            }
            return list.withValue((long) ((List<?>) list.value()).size());
        }

        /** {@code type(x)} or {@code str(x)} of {@code arg}. */
        private static Fact<?> builtin(Plan.Builtin builtin, Fact<?> arg) {
            String result = builtin.function().apply(builtin.args().getFirst().type(), arg.value());
            // No value in, or no text for the Bool UNKNOWN: no value out, undetermined unless the argument doesn't exist.
            return result == null && arg.truth() != Tri.FALSE ? arg.undetermined() : arg.withValue(result);
        }

        /**
         * {@code startsWith(s, prefix)}, {@code endsWith(s, suffix)}, {@code contains(s, part)} or {@code matches(s,
         * regex)}: FALSE where an argument doesn't exist ({@link Operand}), as it equals nothing; UNKNOWN where one is
         * undetermined; and UNKNOWN, saying why, where a pattern that isn't a literal turns out not to be a Java
         * regular expression (a literal one is checked before anything runs). Labelled as {@code ==} is, by both
         * arguments.
         */
        private Fact<?> stringTest(Plan.Builtin test, Map<String, Object> env) {
            Operand s = operand(test.args().get(0), env);
            Operand argument = operand(test.args().get(1), env);
            Fact<?> label = s.fact().and(argument.fact());
            if (s.missing() || argument.missing()) {
                return label.withValue(Tri.FALSE);
            }
            if (s.fact().value() == null || argument.fact().value() == null) {
                return label.withValue(Tri.UNKNOWN);
            }
            String text = (String) s.fact().value();
            String other = (String) argument.fact().value();
            if (test.function() != Builtins.Function.MATCHES) {
                return label.withValue(Tri.of(test.function().test(text, other)));
            }
            Object pattern = regexes.computeIfAbsent(other, regex -> {
                try {
                    return Pattern.compile(regex);
                } catch (PatternSyntaxException invalid) {
                    return invalid;
                }
            });
            if (pattern instanceof PatternSyntaxException invalid) {
                return label.withValue(Tri.UNKNOWN).because(new Evidence(Printer.print((dev.crain.bjteprobe.query.tree.Expr) new dev.crain.bjteprobe.query.tree.Expr.Str(other)) + " isn't a Java regular expression: "
                        + invalid.getDescription() + " near index " + invalid.getIndex(), Location.NOWHERE));
            }
            // Find: the pattern anchors where it says so.
            return label.withValue(Tri.of(((Pattern) pattern).matcher(text).find()));
        }

        /** {@code ==} between two values: UNKNOWN where either is undetermined (null, or the {@code Bool} UNKNOWN). */
        private static Tri same(Object left, Object right) {
            if (left == null || right == null) {
                return Tri.UNKNOWN;
            }
            if (left instanceof Tri && right instanceof Tri) {
                return left == Tri.UNKNOWN || right == Tri.UNKNOWN ? Tri.UNKNOWN : Tri.of(left == right);
            }
            return Tri.of(Objects.equals(left, right));
        }

        /**
         * A narrowed row's typed attribute: the attribute of the first symbol the row matches as a branch, read by the
         * matcher. A row the where clause kept without deciding the narrowing (an UNKNOWN comparison) may match none,
         * and has no value.
         */
        private Matcher.Read read(Plan.SymbolGet get, Object entity) {
            for (AttrSym<?> attribute : get.attributes()) {
                if ((!ReadCheck.ON ? get.matcher().match(entity, attribute.owner(), Matcher.Reach.BRANCH, this)
                        : checked(get.matcher(), entity, () -> get.matcher().match(entity, attribute.owner(), Matcher.Reach.BRANCH, this))).value() == Tri.TRUE) {
                    return !ReadCheck.ON ? get.matcher().read(entity, attribute, this)
                            : checked(get.matcher(), entity, () -> get.matcher().read(entity, attribute, this));
                }
            }
            return new Matcher.Read(null, Location.NOWHERE);
        }

        /**
         * {@code a.text} for {@code a.value.text}: only on an annotation with one attribute, as the scan declares it.
         * With more, it is an error found as the query runs: the value is UNKNOWN and the result says so. Where the
         * annotation's attributes can't be read, the value is UNKNOWN, saying why.
         */
        private Fact<?> shorthand(Plan.Shorthand shorthand, Map<String, Object> env) {
            Fact<?> row = value(shorthand.read().target(), env);
            if (row.value() == null) {
                return row;
            }
            String annotation = "@" + schema.symbols().shortestName(shorthand.read().attributes().getFirst().owner());
            String rule = shorthand.written() + " is short for " + shorthand.meant() + " on an annotation with one attribute";
            Optional<List<String>> elements = checked(shorthand.read().matcher(), row.value(),
                    () -> shorthand.read().matcher().elements(row.value(), this));
            if (elements.isEmpty()) {
                return row.undetermined().because(new Evidence(rule + ", and which attributes " + annotation + " has can't be read",
                        Location.NOWHERE));
            }
            if (elements.get().size() > 1) {
                String message = rule + ", and " + annotation + " has " + elements.get().size() + " (" + String.join(", ", elements.get())
                        + "); write " + shorthand.meant();
                diagnostics.add(Diagnostic.error("AMBIGUOUS_SHORTHAND", message, Location.NOWHERE));
                return row.undetermined().because(new Evidence(message, Location.NOWHERE));
            }
            Fact<?> value = row.withValue(read(shorthand.read(), row.value()).value());
            return value.withValue(value.value() == null ? null : get(shorthand.accessor(), value.value()));
        }

        /**
         * A call, its arguments' labels added: each argument, and where it was read (an attribute's origin on its entity,
         * else nowhere). Missing ({@link Operand}) where the function itself answers no value (a FALSE fact) and its body
         * covers the scan for certain: its fact then keeps the arguments' label and the function's evidence, rather than
         * its FALSE, which {@link #value} puts back where the call is selected. A library absent from the classpath, or a
         * body that may not cover the scan, leaves the call in doubt, so it isn't missing.
         */
        private Operand call(FunctionDef function, List<Plan.Value> args, Map<String, Object> env) {
            List<Fact<?>> facts = new ArrayList<>();
            List<Location> origins = new ArrayList<>();
            for (Plan.Value arg : args) {
                if (arg instanceof Plan.Get get) {
                    Fact<?> target = value(get.target(), env);
                    facts.add(target.withValue(target.value() == null ? null : get(get.attribute(), target.value())));
                    origins.add(get.attribute().origin(target.value()));
                } else if (arg instanceof Plan.SymbolGet get) {
                    Fact<?> target = value(get.target(), env);
                    Matcher.Read read = read(get, target.value());
                    facts.add(target.withValue(read.value()));
                    origins.add(read.origin());
                } else {
                    facts.add(value(arg, env));
                    origins.add(Location.NOWHERE);
                }
            }
            Covered covered = covered(function, () -> checked(function, null,
                    () -> function.apply(facts.stream().<Object>map(Fact::value).toList(), origins, this)));
            Fact<?> result = covered.fact();
            boolean none = !covered.inDoubt() && result.truth() == Tri.FALSE && result.value() == null;
            if (none) {
                result = result.withTruth(Tri.TRUE);
            }
            for (Fact<?> arg : facts) {
                result = result.and(arg);
            }
            return new Operand(result, none);
        }

        /**
         * A function's answer, and whether coverage leaves it in doubt: its library absent from the classpath, or present
         * at versions its body may not cover. Absent, it is a FALSE fact, as a genuine "no value" is, so this says which.
         */
        private record Covered(Fact<?> fact, boolean inDoubt) {
        }

        /**
         * A call of {@code function}, as far as its body covers the scan's version of each library it is for ({@link
         * FunctionDef#covers}; {@link Coverage}). A library absent from the classpath leaves nothing to answer: no
         * value, a FALSE fact, as a relation has no rows, and a WARNING diagnostic {@code LIBRARY_ABSENT} saying so,
         * once per function per statement, since a result dedups its diagnostics. Present at a version no body covers,
         * the call is undetermined, with a {@code NO_BODY} warning and that reason as evidence. Where the scan may or
         * may not be at a covered version (an inferred range that is partly covered, or a classpath that can't tell),
         * the body's value is UNKNOWN, with the same warning and evidence.
         */
        private Covered covered(FunctionDef function, Supplier<Fact<?>> body) {
            if (function.covers().isEmpty()) {
                return new Covered(body.get(), false);
            }
            String name = store.qualified(function);
            List<Coverage.Library> libraries = Coverage.of(store.platform(), function.covers());
            for (Coverage.Library library : libraries) {
                if (library instanceof Coverage.Absent absent) {
                    String why = name + " has nothing to answer: " + absent.library() + " isn't on the classpath";
                    diagnostics.add(Diagnostic.warning("LIBRARY_ABSENT", why + ", so it has no value", Location.NOWHERE));
                    return new Covered(Fact.of(null).withTruth(Tri.FALSE).because(new Evidence(why, Location.NOWHERE)), true);
                }
            }
            List<Evidence> doubts = new ArrayList<>();
            boolean undetermined = false;
            for (Coverage.Library library : libraries) {
                Optional<String> noBody = library.noBody(name);
                if (noBody.isPresent()) {
                    diagnostics.add(Diagnostic.warning("NO_BODY", noBody.get(), Location.NOWHERE));
                    doubts.add(new Evidence(noBody.get(), Location.NOWHERE));
                    undetermined |= library instanceof Coverage.Gap gap && gap.whole();
                }
            }
            Fact<?> result = undetermined ? Fact.of(null).undetermined() : body.get();
            if (!doubts.isEmpty() && !undetermined) {
                result = result.withTruth(result.truth().and(Tri.UNKNOWN));
            }
            for (Evidence doubt : doubts) {
                result = result.because(doubt);
            }
            return new Covered(result, !doubts.isEmpty());
        }
    }

}
