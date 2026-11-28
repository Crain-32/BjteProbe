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
 */
public final class Cancellation {
    private Cancellation() {
    }

    /**
     * The statement (or prime step) running on this thread was cancelled: thrown at a check site once the thread was
     * interrupted, with the interrupt cleared. It carries no stack trace (it is thrown to unwind, not to report).
     */
    public static final class Cancelled extends RuntimeException {
        public Cancelled() {
            super("cancelled", null, false, false);
        }
    }

    /**
     * For tests only (the test build's {@code bjteprobe.cancellation.inject}): check sites also count down a
     * per-thread budget ({@link #injectAfter}), and the check that exhausts it cancels as an interrupt would. Off, as in
     * every build that isn't a test, this is a constant and the JIT drops the branch.
     */
    private static final boolean INJECTABLE = Boolean.getBoolean("bjteprobe.cancellation.inject");
    private static final ThreadLocal<long[]> BUDGET = INJECTABLE ? ThreadLocal.withInitial(() -> new long[] {-1, 0, 0, 0}) : null;

    /** A check site: throws {@link Cancelled}, clearing the interrupt, if this thread was interrupted. */
    public static void check() {
        if (Thread.interrupted()) {
            throw new Cancelled();
        }
        if (INJECTABLE) {
            injected();
        }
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
