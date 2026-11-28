package dev.crain.bjteprobe.cli;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import com.googlecode.lanterna.terminal.virtual.DefaultVirtualTerminal;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/**
 * Drives a {@link Tui} headless, on Lanterna's {@link DefaultVirtualTerminal}: keys in, the screen's text and the
 * TUI's {@link Tui.Snapshot} out. Started through {@link Arguments#parse} and {@link Tui.Config#of}, as {@code Main}
 * starts it, with the terminal check left out.
 */
final class TuiDriver implements AutoCloseable {
    static final Duration WAIT = Duration.ofMinutes(3);

    final DefaultVirtualTerminal terminal;
    final Tui tui;
    private final Thread thread;
    private volatile Throwable failure;
    private long sent;

    private TuiDriver(Tui tui, DefaultVirtualTerminal terminal) {
        this.tui = tui;
        this.terminal = terminal;
        this.thread = new Thread(() -> {
            try {
                tui.run();
            } catch (Throwable e) {
                failure = e;
            }
        }, "tui under test");
        thread.setDaemon(true);
    }

    /** {@code bprobe --tui args...} in {@code cwd}, on a 100x30 virtual terminal. */
    static TuiDriver start(Path cwd, String... args) {
        return start(new TerminalSize(100, 30), cwd, args);
    }

    static TuiDriver start(TerminalSize size, Path cwd, String... args) {
        return start(size, tui -> { }, cwd, args);
    }

    /** As {@link #start(TerminalSize, Path, String...)}, with {@code before} applied to the TUI before it loads its scans. */
    static TuiDriver start(TerminalSize size, java.util.function.Consumer<Tui> before, Path cwd, String... args) {
        List<String> all = new ArrayList<>(List.of("--tui"));
        all.addAll(List.of(args));
        Tui.Config config = Tui.Config.of(Arguments.parse(all.toArray(String[]::new)), cwd);
        DefaultVirtualTerminal terminal = new DefaultVirtualTerminal(size);
        TuiDriver driver = new TuiDriver(new Tui(config, terminal), terminal);
        before.accept(driver.tui);
        driver.thread.start();
        return driver;
    }

    TuiDriver key(KeyStroke key) {
        terminal.addInput(key);
        sent++;
        return this;
    }

    TuiDriver key(KeyType type) {
        return key(new KeyStroke(type));
    }

    TuiDriver ctrl(char c) {
        return key(new KeyStroke(c, true, false));
    }

    TuiDriver shift(KeyType type) {
        return key(new KeyStroke(type, false, false, true));
    }

    TuiDriver alt(KeyType type) {
        return key(new KeyStroke(type, false, true));
    }

    TuiDriver alt(char c) {
        return key(new KeyStroke(c, false, true));
    }

    TuiDriver shiftCtrl(KeyType type) {
        return key(new KeyStroke(type, true, false, true));
    }

    /**
     * {@code text} as a terminal sends a bracketed paste: the start marker, its keys as Lanterna decodes them, the end
     * marker.
     */
    TuiDriver paste(String text) {
        key(new TuiInput.PasteStart());
        for (char c : text.toCharArray()) {
            key(c == '\n' ? new KeyStroke(KeyType.Enter) : c == '\t' ? new KeyStroke(KeyType.Tab)
                    : new KeyStroke(c, false, false));
        }
        return key(new TuiInput.PasteEnd());
    }

    TuiDriver type(String text) {
        for (char c : text.toCharArray()) {
            key(c == '\n' ? new KeyStroke(KeyType.Enter) : new KeyStroke(c, false, false));
        }
        return this;
    }

    TuiDriver times(int n, KeyType type) {
        for (int i = 0; i < n; i++) {
            key(type);
        }
        return this;
    }

    /** Waits until every key sent has been handled and drawn, and {@code condition} holds. */
    Tui.Snapshot await(String what, Predicate<Tui.Snapshot> condition) {
        long deadline = System.nanoTime() + WAIT.toNanos();
        Tui.Snapshot last = tui.snapshot();
        while (System.nanoTime() < deadline) {
            if (failure != null) {
                throw new AssertionError("the TUI failed", failure);
            }
            last = tui.snapshot();
            if (last.keys() >= sent && condition.test(last)) {
                // One more frame, so the screen shows the state the snapshot describes.
                long frames = last.frames();
                while (tui.snapshot().frames() == frames && System.nanoTime() < deadline && !tui.snapshot().quit()) {
                    pause();
                }
                return tui.snapshot();
            }
            pause();
        }
        throw new AssertionError("timed out waiting for " + what + "; last snapshot: " + last + "\n" + screen());
    }

    /** Waits for every key to be handled. */
    Tui.Snapshot settle() {
        return await("the keys to be handled", snapshot -> true);
    }

    /** Waits for the run with this many requests made so far to finish: the outcome of request {@code id}. */
    TuiRunner.Outcome awaitOutcome(long id) {
        return await("run " + id, snapshot -> snapshot.outcome().isPresent() && snapshot.outcome().get().request().id() == id && !snapshot.busy())
                .outcome().orElseThrow();
    }

    /** Waits until every scan says {@code ready}. */
    Tui.Snapshot awaitReady() {
        return await("every scan ready", snapshot -> !snapshot.scanStatuses().isEmpty()
                && snapshot.scanStatuses().stream().allMatch(status -> status.endsWith(": ready")));
    }

    /** Waits until every scan is ready, or failed to load. */
    Tui.Snapshot awaitReadyOrFailed() {
        return await("every scan ready or failed", snapshot -> snapshot.scanStatuses().stream()
                .allMatch(status -> status.endsWith(": ready") || status.contains(": error: ")));
    }

    /** The screen, a line of text per row, trailing spaces dropped. */
    String screen() {
        TerminalSize size = terminal.getTerminalSize();
        StringBuilder text = new StringBuilder();
        for (int row = 0; row < size.getRows(); row++) {
            StringBuilder line = new StringBuilder();
            for (int column = 0; column < size.getColumns(); column++) {
                var character = terminal.getCharacter(column, row);
                line.append(character == null ? " " : character.getCharacterString());
            }
            text.append(line.toString().stripTrailing()).append('\n');
        }
        return text.toString();
    }

    private static void pause() {
        try {
            Thread.sleep(5);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
    }

    boolean finished() {
        return !thread.isAlive();
    }

    void join() {
        try {
            thread.join(WAIT.toMillis());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (failure != null) {
            throw new AssertionError("the TUI failed", failure);
        }
    }

    @Override
    public void close() {
        if (thread.isAlive()) {
            // Quit, without saving: end of input stops it whatever the buffer holds.
            terminal.addInput(new KeyStroke(KeyType.EOF));
            join();
        }
    }
}
