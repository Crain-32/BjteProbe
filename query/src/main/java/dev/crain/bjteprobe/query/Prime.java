package dev.crain.bjteprobe.query;

import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.query.eval.Evaluator;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.schema.Primer;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * A prime of one scan ({@link Queries#prime}): builds what the domains' statements would build on first use, in steps
 * under the scan's evaluator's lock, so it never runs beside a statement on the scan. Answers are the same as with no
 * prime. It has two parts:
 *
 * <ul>
 *   <li><b>Indexing</b>: each {@link Primer}'s {@link Primer.Job} (the spring domain's: the call-site index, a method at a
 *       time, then {@code m.callers}' index). A statement that asks for the lock meanwhile gets it after the step's
 *       current unit of work, and builds what is left itself if it needs it; the prime yields to it, resumes after it,
 *       and carries on until the index is complete.</li>
 *   <li><b>Warming</b>: each primer's {@link Primer#query()}, run once and its result dropped, so whatever such a
 *       statement builds on first use (the {@code trace} relation, say) is built. It runs after all the indexing, and is
 *       dropped for good once a user statement has started on the scan: not started after that, and cancelled if it is
 *       running ({@link Evaluator#warm}). User statements build what they need themselves.</li>
 * </ul>
 *
 * Where the line falls: a scan-wide lookup structure that any statement touching any part of it must build whole (the
 * call-site index; {@code m.callers}' index, the call-site index reversed) is indexing; running a representative
 * statement to fill whatever it memoises is warming.
 *
 * <p>Run it on a thread of its own with {@link #start()}, or on the caller's with {@link #run()}; read
 * {@link #progress()} from any thread; {@link #cancel()} stops it after its current unit of work, as dropping the scan
 * ({@link Queries#release}) does, and so does interrupting the thread running it. The prime is never stopped by a
 * statement's cancellation: that interrupts the statement's thread, never the prime's.
 */
public final class Prime {
    /** Where the prime is: not started, running, or finished as done, cancelled or failed ({@link #failure()}). */
    public enum State { WAITING, RUNNING, DONE, CANCELLED, FAILED }

    /** Where the warming is. */
    public enum Warming {
        /** Not started: the indexing runs first. */
        PENDING,
        RUNNING,
        /** Every primer's query ran. */
        DONE,
        /** A user statement started on the scan, so the warming was dropped for good (before or while it ran). */
        DROPPED,
        /** The prime stopped (cancelled or failed) before the warming finished. */
        STOPPED
    }

    /**
     * Units of work done and in all, and the state: each primer's indexing units (the spring domain's: one per method of
     * the call-site index, then one for {@code m.callers}), then one per primer for its warming query. A dropped warming
     * counts as done, so {@code done == total} once the prime is {@link State#DONE}. {@code indexed}: the indexing is
     * complete; {@code warming}: where the warming is. {@link State#DONE} means the indexing is complete and the warming
     * ran or was dropped.
     */
    public record Progress(int done, int total, State state, boolean indexed, Warming warming) {
    }

    /** One primer's work, with the statement whose context it runs in. */
    record Part(Plan.Statement statement, Primer.Job job) {
    }

    private volatile Evaluator evaluator;
    private final List<Part> parts;
    /** {@link #NEW}, then {@link #CLAIMED} (a caller runs it) or {@link #UNRUN} (cancelled before it started). */
    private final AtomicInteger phase = new AtomicInteger(NEW);
    private static final int NEW = 0;
    private static final int CLAIMED = 1;
    private static final int UNRUN = 2;
    private final CountDownLatch finished = new CountDownLatch(1);
    private final Runnable cancel = this::cancel;
    private volatile boolean cancelled;
    private volatile State state = State.WAITING;
    private volatile Throwable failure;
    /** How many primers' queries have run (or been dropped), each one unit of the warming. */
    private volatile int queries;
    private volatile boolean indexed;
    /** The thread running the prime, while it runs: {@link #cancel()} stops a warming it is running. */
    private volatile Thread runner;
    private volatile Warming warming = Warming.PENDING;

    Prime(Evaluator evaluator, List<Part> parts) {
        this.evaluator = evaluator;
        this.parts = List.copyOf(parts);
        // Registered from the start, so releasing the scan cancels a prime not yet run too.
        evaluator.primeStarted(cancel);
        if (evaluator.forgotten()) {
            cancel();
        }
    }

    /** Runs the prime on a new daemon thread; returns this. A prime runs once; one cancelled before it starts doesn't. */
    public Prime start() {
        if (claim()) {
            dev.crain.bjteprobe.core.EngineThreads.daemon("call-site prime", this::runClaimed).start();
        }
        return this;
    }

    /** Runs the prime on this thread, until it's done, cancelled or failed. A prime runs once; one cancelled before it starts doesn't. */
    public void run() {
        if (claim()) {
            runClaimed();
        }
    }

    /** Whether this caller runs the prime: false if it was cancelled before it started; throws if it already started. */
    private boolean claim() {
        if (phase.compareAndSet(NEW, CLAIMED)) {
            return true;
        }
        if (phase.get() == UNRUN) {
            return false;
        }
        throw new IllegalStateException("A prime runs once");
    }

    private void runClaimed() {
        Evaluator on = evaluator;
        runner = Thread.currentThread();
        try {
            state = State.RUNNING;
            // Indexing: every primer's job, to the end, yielding to each statement that waits for the scan.
            for (Part part : parts) {
                while (true) {
                    if (!yieldTo(on)) {
                        stop(State.CANCELLED);
                        return;
                    }
                    if (on.prime(part.statement(), part.job(), () -> stopped(on))) {
                        break;
                    }
                }
            }
            indexed = true;
            // Warming: each primer's query, its result dropped, unless a user statement has started on the scan.
            warming = Warming.RUNNING;
            for (Part part : parts) {
                if (!yieldTo(on)) {
                    stop(State.CANCELLED);
                    return;
                }
                Evaluator.Warmed warmed = on.warm(part.statement(), () -> cancelled);
                if (warmed == Evaluator.Warmed.FORGOTTEN || warmed == Evaluator.Warmed.CANCELLED) {
                    stop(State.CANCELLED);
                    return;
                }
                if (warmed == Evaluator.Warmed.DROPPED) {
                    warming = Warming.DROPPED;
                    queries = parts.size();
                    state = State.DONE;
                    return;
                }
                queries++;
            }
            warming = Warming.DONE;
            // All of it ran: a cancel that came during the last unit came too late to stop anything.
            state = State.DONE;
        } catch (Cancellation.Cancelled interrupted) {
            // This thread was interrupted: the prime's owner stopping it. What it finished stays built.
            stop(State.CANCELLED);
        } catch (RuntimeException | Error failed) {
            failure = failed;
            stop(State.FAILED);
        } finally {
            runner = null;
            on.primeEnded(cancel);
            // A finished prime keeps nothing of the scan's.
            evaluator = null;
            finished.countDown();
        }
    }

    private void stop(State stopped) {
        if (warming != Warming.DONE && warming != Warming.DROPPED) {
            warming = Warming.STOPPED;
        }
        state = stopped;
    }

    /**
     * Waits until no statement is waiting for the lock: the prime would take it straight back otherwise. False once
     * stopped, by {@link #cancel()}, the scan's release, or an interrupt of this thread (consumed).
     */
    private boolean yieldTo(Evaluator on) {
        while (on.waiting() > 0 && !stopped(on)) {
            LockSupport.parkNanos(200_000);
        }
        return !stopped(on);
    }

    private boolean stopped(Evaluator on) {
        if (Thread.currentThread().isInterrupted()) {
            Thread.interrupted();
            cancelled = true;
        }
        return cancelled || on.forgotten();
    }

    /** Stops the prime after its current unit of work; what it built is kept, and a statement builds the rest. */
    public void cancel() {
        cancelled = true;
        // A warming running stops at its next check site, rather than running to its end.
        Evaluator scanned = evaluator;
        Thread running = runner;
        if (scanned != null && running != null) {
            scanned.cancelWarming(running);
        }
        if (phase.compareAndSet(NEW, UNRUN)) {
            // Never started: nothing will run it.
            warming = Warming.STOPPED;
            state = State.CANCELLED;
            Evaluator on = evaluator;
            evaluator = null;
            if (on != null) {
                on.primeEnded(cancel);
            }
            finished.countDown();
        }
    }

    public Progress progress() {
        // The state first: a prime seen DONE has its counts final.
        State now = state;
        int done = 0;
        int total = 0;
        for (Part part : parts) {
            done += part.job().done();
            total += part.job().total() + 1;
        }
        done += queries;
        return new Progress(done, total, now, indexed, warming);
    }

    /** Whether the indexing is complete: what a statement finds ready from here, whatever the warming does. */
    public boolean indexed() {
        return indexed;
    }

    /** Where the warming is. */
    public Warming warming() {
        return warming;
    }

    public State state() {
        return state;
    }

    /**
     * Why the prime failed: an exception a step threw. What failed is left unbuilt (a method of the call-site index, or a
     * memo), so the statement that next needs it builds it again, and throws as it would have with no prime.
     */
    public Optional<Throwable> failure() {
        return Optional.ofNullable(failure);
    }

    /** Waits until the prime has finished (done, cancelled or failed). */
    public void await() throws InterruptedException {
        finished.await();
    }

    /** As {@link #await()}, for at most {@code timeout}; returns whether it has finished. */
    public boolean await(long timeout, TimeUnit unit) throws InterruptedException {
        return finished.await(timeout, unit);
    }
}
