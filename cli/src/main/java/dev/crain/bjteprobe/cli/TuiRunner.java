package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.core.Cancellation;
import dev.crain.bjteprobe.core.Rendering;
import dev.crain.bjteprobe.query.eval.Checker;
import dev.crain.bjteprobe.query.syntax.Problem;
import dev.crain.bjteprobe.query.syntax.SourceText;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Runs the TUI's statements off the UI thread, one at a time, on one thread. Each prints through {@link ScanRun}, as
 * the one-shot command does, into the results pane's buffers.
 *
 * <p>Every request is queued and run in the order asked (F5 pressed five times runs five times; none replaces another),
 * and the running one can be cancelled ({@link #cancel()}) through the engine's contract
 * ({@link dev.crain.bjteprobe.query.Queries}, "Cancelling a statement"): the worker thread is interrupted, the engine
 * throws {@link Cancellation.Cancelled} at its next check site, and the request ends {@link #CANCELLED} with what its
 * finished statements printed; the queue carries on with the next request. The interrupt is sent only while the request
 * is current, checked under the lock the worker takes to finish it, and the worker clears any interrupt left over
 * before the next request, so a cancel never reaches another request. The primes run on {@link TuiScans}' own threads,
 * which a statement's interrupt never reaches; a statement that builds index methods itself keeps those it finished
 * when cancelled, and the prime resumes from there (the engine's contract).
 */
final class TuiRunner {
    enum Kind {
        /** F5: the buffer on the active scan. */
        BUFFER("F5"),
        /** Ctrl-E: the statement at the cursor on the active scan. */
        CURSOR("Ctrl-E"),
        /** Shift-F5: the buffer on every scan. */
        ALL("Shift-F5");

        final String key;

        Kind(String key) {
            this.key = key;
        }
    }

    /** What to run: a copy of the buffer as it was when asked, and where. */
    record Request(long id, Kind kind, SourceText buffer, int cursor, QueryLibrary library, List<TuiScans.Entry> scans, Arguments.Format format) {
    }

    /**
     * What a request printed: the results pane's text, its exit status as the one-shot command's ({@link #CANCELLED} if
     * it was cancelled), and how long it took.
     */
    record Outcome(Request request, int status, String out, String err, long millis, List<TuiTable.Set> sets) {
        Outcome {
            sets = List.copyOf(sets);
        }

        boolean cancelled() {
            return status == CANCELLED;
        }
    }

    /**
     * A cancelled request's status: the TUI's own (the one-shot command has no cancel; Ctrl-C ends its JVM). 130 is what a
     * shell reports for a command stopped by Ctrl-C.
     */
    static final int CANCELLED = 130;

    /** The request being worked on, its thread, when it started, and whether a cancel was asked for. Guarded by {@link #lock}. */
    private static final class Current {
        final Request request;
        final Thread thread;
        final long started;
        boolean cancelAsked;

        Current(Request request, Thread thread, long started) {
            this.request = request;
            this.thread = thread;
            this.started = started;
        }
    }

    /** The request running now, and the scan it is on (for the waiting status). */
    record Running(Request request, TuiScans.Entry scan, long started) {
    }

    private final Optional<String> with;
    private final Optional<String> assume;
    private final Optional<Rendering.Verbosity> verbosity;
    private final Consumer<Outcome> done;
    private final ExecutorService thread = Executors.newSingleThreadExecutor(TuiScans.daemon("bprobe statements"));
    /** Guards {@link #queue}, {@link #current} and {@link #closed}; the interrupt that cancels is sent holding it. */
    private final Object lock = new Object();
    /** The requests asked for and not started, in order. */
    private final Deque<Request> queue = new ArrayDeque<>();
    private Current current;
    private boolean closed;
    private final AtomicReference<Running> running = new AtomicReference<>();
    /** Tests only: when set, a statement waits on it once it is marked as running on its scan, before it uses the scan. */
    volatile java.util.concurrent.CountDownLatch useGate;
    /** Tests only: run first in each request, to stand for a failure anywhere in it. */
    volatile Runnable beforeRun;

    TuiRunner(Optional<String> with, Optional<String> assume, Optional<Rendering.Verbosity> verbosity, Consumer<Outcome> done) {
        this.with = with;
        this.assume = assume;
        this.verbosity = verbosity;
        this.done = done;
    }

    TuiRunner(Optional<String> with, Optional<String> assume, Consumer<Outcome> done) {
        this(with, assume, Optional.empty(), done);
    }

    /** Queues {@code request} after those asked for before it. */
    void submit(Request request) {
        synchronized (lock) {
            if (closed) {
                return;
            }
            queue.addLast(request);
        }
        thread.execute(this::next);
    }

    Optional<Running> running() {
        return Optional.ofNullable(running.get());
    }

    /** Whether a request is being worked on or waits in the queue. */
    boolean busy() {
        synchronized (lock) {
            return current != null || !queue.isEmpty();
        }
    }

    /** The request being worked on, if any. */
    Optional<Request> current() {
        synchronized (lock) {
            return current == null ? Optional.empty() : Optional.of(current.request);
        }
    }

    /** The requests waiting, in the order they will run. */
    List<Request> queued() {
        synchronized (lock) {
            return List.copyOf(queue);
        }
    }

    /**
     * Cancels the request being worked on: interrupts its thread, so the engine stops at its next check site.
     * Returns the request, or empty if none runs. The queued requests stay queued and run next.
     */
    Optional<Request> cancel() {
        synchronized (lock) {
            if (current == null) {
                return Optional.empty();
            }
            current.cancelAsked = true;
            current.thread.interrupt();
            return Optional.of(current.request);
        }
    }

    /**
     * Quitting: drops the queue, cancels the running request, and lets the thread end. Doesn't wait (the threads are
     * daemons); {@link #awaitTermination} does.
     */
    void close() {
        synchronized (lock) {
            closed = true;
            queue.clear();
        }
        cancel();
        thread.shutdown();
    }

    /** Tests only: waits for the thread to end after {@link #close()}. */
    boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
        return thread.awaitTermination(timeout, unit);
    }

    private void next() {
        long start = System.nanoTime();
        Request request;
        synchronized (lock) {
            request = queue.pollFirst();
            if (request == null) {
                return;
            }
            current = new Current(request, Thread.currentThread(), start);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);
        int status;
        TuiTable.Collector collector = new TuiTable.Collector();
        Throwable stopped = null;
        // The scan the request was using when it stopped, and whether it was still loading then.
        TuiScans.Entry loading = null;
        try {
            status = run(request, Output.to(out, "the results pane"), err, collector);
        } catch (Cancellation.Cancelled | ScanRun.Cancelled e) {
            stopped = e;
            status = CANCELLED;
        } catch (UsageException e) {
            if (cancelAsked() && Thread.currentThread().isInterrupted()) {
                // Cancelled while it waited for its scan to load (a load can't be stopped; the wait can), or before a
                // scan's statements started: the check isn't cancellable, so the interrupt reaches the next scan's wait.
                stopped = e;
                status = CANCELLED;
                Running at = running.get();
                if (at != null) {
                    loading = at.scan();
                }
            } else {
                Main.usage(err, e);
                status = Main.USAGE;
            }
        } catch (RuntimeException | Error e) {
            // Any failure, an OutOfMemoryError too, is shown: the results pane never silently keeps the last results.
            err.println("bprobe: internal error: " + e);
            e.printStackTrace(err);
            status = Main.INTERNAL;
        } finally {
            synchronized (lock) {
                current = null;
                running.set(null);
            }
            // No cancel is sent from here on; one sent after the engine's last check site is cleared, never left for the next request.
            Thread.interrupted();
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        if (status == CANCELLED) {
            err.println("bprobe: cancelled after " + seconds(millis) + where(stopped, request, loading));
        }
        err.flush();
        Outcome outcome = new Outcome(request, status, out.toString(StandardCharsets.UTF_8),
                errBytes.toString(StandardCharsets.UTF_8), millis,
                collector.sets());
        Consumer<Outcome> watching = observer;
        if (watching != null) {
            watching.accept(outcome);
        }
        done.accept(outcome);
    }

    private boolean cancelAsked() {
        synchronized (lock) {
            return current != null && current.cancelAsked;
        }
    }

    /** {@code 3.2 s}: tenths of a second. */
    static String seconds(long millis) {
        return millis / 1000 + "." + millis % 1000 / 100 + " s";
    }

    private static String where(Throwable stopped, Request request, TuiScans.Entry at) {
        if (stopped instanceof ScanRun.Cancelled cancelled) {
            int scan = indexOf(request, cancelled.scan());
            List<String> above = new ArrayList<>();
            if (scan > 0) {
                above.add(scan == 1 ? "complete for " + request.scans().getFirst().name() : "complete for the " + scan + " scans before it");
            }
            if (cancelled.statement() > 0) {
                above.add((cancelled.statement() == 1 ? "the first statement's" : "the first " + cancelled.statement() + " statements'") + " on "
                        + cancelled.scan());
            }
            return ", in statement " + (cancelled.statement() + 1) + " of " + cancelled.statements() + " on " + cancelled.scan()
                    + (above.isEmpty() ? "" : " (the results above are " + String.join(", and ", above) + ")");
        }
        if (stopped instanceof UsageException && at != null) {
            int scan = indexOf(request, at.name());
            String before = scan > 0 ? " (the results above are " + (scan == 1 ? "complete for " + request.scans().getFirst().name()
                    : "complete for the " + scan + " scans before it") + ")" : "";
            return (at.isLoading() ? ", waiting for " + at.name() + " to load" : ", before its statements started on " + at.name()) + before;
        }
        return ", before its statements started";
    }

    private static int indexOf(Request request, String scan) {
        for (int i = 0; i < request.scans().size(); i++) {
            if (request.scans().get(i).name().equals(scan)) {
                return i;
            }
        }
        return -1;
    }

    /** Tests only: called with each outcome, in order, on the worker thread. */
    volatile Consumer<Outcome> observer;

    private int run(Request request, Output output, PrintStream err, ScanRun.Listener listener) {
        Runnable first = beforeRun;
        if (first != null) {
            first.run();
        }
        // As the one-shot command reads every source before any scan runs: one it can't read stops the run, exit 2.
        for (TuiScans.Entry scan : request.scans()) {
            if (scan.unreadable()) {
                throw new UsageException(scan.error().orElseThrow());
            }
        }
        List<ScanRun.Target> targets = new ArrayList<>();
        for (TuiScans.Entry scan : request.scans()) {
            targets.add(watched(request, scan));
        }
        QueryDocument whole = QueryDocument.of(request.buffer(), with, assume);
        if (request.kind() != Kind.CURSOR) {
            return ScanRun.run(whole, request.library(), targets, request.format(), verbosity, output, err, listener);
        }
        TuiStatement.Found found = TuiStatement.at(whole.parsed(), request.cursor());
        if (found instanceof TuiStatement.None none) {
            err.println("bprobe: " + none.reason());
            whole.syntaxProblems().stream().filter(Problem::isError).forEach(problem -> err.println(whole.render(problem)));
            return Main.QUERY_ERRORS;
        }
        TuiStatement statement = ((TuiStatement.Ok) found).statement();
        List<Problem> syntax = whole.syntaxProblems().stream().filter(statement::holds).toList();
        QueryDocument alone = QueryDocument.of(whole.parsed(), statement.document(), statement.extraSpans(), syntax, with, assume);
        // An error in what the statement depends on stops it (TuiStatement): a syntax error in its region or a
        // dependency's, or an error its sub-document's check reports (in it, in the defs it uses, in the configurations
        // it switches on, in the blocks around it, in the flags). The whole buffer is checked too, and its other errors
        // are shown once, and don't stop it.
        List<Problem> elsewhere = new ArrayList<>(whole.syntaxProblems().stream().filter(Problem::isError).filter(problem -> !statement.holds(problem)).toList());
        if (!whole.hasSyntaxErrors()) {
            List<List<Problem>> checks = targets.getFirst().use(scan -> {
                try {
                    return List.of(whole.check(Optional.of(scan), request.library()).problems(),
                            alone.check(Optional.of(scan), request.library()).problems());
                } catch (UncheckedIOException e) {
                    throw new UsageException(e.getMessage(), e);
                }
            });
            List<Problem> own = checks.get(1);
            // The same error is the same code at the same place: its message may differ (a list of what's declared).
            checks.getFirst().stream().filter(Problem::isError)
                    .filter(problem -> own.stream().noneMatch(mine -> mine.code().equals(problem.code()) && mine.span().equals(problem.span())))
                    .forEach(elsewhere::add);
        }
        if (!elsewhere.isEmpty()) {
            err.println("bprobe: the buffer has " + elsewhere.size() + (elsewhere.size() == 1 ? " error" : " errors")
                    + " that the statement at the cursor doesn't depend on, which don't stop it:");
            elsewhere.forEach(problem -> err.println(whole.render(problem)));
        }
        return ScanRun.run(alone, request.library(), targets, request.format(), verbosity, output, err, listener);
    }

    /** {@code scan}, marked as the one the request is on while it is used, for the waiting status. */
    private ScanRun.Target watched(Request request, TuiScans.Entry scan) {
        return new ScanRun.Target() {
            @Override
            public String name() {
                return scan.name();
            }

            @Override
            public java.nio.file.Path path() {
                return scan.path();
            }

            @Override
            public <T> T use(java.util.function.Function<dev.crain.bjteprobe.core.Scan, T> body) {
                running.set(new Running(request, scan, System.nanoTime()));
                java.util.concurrent.CountDownLatch gate = useGate;
                if (gate != null) {
                    try {
                        gate.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                return scan.use(body);
            }
        };
    }
}
