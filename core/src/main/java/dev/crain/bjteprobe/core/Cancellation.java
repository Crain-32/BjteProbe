package dev.crain.bjteprobe.core;

/**
 * Stopping a statement that runs too long: the front end interrupts the thread running it ({@link Thread#interrupt}),
 * and the engine, at its next check site, clears the thread's interrupt ({@link Thread#interrupted()}) and throws
 * {@link Cancelled}.
 *
 * <p>The check sites are the engine's units of work: a memo's compute and a strategy's extraction, before they start;
 * each method of the call-site index and of the live-code walk; each callee summary and each basic block a dataflow
 * analysis visits; each step of a flow search; each class a code relation reads; and each row of each binding of a
 * statement (and each row bucketed for a keyed join). Each costs one read of the thread's interrupt flag, so the time
 * to cancel is bounded by the longest stretch of work between two of them.
 *
 * <p>What a check site may interrupt is left as if it hadn't started: a memo whose compute was cancelled isn't
 * stored, a strategy cancelled mid-extraction leaves no outcome, and an index method half-read is read again by the
 * next use. What finished before it (a nested memo, an indexed method) is complete, so it stays.
 *
 * <p><b>Deadlines.</b> A statement may also be stopped by its {@code timeout}: a {@link Deadline} armed on the thread
 * interrupts it when it expires, and the next check site throws {@link TimedOut} (a kind of {@link Cancelled}, so
 * everything that lets a cancel through lets it through) instead. The caller that armed it catches it and keeps what
 * the statement finished; a cancel of the user's own stays a {@link Cancelled}. Checking costs nothing more: the
 * deadline is read only once the thread is interrupted.
 */
public final class Cancellation {
    private Cancellation() {
    }

    /**
     * The statement (or prime step) running on this thread was cancelled: thrown at a check site once the thread was
     * interrupted, with the interrupt cleared. It carries no stack trace (it is thrown to unwind, not to report).
     */
    public static class Cancelled extends RuntimeException {
        public Cancelled() {
            super("cancelled", null, false, false);
        }
    }

    /**
     * The statement running on this thread passed its deadline ({@link Deadline}): thrown at a check site once the
     * deadline interrupted the thread, with the interrupt cleared. A {@link Cancelled}, so whatever lets a cancel
     * through lets it through, and whatever a cancel leaves unfinished is left as unfinished; the caller that armed the
     * deadline catches it.
     */
    public static final class TimedOut extends Cancelled {
        private final transient Deadline deadline;
        private final long seconds;

        private TimedOut(Deadline deadline) {
            this.deadline = deadline;
            this.seconds = deadline.seconds();
        }

        /** Whether it is {@code deadline}'s: a statement inside another catches only its own, and lets the outer one's through. */
        public boolean of(Deadline deadline) {
            return this.deadline == deadline;
        }

        /** The deadline's length, in seconds. */
        public long seconds() {
            return seconds;
        }
    }

    /** What schedules a deadline's expiry: the system's clock, or a test's own. */
    @FunctionalInterface
    public interface Timer {
        /** Runs {@code expire} once, {@code seconds} from now; the returned action cancels it if it hasn't run. */
        Runnable schedule(long seconds, Runnable expire);
    }

    private static final ThreadLocal<Deadline> ARMED = new ThreadLocal<>();
    /**
     * The system's clock for deadlines: one daemon thread, made the first time a deadline is armed, that wakes at most
     * every {@link Watch#TICK_MILLIS} ms while a deadline is pending and expires those past due. Arming one is adding it
     * to a set and disarming removing it, so a statement pays nothing measurable for its deadline; an expiry may come up
     * to one tick late, which a timeout in whole seconds doesn't notice.
     */
    private static final Timer SYSTEM = (seconds, expire) -> Watch.add(System.nanoTime() + seconds * 1_000_000_000L, expire);

    /** The deadlines the system's clock watches, and its thread. */
    private static final class Watch {
        static final long TICK_MILLIS = 100;
        private static final java.util.Set<Entry> PENDING = java.util.concurrent.ConcurrentHashMap.newKeySet();
        private static volatile Thread thread;

        private record Entry(long due, Runnable expire) {
            // By identity: two deadlines due at once are two entries.
            @Override
            public boolean equals(Object other) {
                return this == other;
            }

            @Override
            public int hashCode() {
                return System.identityHashCode(this);
            }
        }

        static Runnable add(long due, Runnable expire) {
            Entry entry = new Entry(due, expire);
            PENDING.add(entry);
            if (thread == null) {
                start();
            }
            return () -> PENDING.remove(entry);
        }

        private static synchronized void start() {
            if (thread != null) {
                return;
            }
            Thread watching = new Thread(Watch::run, "bjteprobe-deadlines");
            watching.setDaemon(true);
            thread = watching;
            watching.start();
        }

        private static void run() {
            while (true) {
                try {
                    Thread.sleep(TICK_MILLIS);
                } catch (InterruptedException e) {
                    // Nothing interrupts it; keep watching.
                }
                long now = System.nanoTime();
                for (Entry entry : PENDING) {
                    if (now - entry.due() >= 0 && PENDING.remove(entry)) {
                        entry.expire().run();
                    }
                }
            }
        }
    }

    /**
     * A statement's time limit on the thread running it: armed with {@link #arm}, it interrupts the thread when it
     * expires, and the thread's next check site throws {@link TimedOut}. {@link #close} disarms it: an expiry after that
     * does nothing, and one that came too late to be seen is taken back, so no interrupt of a deadline's outlives it.
     */
    public static final class Deadline implements AutoCloseable {
        private final Thread thread;
        private final long seconds;
        private final Deadline outer;
        private Runnable cancel = () -> { };
        /** Guarded by this: whether it expired, and whether it was closed. */
        private boolean expired;
        private boolean closed;

        private Deadline(Thread thread, long seconds, Deadline outer) {
            this.thread = thread;
            this.seconds = seconds;
            this.outer = outer;
        }

        /** A deadline {@code seconds} from now for the current thread, on the system's clock; none (a no-op) for 0 or less. */
        public static Deadline arm(long seconds) {
            return arm(seconds, SYSTEM);
        }

        /** A deadline {@code seconds} from now for the current thread, scheduled by {@code timer}; none for 0 or less. */
        public static Deadline arm(long seconds, Timer timer) {
            Deadline deadline = new Deadline(Thread.currentThread(), seconds, ARMED.get());
            if (seconds <= 0) {
                deadline.closed = true;
                return deadline;
            }
            ARMED.set(deadline);
            deadline.cancel = timer.schedule(seconds, deadline::expire);
            return deadline;
        }

        private void expire() {
            synchronized (this) {
                if (closed || expired) {
                    return;
                }
                expired = true;
                thread.interrupt();
            }
        }

        /** Whether it is armed: not closed, and for more than 0 seconds. */
        synchronized boolean open() {
            return !closed;
        }

        /** Whether it expired before it was closed. */
        public synchronized boolean expired() {
            return expired;
        }

        public long seconds() {
            return seconds;
        }

        /**
         * Disarms it, from the thread it was armed on. An expiry whose interrupt no check site saw is taken back (the
         * interrupt cleared), so it reaches nothing after the statement; a cancel of the user's that came at the same
         * moment goes with it, as the statement ended anyway.
         */
        @Override
        public void close() {
            boolean wasArmed;
            synchronized (this) {
                wasArmed = !closed;
                closed = true;
                if (expired) {
                    Thread.interrupted();
                }
            }
            if (wasArmed) {
                cancel.run();
                if (ARMED.get() == this) {
                    if (outer == null) {
                        ARMED.remove();
                    } else {
                        ARMED.set(outer);
                    }
                }
            }
        }
    }

    /**
     * For tests only (the test build's {@code bjteprobe.cancellation.inject}): check sites also count down a
     * per-thread budget ({@link #injectAfter}), and the check that exhausts it cancels as an interrupt would. Off, as in
     * every build that isn't a test, this is a constant and the JIT drops the branch.
     */
    private static final boolean INJECTABLE = Boolean.getBoolean("bjteprobe.cancellation.inject");
    private static final ThreadLocal<long[]> BUDGET = INJECTABLE ? ThreadLocal.withInitial(() -> new long[] {-1, 0, 0, 0, 0}) : null;

    /** A check site: throws {@link Cancelled}, clearing the interrupt, if this thread was interrupted. */
    public static void check() {
        if (Thread.interrupted()) {
            throw interrupted();
        }
        if (INJECTABLE) {
            injected();
        }
    }

    /** What an interrupt seen at a check site means: the armed deadline's expiry, or a cancel. */
    private static Cancelled interrupted() {
        for (Deadline deadline = ARMED.get(); deadline != null; deadline = deadline.outer) {
            if (deadline.expired()) {
                return new TimedOut(deadline);
            }
        }
        return new Cancelled();
    }

    /** Whether this thread has a cancellation pending, which the next check site will throw; doesn't clear it. */
    public static boolean pending() {
        return Thread.currentThread().isInterrupted();
    }

    /**
     * Throws {@link Cancelled} if {@code failure} is one, else returns: for code that catches every
     * {@link RuntimeException} to report a failure ({@code STRATEGY_FAILED}, {@code LIFT_FAILED}), which must let a
     * cancellation through rather than record it as the thing failing.
     */
    public static void rethrowIfCancelled(Throwable failure) {
        if (failure instanceof Cancelled cancelled) {
            throw cancelled;
        }
    }

    private static void injected() {
        long[] budget = BUDGET.get();
        budget[1]++;
        if (budget[2] != 0) {
            // Measuring: the longest stretch between two check sites, and where it ended.
            long now = System.nanoTime();
            long gap = now - budget[2];
            budget[2] = now;
            if (gap > budget[3]) {
                budget[3] = gap;
                LONGEST.set(new Throwable("the longest stretch between check sites ended here"));
            }
        }
        if (budget[0] > 0 && --budget[0] == 0) {
            budget[0] = -1;
            if (budget[4] > 0) {
                budget[4] = 0;
                // As a deadline's expiry would be seen here: only while one is armed.
                Deadline deadline = ARMED.get();
                if (deadline != null && deadline.open()) {
                    throw new TimedOut(deadline);
                }
                return;
            }
            throw new Cancelled();
        }
    }

    private static final ThreadLocal<Throwable> LONGEST = new ThreadLocal<>();

    /** Test build only, for measuring: what {@link #longest()} says, from here on this thread. */
    public static void startTiming() {
        long[] budget = BUDGET.get();
        budget[2] = System.nanoTime();
        budget[3] = 0;
        LONGEST.remove();
    }

    /**
     * Test build only, for measuring: the longest stretch, in nanoseconds, between two check sites (or from
     * {@link #startTiming} to the first) on this thread since {@link #startTiming}, and where it ended; timing stops.
     */
    public static Longest longest() {
        long[] budget = BUDGET.get();
        long gap = budget[3];
        Throwable at = LONGEST.get();
        if (budget[2] != 0 && System.nanoTime() - budget[2] > gap) {
            // The stretch from the last check site to now counts too: the end of the call is where a late cancel is seen.
            gap = System.nanoTime() - budget[2];
            at = null;
        }
        budget[2] = 0;
        budget[3] = 0;
        LONGEST.remove();
        return new Longest(gap, at);
    }

    /** The longest stretch between two check sites: its length in nanoseconds, and a trace of where it ended (null: at the end). */
    public record Longest(long nanos, Throwable endedAt) {
    }

    /**
     * Test build only: the {@code checks}-th check site this thread passes from now cancels (1: the next one); 0 or less
     * turns injection off for this thread. Throws where the test build's {@code bjteprobe.cancellation.inject} isn't
     * set.
     */
    public static void injectAfter(long checks) {
        if (!INJECTABLE) {
            throw new IllegalStateException("Cancellation injection needs -Dbjteprobe.cancellation.inject=true");
        }
        BUDGET.get()[0] = checks <= 0 ? -1 : checks;
        BUDGET.get()[4] = 0;
    }

    /**
     * Test build only: the {@code checks}-th check site this thread passes from now times out, as the armed deadline
     * expiring there would ({@link TimedOut}, with the deadline's length); nothing happens there if no deadline is armed.
     * 0 or less turns injection off. Throws where the test build's {@code bjteprobe.cancellation.inject} isn't set.
     */
    public static void injectTimeoutAfter(long checks) {
        injectAfter(checks);
        BUDGET.get()[4] = checks <= 0 ? 0 : 1;
    }

    /** Test build only: the check sites this thread has passed so far (0 where injection isn't on). */
    public static long checked() {
        return INJECTABLE ? BUDGET.get()[1] : 0;
    }

    /** Whether the test build's injection is on. */
    public static boolean injectable() {
        return INJECTABLE;
    }
}
