package dev.crain.bjteprobe.cli;

import dev.crain.bjteprobe.core.EngineThreads;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.query.Prime;
import dev.crain.bjteprobe.query.Queries;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Function;

/**
 * The TUI's scans: every {@code --sources} scan, loaded at start, and those added later; one is active. Each loads on
 * one loader thread, in order. Then, unless {@code --no-index}, its call-site index is primed in the background through
 * the engine's hook ({@link Queries#prime}): one prime with the default settings, and one with the {@code --with} /
 * {@code --assume} settings when given, one after another on a thread of the scan's own. Each scan primes on its own
 * thread from a pool of at most {@link #PRIMING} threads, so scans prime in parallel; a scan loaded while every thread
 * is busy waits for one, in the order loaded. A scan shows {@code loading}, then {@code indexing (n/m)} (its own
 * primes' progress; {@code indexing (0/?)} while it waits for a thread), then {@code ready}; a source that can't be
 * read shows its error.
 *
 * <p>Dropping a scan takes it off the list at once; on a thread of its own it then waits for the load to finish (a
 * load can't be stopped), releases the scan ({@link Queries#release}: cancels its primes, waits for a running
 * statement, forgets its evaluator and its {@code BY_SCAN} entry), waits for any statement still holding it, and closes
 * its input.
 */
final class TuiScans {
    /** One scan of the list. Its fields are written by the loader and drop threads and read by the UI. */
    static final class Entry implements ScanRun.Target {
        private final String name;
        private final Path path;
        private final String argument;
        private final CountDownLatch finished = new CountDownLatch(1);
        /** Held by a statement while it uses the scan; taken to write by a drop before it closes the input. */
        private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
        private volatile LoadedScan loaded;
        private volatile String error;
        private volatile List<Prime> primes = List.of();
        private volatile String indexError;
        private volatile boolean dropped;
        private volatile boolean released;
        /** Whether the source couldn't even be read ({@link Source#of}): the one-shot command stops before any scan runs. */
        private volatile boolean unreadable;
        /** The files the source reads: the path, and a {@code .classpath} file's entries. */
        private volatile List<Path> files = List.of();

        private Entry(String name, Path path, String argument) {
            this.name = name;
            this.path = path;
            this.argument = argument;
        }

        /** A source that couldn't be read ({@link Source#of} failed): listed with its error. */
        static Entry failed(String name, Path path, String argument, String error) {
            Entry entry = new Entry(name, path, argument);
            entry.error = error;
            entry.unreadable = true;
            entry.finished.countDown();
            return entry;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public Path path() {
            return path;
        }

        String argument() {
            return argument;
        }

        boolean isLoading() {
            return finished.getCount() > 0;
        }

        Optional<String> error() {
            return Optional.ofNullable(error);
        }

        boolean unreadable() {
            return unreadable;
        }

        List<Path> files() {
            return files;
        }

        boolean dropped() {
            return dropped;
        }

        /** Whether a drop has released the scan and closed its input. */
        boolean released() {
            return released;
        }

        /** The scan, once loaded and until dropped. */
        Optional<Scan> scan() {
            LoadedScan scan = loaded;
            return scan == null ? Optional.empty() : Optional.of(scan.scan());
        }

        List<Prime> primes() {
            return primes;
        }

        /** The primes' work done and in all, summed. */
        int[] progress() {
            int done = 0;
            int total = 0;
            for (Prime prime : primes) {
                Prime.Progress progress = prime.progress();
                done += progress.done();
                total += progress.total();
            }
            return new int[] {done, total};
        }

        /**
         * Whether every prime knows its work in all: one that hasn't started, or has started but not yet counted the
         * methods its index reads, reports only its last unit.
         */
        boolean counted() {
            for (Prime prime : primes) {
                Prime.Progress progress = prime.progress();
                if (progress.state() == Prime.State.WAITING || (progress.state() == Prime.State.RUNNING && progress.total() <= 1)) {
                    return false;
                }
            }
            return true;
        }

        /** Whether every prime has ended (done, failed or cancelled), or there is none. */
        boolean indexed() {
            for (Prime prime : primes) {
                Prime.State state = prime.progress().state();
                if (state == Prime.State.WAITING || state == Prime.State.RUNNING) {
                    return false;
                }
            }
            return true;
        }

        /** Whether some prime is running (not waiting for a thread, or ended). */
        boolean indexStarted() {
            return primes.stream().anyMatch(prime -> prime.progress().state() == Prime.State.RUNNING);
        }

        /**
         * Whether every prime's indexing is complete, though one may still be warming: a statement then finds the index
         * ready, and its start drops the warming.
         */
        boolean indexComplete() {
            return primes.stream().allMatch(Prime::indexed);
        }

        /** {@code loading}, {@code indexing (n/m)}, {@code ready}, or the error. */
        String status() {
            if (error != null) {
                return "error: " + error;
            }
            if (isLoading()) {
                return "loading";
            }
            if (!indexed()) {
                int[] progress = progress();
                return "indexing (" + progress[0] + "/" + (counted() ? String.valueOf(progress[1]) : "?") + ")";
            }
            for (Prime prime : primes) {
                if (prime.progress().state() == Prime.State.FAILED) {
                    return "ready (index failed: " + prime.failure().map(Throwable::toString).orElse("?") + ")";
                }
            }
            if (indexError != null) {
                return "ready (" + indexError + ")";
            }
            return "ready";
        }

        /** Waits until the load has finished, either way. */
        void awaitLoad() {
            try {
                finished.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new UsageException("interrupted while waiting for the scan " + name + " to load");
            }
        }

        /**
         * Runs {@code body} on the loaded scan, holding it against a drop's close; the load is waited for. A scan that
         * failed to load, or was dropped, is a {@link UsageException} (exit 2), as a source that can't be read is.
         */
        @Override
        public <T> T use(Function<Scan, T> body) {
            awaitLoad();
            lock.readLock().lock();
            try {
                LoadedScan scan = loaded;
                if (error != null) {
                    throw new UsageException(error);
                }
                // Once dropped, no statement starts on it: one that did would register a new evaluator for it.
                if (scan == null || dropped) {
                    throw new UsageException("the scan " + name + " was dropped");
                }
                Gate gate = held;
                if (gate != null) {
                    gate.holding().countDown();
                    gate.await();
                }
                return body.apply(scan.scan());
            } finally {
                lock.readLock().unlock();
            }
        }

        /** Tests only: a statement holding the scan says so on {@code holding}, then waits for {@code release}. */
        volatile Gate held;
    }

    private final Optional<String> with;
    private final Optional<String> assume;
    private final boolean index;
    private final ExecutorService loader = Executors.newSingleThreadExecutor(daemon("bprobe scan loader"));
    /** The most scans that prime at once: further scans wait for a thread, in the order they loaded. */
    static final int PRIMING = 5;
    private final ExecutorService indexer = Executors.newFixedThreadPool(PRIMING, numbered("bprobe index"));
    private final ExecutorService dropper = Executors.newSingleThreadExecutor(daemon("bprobe drop"));
    /** The list, in order; the UI thread's alone. */
    private final List<Entry> entries = new ArrayList<>();
    private int active = -1;
    /** How many scans are priming now, on the pool's threads, and the most there have been at once. */
    final java.util.concurrent.atomic.AtomicInteger priming = new java.util.concurrent.atomic.AtomicInteger();
    final java.util.concurrent.atomic.AtomicInteger most = new java.util.concurrent.atomic.AtomicInteger();
    /** Tests only: when set, a scan's index thread waits on it before its primes, so the scan stays {@code indexing}. */
    volatile java.util.concurrent.CountDownLatch indexGate;

    TuiScans(Optional<String> with, Optional<String> assume, boolean index) {
        this.with = with;
        this.assume = assume;
        this.index = index;
    }

    List<Entry> entries() {
        return List.copyOf(entries);
    }

    Optional<Entry> active() {
        return active < 0 ? Optional.empty() : Optional.of(entries.get(active));
    }

    int activeIndex() {
        return active;
    }

    void activate(int index) {
        if (index >= 0 && index < entries.size()) {
            active = index;
        }
    }

    /** The next scan becomes active, round the list. */
    void next() {
        if (!entries.isEmpty()) {
            active = (active + 1) % entries.size();
        }
    }

    Optional<Entry> named(String name) {
        return entries.stream().filter(entry -> entry.name().equals(name)).findFirst();
    }

    /** Adds and starts loading {@code source}; the first scan becomes active. */
    Entry add(Source source, String argument) {
        Entry entry = new Entry(source.name(), source.path(), argument);
        entry.files = List.copyOf(source.files());
        append(entry);
        loader.execute(() -> load(entry, source));
        return entry;
    }

    /** Lists a source that can't be read, with its error. */
    Entry addFailed(String name, Path path, String argument, String error) {
        Entry entry = Entry.failed(name, path, argument, error);
        append(entry);
        return entry;
    }

    private void append(Entry entry) {
        entries.add(entry);
        if (active < 0) {
            active = 0;
        }
    }

    private void load(Entry entry, Source source) {
        LoadedScan scan;
        try {
            if (entry.dropped) {
                entry.finished.countDown();
                return;
            }
            scan = source.load();
            Queries.warmUp();
        } catch (UsageException e) {
            entry.error = e.getMessage();
            entry.finished.countDown();
            return;
        } catch (RuntimeException | Error e) {
            entry.error = "internal error: " + e;
            entry.finished.countDown();
            return;
        }
        List<Prime> primes = new ArrayList<>();
        if (index) {
            primes.add(Queries.prime(scan.scan()));
            if (with.isPresent() || assume.isPresent()) {
                try {
                    primes.add(Queries.prime(scan.scan(), with.orElse(""), assume.orElse("")));
                } catch (RuntimeException e) {
                    // The statements will report what's wrong with the flags; the default index still primes.
                    entry.indexError = "no index for --with/--assume: " + firstLine(e.getMessage());
                }
            }
        }
        entry.primes = List.copyOf(primes);
        entry.loaded = scan;
        entry.finished.countDown();
        // Dropped while it loaded: the drop, waiting for the load, releases it, which cancels these primes. One task per
        // scan, its primes in turn: a scan never primes on two threads at once (they share the evaluator's lock anyway).
        if (!primes.isEmpty()) {
            indexer.execute(() -> {
                most.accumulateAndGet(priming.incrementAndGet(), Math::max);
                try {
                    java.util.concurrent.CountDownLatch gate = indexGate;
                    if (gate != null) {
                        try {
                            gate.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    for (Prime prime : primes) {
                        prime.run();
                    }
                } finally {
                    priming.decrementAndGet();
                }
            });
        }
    }

    private static String firstLine(String message) {
        return message == null ? "" : message.lines().findFirst().orElse("");
    }

    /** Takes {@code entry} off the list now, and frees it in the background; the active scan moves to its neighbour. */
    void drop(Entry entry) {
        int at = entries.indexOf(entry);
        if (at < 0) {
            return;
        }
        entries.remove(at);
        if (entries.isEmpty()) {
            active = -1;
        } else if (at < active || active >= entries.size()) {
            active = Math.max(0, active - 1);
        }
        entry.dropped = true;
        dropper.execute(() -> free(entry));
    }

    private static void free(Entry entry) {
        entry.awaitLoad();
        // The primes stop now, not after a statement still holding the scan.
        entry.primes.forEach(Prime::cancel);
        // Wait for a statement holding the scan; after this none can start on it (it is dropped).
        entry.lock.writeLock().lock();
        try {
            LoadedScan scan = entry.loaded;
            if (scan != null) {
                // Cancels the primes and forgets the evaluator: nothing uses the scan any more, so nothing registers it again.
                Queries.release(scan.scan());
                entry.loaded = null;
                entry.primes = List.of();
                scan.close();
            }
            entry.released = true;
        } finally {
            entry.lock.writeLock().unlock();
        }
    }

    /** Tests only: see {@link Entry#held}. */
    record Gate(CountDownLatch holding, CountDownLatch release) {
        void await() {
            try {
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** Stops the background threads (they are daemons; a running load or prime ends with the process). */
    void close() {
        loader.shutdownNow();
        indexer.shutdownNow();
        dropper.shutdown();
        try {
            dropper.awaitTermination(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Daemon threads named {@code <name> 1}, {@code <name> 2}, ... */
    static java.util.concurrent.ThreadFactory numbered(String name) {
        java.util.concurrent.atomic.AtomicInteger count = new java.util.concurrent.atomic.AtomicInteger();
        return runnable -> daemon(name + " " + count.incrementAndGet()).newThread(runnable);
    }

    static java.util.concurrent.ThreadFactory daemon(String name) {
        // Threads of the engine's: they evaluate statements and primes, whose nesting bounds need a known stack.
        return runnable -> EngineThreads.daemon(name, runnable);
    }
}
