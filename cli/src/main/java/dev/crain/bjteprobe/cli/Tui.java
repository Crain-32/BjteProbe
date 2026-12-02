package dev.crain.bjteprobe.cli;

import com.googlecode.lanterna.SGR;
import com.googlecode.lanterna.TerminalPosition;
import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.TerminalTextUtils;
import com.googlecode.lanterna.graphics.TextGraphics;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import com.googlecode.lanterna.screen.Screen;
import com.googlecode.lanterna.screen.TerminalScreen;
import com.googlecode.lanterna.terminal.Terminal;
import com.googlecode.lanterna.terminal.ansi.UnixLikeTerminal;
import com.googlecode.lanterna.terminal.ansi.UnixTerminal;
import dev.crain.bjteprobe.core.Rendering;
import dev.crain.bjteprobe.query.syntax.SourceText;
import dev.crain.bjteprobe.query.text.Parsed;
import dev.crain.bjteprobe.query.text.Parser;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

/**
 * {@code bprobe --tui}: the full-screen front end (docs/cli.md), on Lanterna 3. An editor holding a
 * {@code .query} file, a results pane that shows what the one-shot command prints for the buffer and scan, and a side
 * list of the scans (each {@code loading}, {@code indexing (n/m)} or {@code ready}) and of the buffer's defs. Statements
 * run on a thread of their own ({@link TuiRunner}); scans load and index on theirs ({@link TuiScans}); this thread
 * reads keys and draws.
 *
 * <p>The editor behaves as a text field: Shift with a move selects, Ctrl-A selects all, Ctrl-C / Ctrl-X / Ctrl-V copy,
 * cut and paste ({@link TuiClipboard}), Ctrl-Z / Ctrl-Y undo and redo, Alt-Backspace or Ctrl-W delete a word, and a
 * bracketed paste lands as text ({@link TuiInput}). The other keys, each with a fallback for a terminal that doesn't
 * send it, are in {@link #HELP} and docs/cli.md; none clashes with those edit keys.
 *
 * <p>Every run request queues, and runs in order ({@link TuiRunner}); Esc / Ctrl-B cancels the running one, whose
 * results then say {@code cancelled after N s}, and the queue carries on. The results show as a table per statement
 * ({@link TuiTable}) or as the raw output; the names browser lists what the installed domains export
 * ({@link TuiNames}).
 */
public final class Tui {
    /** The panes, in Tab order. */
    enum Pane { EDITOR, RESULTS, SCANS, DEFS }

    /** What the keys do. */
    enum Action {
        RUN, RUN_CURSOR, RUN_ALL, CANCEL, SAVE, OPEN, NEXT_SCAN, FORMAT, NEXT_PANE, PREVIOUS_PANE, QUIT, END_OF_INPUT,
        ADD_SCAN, DROP_SCAN, HELP, COPY, CUT, PASTE, SELECT_ALL, UNDO, REDO, VIEW, NAMES, PEEK, COMPLETE
    }

    /** How the results pane shows a run: a table per statement, or the output as the one-shot command prints it. */
    enum View { TABLE, RAW }

    static final String HELP = """
            bprobe --tui: keys (a fallback after the slash)

              F5 / Ctrl-R        run the buffer      Shift+move         select
              Ctrl-E             run the statement   Ctrl-A             select all
              Shift-F5 / Ctrl-G  run on every scan   Ctrl-C / Ctrl-X    copy / cut
              Esc / Ctrl-B       cancel the run      Ctrl-V             paste a copy
              F2 / Ctrl-N        switch the scan     Ctrl-Z / Ctrl-Y    undo / redo
              F3 / Ctrl-T        text or jsonl       Alt-Bksp / Ctrl-W  delete a word
              F4                 table or raw view   Ctrl-U             delete to start
              F6 / Ctrl-F        browse the names    Alt+arrows         move by word
              Ctrl-Space         complete x.         Ctrl-O             show def or name
              Ctrl-S             save                Tab / Shift-Tab    move between panes
              Ctrl-P             open a .query file  Ctrl-L             add a scan
              F1 / Ctrl-K        these keys          F8                 drop the scan
              Ctrl-Q / F10       quit (twice when there are unsaved changes)

            Results: arrows, PgUp/PgDn, Home/End move; [ ] the statement; Enter the
            whole cell; c copies it, r the row, t the table; v raw or table.
            Scans: Enter makes one active, Delete drops it. Defs: Enter shows one.
            The terminal's own paste lands as text. Runs queue. Press any key.
            """;

    /** The command line, checked: what the TUI starts with. */
    record Config(Path cwd, List<Path> paths, Optional<String> with, Optional<String> assume, boolean index, Arguments.Format format,
            List<String> sources, Optional<String> queryFile, Optional<Rendering.Verbosity> verbosity) {
        /** Checks the flags as the one-shot command does; a mistake is a {@link UsageException} (exit 2). */
        static Config of(Arguments arguments, Path cwd) {
            if (arguments.outputFile().isPresent()) {
                throw new UsageException("--output-file is not used with --tui: the results show in the TUI");
            }
            List<Path> paths = new ArrayList<>();
            for (String path : arguments.paths()) {
                Path dir = Main.resolve(cwd, path, "--path");
                if (!Files.isDirectory(dir)) {
                    throw new UsageException("--path: no such directory: " + path);
                }
                paths.add(dir);
            }
            // The flags' mistakes now, not at the first run.
            QueryDocument.of(new SourceText("<flags>", ""), arguments.with(), arguments.assume());
            Set<String> names = new HashSet<>();
            for (String source : arguments.sources()) {
                String name = nameOf(source, cwd);
                if (!names.add(name)) {
                    throw new UsageException("--sources: two paths would both be the scan '" + name + "'; each scan is named by its file's stem, so rename one");
                }
            }
            return new Config(cwd, List.copyOf(paths), arguments.with(), arguments.assume(), !arguments.noIndex(), arguments.format(),
                    arguments.sources(), arguments.queryFile(), arguments.verbosity());
        }
    }

    /** The scan a source names: {@link Source#name()}, or for one that can't be read, its file's stem. */
    static String nameOf(String argument, Path cwd) {
        try {
            return Source.of(argument, cwd).name();
        } catch (UsageException e) {
            try {
                Path path = cwd.resolve(argument).normalize();
                Path fileName = path.getFileName();
                return fileName == null ? path.toString() : Source.stem(fileName.toString());
            } catch (RuntimeException notAPath) {
                return argument;
            }
        }
    }

    /** {@code bprobe --tui ...}: needs a terminal on standard input and output; returns the exit status when it quits. */
    static int main(Arguments arguments, Main.Environment environment) {
        Config config = Config.of(arguments, environment.workingDirectory());
        if (!environment.stdinIsTerminal() || !environment.stdoutIsTerminal()) {
            throw new UsageException("--tui needs a terminal: standard input and standard output must both be one");
        }
        Terminal terminal;
        try {
            terminal = terminal();
        } catch (IOException | RuntimeException e) {
            throw new UsageException("--tui: cannot use the terminal: " + Main.reason(e));
        }
        Tui tui = new Tui(config, terminal);
        tui.run();
        return Main.OK;
    }

    /**
     * The process's terminal, in raw mode, with Ctrl-C a key, with flow control off ({@code stty -ixon}) so that
     * Ctrl-S and Ctrl-Q reach the TUI, with the extended input keys off ({@code stty -iexten}) so that Ctrl-V and, on
     * macOS, Ctrl-O reach it too rather than being taken by the terminal driver (literal next, discard), and with the
     * signal keys off ({@code stty -isig}) so that Ctrl-Z (undo) doesn't suspend it, nor, on macOS, Ctrl-Y (redo) as
     * the delayed suspend; Lanterna restores the terminal's settings on exit.
     */
    private static Terminal terminal() throws IOException {
        return new ProcessTerminal();
    }

    /** The process's terminal (see {@link #terminal()}), which takes escape sequences of the TUI's own. */
    static final class ProcessTerminal extends UnixTerminal {
        ProcessTerminal() throws IOException {
            super(System.in, System.out, StandardCharsets.UTF_8, UnixLikeTerminal.CtrlCBehaviour.TRAP);
            getInputDecoder().addProfile(TuiInput::patterns);
        }

        @Override
        protected void canonicalMode(boolean enabled) throws IOException {
            super.canonicalMode(enabled);
            if (!enabled) {
                runSTTYCommand("-ixon", "-iexten", "-isig");
            }
        }

        /** Writes {@code sequence} as it is: bracketed paste on or off, an OSC 52 copy. */
        void control(String sequence) {
            try {
                writeToTerminal(sequence.getBytes(StandardCharsets.UTF_8));
                flush();
            } catch (IOException e) {
                // the terminal is gone; the status line says what was attempted
            }
        }
    }

    /** A question on the status line: a path, or yes or no. */
    private final class Prompt {
        final String label;
        final StringBuilder text = new StringBuilder();
        int cursor;
        final boolean yesNo;
        final Consumer<String> answer;

        Prompt(String label, boolean yesNo, Consumer<String> answer) {
            this.label = label;
            this.yesNo = yesNo;
            this.answer = answer;
        }

        void key(KeyStroke key) {
            KeyType type = key.getKeyType();
            if (type == KeyType.Character && key.isCtrlDown() && !key.isAltDown() && lower(key) == 'b') {
                // Ctrl-B cancels the running statement while a question is open (Esc cancels the question); the
                // question stays.
                perform(Action.CANCEL);
                return;
            }
            if (type == KeyType.Escape || (type == KeyType.Character && key.isCtrlDown() && "cq".indexOf(lower(key)) >= 0) || type == KeyType.EOF) {
                prompt = null;
                message("cancelled");
                if (type == KeyType.EOF) {
                    quit = true;
                }
                return;
            }
            if (yesNo) {
                // y or n (or Esc) answers; any other key is ignored, so a key typed ahead isn't taken for an answer.
                char c = type == KeyType.Character && !key.isCtrlDown() && !key.isAltDown() ? Character.toLowerCase(key.getCharacter()) : 0;
                if (c == 'y') {
                    prompt = null;
                    answer.accept("y");
                } else if (c == 'n') {
                    prompt = null;
                    message("cancelled");
                }
                return;
            }
            switch (type) {
                case Enter -> {
                    prompt = null;
                    String value = text.toString().strip();
                    if (value.isEmpty()) {
                        message("cancelled");
                    } else {
                        answer.accept(value);
                    }
                }
                case Backspace -> {
                    if (cursor > 0) {
                        text.deleteCharAt(--cursor);
                    }
                }
                case Delete -> {
                    if (cursor < text.length()) {
                        text.deleteCharAt(cursor);
                    }
                }
                case ArrowLeft -> cursor = Math.max(0, cursor - 1);
                case ArrowRight -> cursor = Math.min(text.length(), cursor + 1);
                case Home -> cursor = 0;
                case End -> cursor = text.length();
                case Character -> {
                    if (!key.isCtrlDown() && !key.isAltDown() && key.getCharacter() >= ' ') {
                        text.insert(cursor++, key.getCharacter());
                    } else if (key.isCtrlDown() && lower(key) == 'u') {
                        text.setLength(0);
                        cursor = 0;
                    } else if (key.isCtrlDown() && lower(key) == 'v') {
                        paste(clipboard.copied());
                    }
                }
                default -> {
                }
            }
        }

        /** A paste into the answer: its first line, without control characters. */
        void paste(String pasted) {
            String line = pasted.lines().findFirst().orElse("").replaceAll("\\p{Cntrl}", "");
            text.insert(cursor, line);
            cursor += line.length();
        }
    }

    /** What the screen shows, published after each frame: for tests, and for reading the state off the UI thread. */
    record Snapshot(String buffer, Optional<String> file, boolean modified, int row, int column, Pane focus, Arguments.Format format,
            List<TuiScans.Entry> scans, List<String> scanStatuses, Optional<String> active, List<String> results, String resultsHeader,
            Optional<TuiRunner.Outcome> outcome, boolean busy, String message, Optional<String> prompt, List<TuiDefs.Def> defs, long keys,
            long frames, boolean helpShown, boolean quit, String selected,
            View view, int set, int tableRow, int tableColumn,
            Optional<String> overlay, List<String> overlayLines,
            List<String> completions) {
    }

    private final Config config;
    private final Screen screen;
    private final TuiScans scans;
    private final TuiRunner runner;
    private final TuiBuffer buffer = new TuiBuffer();
    private final ConcurrentLinkedQueue<Runnable> events = new ConcurrentLinkedQueue<>();
    /** The buffer's file, and its name as given (the name problems are reported against, as {@code --query-file}'s). */
    private Path file;
    private String fileName;
    /** Whether the file began with a byte order mark: the run drops it, as the one-shot command does, and a save keeps it. */
    private boolean bom;
    private Arguments.Format format;
    private Pane focus = Pane.EDITOR;
    private int editorTop;
    private int editorLeft;
    private int resultsTop;
    private int resultsLeft;
    private int scanSelected;
    private int defSelected;
    private int defsTop;
    private TuiRunner.Outcome outcome;
    private List<String> results = List.of();
    /** The widest result line's cells, counted once per outcome. */
    private int resultsWidth;
    /** The buffer's text as last published, and its version. */
    private String publishedText = "";
    private long publishedVersion = -1;
    private String message = "";
    private Prompt prompt;
    private boolean quitArmed;
    private boolean help;
    private volatile boolean quit;
    private List<TuiDefs.Def> defs = List.of();
    private int syntaxErrors;
    private long defsVersion = -1;
    private long lastEdit;
    private long requests;
    private long keys;
    private long frames;
    private volatile Snapshot snapshot;
    /**
     * Escape sequences for the terminal itself (bracketed paste, OSC 52); a virtual terminal's are kept in {@link
     * #controlSent}.
     */
    private final Consumer<String> control;
    /** Tests only: what was sent to a terminal that isn't the process's. */
    final List<String> controlSent = new java.util.concurrent.CopyOnWriteArrayList<>();
    private TuiClipboard clipboard;
    private final TuiTable table = new TuiTable();
    private View view = View.TABLE;
    /** What the installed domains export, built off the UI thread at start; null until it is. */
    private volatile TuiNames names;
    /** The text of a bracketed paste under way; null when none is. */
    private StringBuilder pasting;
    /** A text shown over the panes (a def, a cell), or the names browser; at most one is open. */
    private TextView textView;
    private Browser browser;
    /** The completion offered at the cursor, when one is open. */
    private Completion completion;
    /** The layout of the last frame. */
    private int editorRows = 1;
    private int resultsRows = 1;
    private int rightWidth = 1;
    private int sideRows = 1;
    private int overlayRows = 1;

    /** A TUI on {@code terminal}. {@link #run} loads the scans and shows it until it quits. */
    Tui(Config config, Terminal terminal) {
        this.config = config;
        this.format = config.format();
        this.control = terminal instanceof ProcessTerminal process ? process::control : controlSent::add;
        this.clipboard = TuiClipboard.system(control);
        try {
            this.screen = new TerminalScreen(terminal);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        this.scans = new TuiScans(config.with(), config.assume(), config.index());
        this.runner = new TuiRunner(config.with(), config.assume(), config.verbosity(), done -> events.add(() -> finished(done)));
        if (config.queryFile().isPresent()) {
            String name = config.queryFile().get();
            Path path = Main.resolve(config.cwd(), name, "--query-file");
            if (Files.isDirectory(path)) {
                throw new UsageException("--query-file: " + name + " is a directory");
            }
            file = path;
            fileName = name;
            try {
                byte[] bytes = Files.readAllBytes(path);
                buffer.load(Main.decode(bytes, name));
                bom = startsWithBom(bytes);
            } catch (NoSuchFileException e) {
                message = "new file " + name + ": Ctrl-S writes it";
            } catch (IOException e) {
                throw new UsageException("--query-file: cannot read " + name + ": " + Main.reason(e));
            }
        }
        publish();
    }

    /** Tests only: copies go to {@code to} rather than the system's clipboard. */
    void clipboard(TuiClipboard to) {
        clipboard = to;
    }

    /** Tests only: the names, built now. */
    TuiNames names() {
        if (names == null) {
            names = new TuiNames(dev.crain.bjteprobe.query.schema.Schema.installed());
        }
        return names;
    }

    /** Loads the {@code --sources} scans, and shows the TUI until it quits; then frees the terminal. */
    void run() {
        Thread warm = new Thread(() -> {
            try {
                names();
            } catch (RuntimeException | LinkageError e) {
                events.add(() -> message("cannot list the installed names: " + e));
            }
        }, "bprobe names");
        warm.setDaemon(true);
        warm.start();
        String opened = message;
        for (String argument : config.sources()) {
            add(argument);
        }
        message = opened;
        try {
            screen.startScreen();
            control.accept(TuiInput.PASTE_ON);
            screen.setCursorPosition(null);
            draw(true);
            long lastDraw = System.nanoTime();
            while (!quit) {
                boolean changed = false;
                Runnable event;
                while ((event = events.poll()) != null) {
                    event.run();
                    changed = true;
                }
                KeyStroke key;
                while (!quit && (key = screen.pollInput()) != null) {
                    handle(key);
                    keys++;
                    changed = true;
                }
                boolean resized = screen.doResizeIfNecessary() != null;
                refreshDefs();
                long now = System.nanoTime();
                if (changed || resized || now - lastDraw > 150_000_000L) {
                    draw(resized);
                    lastDraw = now;
                } else {
                    Thread.sleep(10);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            quit = true;
            runner.close();
            scans.close();
            try {
                control.accept(TuiInput.PASTE_OFF);
                screen.stopScreen();
            } catch (IOException e) {
                // the terminal is gone
            }
            publish();
        }
    }

    Snapshot snapshot() {
        return snapshot;
    }

    /** Tests only: the scans' and the statements' gates ({@link TuiScans#indexGate}, {@link TuiRunner#useGate}). */
    TuiScans scans() {
        return scans;
    }

    TuiRunner runner() {
        return runner;
    }

    // ---- keys ----

    static Optional<Action> action(KeyStroke key) {
        if (key instanceof TuiInput.PasteStart || key instanceof TuiInput.PasteEnd) {
            return Optional.empty();
        }
        KeyType type = key.getKeyType();
        return Optional.ofNullable(switch (type) {
            case F5 -> key.isShiftDown() ? Action.RUN_ALL : Action.RUN;
            case F17 -> Action.RUN_ALL;
            case F2 -> Action.NEXT_SCAN;
            case F3 -> Action.FORMAT;
            case F4 -> Action.VIEW;
            case F6 -> Action.NAMES;
            case F8 -> Action.DROP_SCAN;
            case F10 -> Action.QUIT;
            case F1 -> Action.HELP;
            case Tab -> Action.NEXT_PANE;
            case ReverseTab -> Action.PREVIOUS_PANE;
            case EOF -> Action.END_OF_INPUT;
            case Escape -> Action.CANCEL;
            case Character -> key.isCtrlDown() && !key.isAltDown() ? switch (lower(key)) {
                case 'r' -> Action.RUN;
                case 'e' -> Action.RUN_CURSOR;
                case 'g' -> Action.RUN_ALL;
                case 's' -> Action.SAVE;
                case 'p' -> Action.OPEN;
                case 'o' -> Action.PEEK;
                case 'n' -> Action.NEXT_SCAN;
                case 't' -> Action.FORMAT;
                case 'q' -> Action.QUIT;
                case 'l' -> Action.ADD_SCAN;
                case 'k' -> Action.HELP;
                case 'b' -> Action.CANCEL;
                case 'c' -> Action.COPY;
                case 'x' -> Action.CUT;
                case 'v' -> Action.PASTE;
                case 'a' -> Action.SELECT_ALL;
                case 'z' -> Action.UNDO;
                case 'y' -> Action.REDO;
                case 'f' -> Action.NAMES;
                case ' ' -> Action.COMPLETE;
                default -> null;
            } : null;
            default -> null;
        });
    }

    private static char lower(KeyStroke key) {
        Character c = key.getCharacter();
        return c == null ? 0 : Character.toLowerCase(c);
    }

    /**
     * The keys {@code key} stands for. A terminal sends Esc as a lone ESC byte, and Lanterna reads ESC followed at once by
      * another key's bytes as that key with Alt. The TUI binds Alt only to the word keys (Alt with Left, Right,
      * Backspace
     * or Delete, and Alt-b, Alt-f, Alt-d, which macOS terminals send for Option with an arrow or Delete), so any other
     * Alt key is Esc, then the key without Alt: Esc then F5 cancels the running statement, then runs the buffer, rather
     * than being taken for Alt-F5.
     */
    static List<KeyStroke> keys(KeyStroke key) {
        if (!key.isAltDown() || key.getKeyType() == KeyType.Escape || wordKey(key)) {
            return List.of(key);
        }
        KeyStroke plain = key.getKeyType() == KeyType.Character
                ? new KeyStroke(key.getCharacter(), key.isCtrlDown(), false, key.isShiftDown())
                : new KeyStroke(key.getKeyType(), key.isCtrlDown(), false, key.isShiftDown());
        return List.of(new KeyStroke(KeyType.Escape), plain);
    }

    /**
     * Alt with a word key: Left, Right, Backspace, Delete, or b, f, d (emacs's word keys, as macOS terminals send
     * them).
     */
    static boolean wordKey(KeyStroke key) {
        return switch (key.getKeyType()) {
            case ArrowLeft, ArrowRight, Backspace, Delete -> true;
            case Character -> !key.isCtrlDown() && "bfdBFD".indexOf(key.getCharacter()) >= 0;
            default -> false;
        };
    }

    private void handle(KeyStroke key) {
        if (key instanceof TuiInput.PasteStart) {
            pasting = new StringBuilder();
            return;
        }
        if (pasting != null) {
            if (key instanceof TuiInput.PasteEnd || key.getKeyType() == KeyType.EOF) {
                String text = pasting.toString();
                pasting = null;
                pasted(text);
                if (key.getKeyType() == KeyType.EOF) {
                    handleOne(key);
                }
            } else {
                pasting.append(TuiInput.pasted(key));
            }
            return;
        }
        if (key instanceof TuiInput.PasteEnd) {
            return;
        }
        for (KeyStroke one : keys(key)) {
            handleOne(one);
        }
    }

    /** A bracketed paste: text for the question, the names browser's filter, or the editor (which it focuses). */
    private void pasted(String text) {
        if (help) {
            help = false;
        }
        if (prompt != null) {
            prompt.paste(text);
        } else if (browser != null) {
            browser.filter(browser.filter + text.lines().findFirst().orElse("").strip());
        } else {
            textView = null;
            completion = null;
            focus = Pane.EDITOR;
            buffer.insert(text);
            edited();
            message("pasted " + TuiClipboard.describe(text));
        }
    }

    private void handleOne(KeyStroke key) {
        if (help) {
            help = false;
            if (key.getKeyType() != KeyType.EOF) {
                return;
            }
        }
        if (prompt != null) {
            prompt.key(key);
            return;
        }
        if (key.getKeyType() == KeyType.EOF) {
            quit = true;
            return;
        }
        if (textView != null) {
            textView.key(key);
            return;
        }
        if (browser != null) {
            browser.key(key);
            return;
        }
        if (completion != null && focus == Pane.EDITOR && completion.key(key)) {
            return;
        }
        Optional<Action> action = action(key);
        if (action.isEmpty() || action.get() != Action.QUIT) {
            quitArmed = false;
        }
        if (action.isPresent()) {
            perform(action.get());
            return;
        }
        if (key.getKeyType() == KeyType.Character && key.isCtrlDown() && !key.isAltDown() && lower(key) == 'd') {
            message("Ctrl-D no longer drops a scan: F8 drops the active one, Delete the one selected in the scans "
                    + "pane");
            return;
        }
        switch (focus) {
            case EDITOR -> editorKey(key);
            case RESULTS -> resultsKey(key);
            case SCANS -> scansKey(key);
            case DEFS -> defsKey(key);
        }
    }

    private void perform(Action action) {
        switch (action) {
            case RUN -> run(TuiRunner.Kind.BUFFER);
            case RUN_CURSOR -> run(TuiRunner.Kind.CURSOR);
            case RUN_ALL -> run(TuiRunner.Kind.ALL);
            case CANCEL -> runner.cancel().ifPresentOrElse(
                    request -> message(request.kind().key + ": cancelling" + (runner.queued().isEmpty() ? "" : "; " + queuedText(runner.queued().size()) + " then")),
                    () -> message("nothing is running to cancel"));
            case SAVE -> save();
            case OPEN -> open();
            case NEXT_SCAN -> {
                scans.next();
                scans.active().ifPresentOrElse(scan -> message("active scan: " + scan.name()), () -> message("no scans: add one with Ctrl-L"));
            }
            case FORMAT -> {
                format = format == Arguments.Format.TEXT ? Arguments.Format.JSONL : Arguments.Format.TEXT;
                message("format: " + formatName(format) + " (the next run prints it"
                        + (view == View.TABLE ? "; F4 shows the raw output)" : ")"));
            }
            case VIEW -> {
                view = view == View.TABLE ? View.RAW : View.TABLE;
                message("results: " + (view == View.TABLE ? "a table per statement" : "the raw "
                        + (outcome == null ? formatName(format)
                        : formatName(outcome.request().format())) + " output, as the one-shot command prints it"));
            }
            case NEXT_PANE -> focus = Pane.values()[(focus.ordinal() + 1) % Pane.values().length];
            case PREVIOUS_PANE -> focus = Pane.values()[(focus.ordinal() + Pane.values().length - 1) % Pane.values().length];
            case QUIT -> {
                if (buffer.modified() && !quitArmed) {
                    quitArmed = true;
                    message("unsaved changes to " + displayName() + ": Ctrl-Q again quits without saving them, Ctrl-S saves");
                } else {
                    quit = true;
                }
            }
            case END_OF_INPUT -> quit = true;
            case ADD_SCAN -> prompt = new Prompt("add scan (a path, as --sources takes it): ", false, this::add);
            case DROP_SCAN -> scans.active().ifPresentOrElse(this::confirmDrop, () -> message("no scan to drop"));
            case HELP -> help = true;
            case COPY -> copy(false);
            case CUT -> copy(true);
            case PASTE -> {
                String copied = clipboard.copied();
                if (copied.isEmpty()) {
                    message("nothing copied in this session: the terminal's own paste (Cmd-V on macOS) pastes the "
                            + "system clipboard");
                } else {
                    focus = Pane.EDITOR;
                    buffer.insert(copied);
                    edited();
                    message("pasted " + TuiClipboard.describe(copied));
                }
            }
            case SELECT_ALL -> {
                focus = Pane.EDITOR;
                buffer.selectAll();
                message("selected all: Backspace deletes it, Ctrl-C copies it");
            }
            case UNDO -> {
                focus = Pane.EDITOR;
                message(buffer.undo() ? "undone" + (buffer.canUndo() ? "" : ": the buffer is as it was opened")
                        : "nothing to undo");
                edited();
            }
            case REDO -> {
                focus = Pane.EDITOR;
                message(buffer.redo() ? "redone" : "nothing to redo");
                edited();
            }
            case NAMES -> openBrowser("");
            case PEEK -> peek();
            case COMPLETE -> {
                focus = Pane.EDITOR;
                complete(true);
            }
        }
    }

    /** Ctrl-C (or Ctrl-X, which cuts): what the focused pane has selected, or a hint when nothing is. */
    private void copy(boolean cut) {
        switch (focus) {
            case EDITOR -> {
                if (!buffer.hasSelection()) {
                    message(cut ? "nothing selected to cut: Shift with an arrow selects (Esc or Ctrl-B cancels a run)"
                            : "nothing selected to copy: Shift with an arrow selects, Ctrl-A selects all (Ctrl-Q "
                            + "quits)");
                    return;
                }
                String selected = buffer.selected();
                String said = clipboard.copy(selected);
                if (cut) {
                    buffer.deleteSelection();
                    edited();
                    said = "cut" + said.substring("copied".length());
                }
                message(said);
            }
            case RESULTS -> {
                if (cut) {
                    message("the results can't be cut; Ctrl-C copies");
                    return;
                }
                Optional<String> text = view == View.TABLE && outcome != null ? table.cell() : results.isEmpty()
                        ? Optional.empty()
                        : Optional.of(String.join("\n", results) + "\n");
                text.ifPresentOrElse(value -> message(clipboard.copy(value)), () -> message("no results to copy"));
            }
            case DEFS -> selectedDef().flatMap(TuiDefs.Def::text)
                    .ifPresentOrElse(value -> message(clipboard.copy(value)),
                    () -> message("no def text to copy"));
            case SCANS -> message("nothing to copy in the scans pane");
        }
    }

    private void editorKey(KeyStroke key) {
        int page = Math.max(1, editorRows - 1);
        KeyType type = key.getKeyType();
        boolean word = key.isAltDown() || key.isCtrlDown();
        boolean move = switch (type) {
            case ArrowLeft, ArrowRight, ArrowUp, ArrowDown, PageUp, PageDown, Home, End -> true;
            case Character -> key.isAltDown() && !key.isCtrlDown() && "bfBF".indexOf(key.getCharacter()) >= 0;
            default -> false;
        };
        if (move) {
            if (key.isShiftDown() || (type == KeyType.Character && Character.isUpperCase(key.getCharacter()))) {
                buffer.mark();
            } else {
                buffer.unmark();
            }
        }
        switch (type) {
            case Character -> {
                char c = key.getCharacter();
                if (key.isCtrlDown() && !key.isAltDown()) {
                    switch (lower(key)) {
                        case 'w' -> {
                            buffer.deleteWordBack();
                            edited();
                        }
                        case 'u' -> {
                            buffer.deleteToLineStart();
                            edited();
                        }
                        default -> {
                        }
                    }
                } else if (key.isAltDown()) {
                    switch (Character.toLowerCase(c)) {
                        case 'b' -> buffer.wordLeft();
                        case 'f' -> buffer.wordRight();
                        case 'd' -> {
                            buffer.deleteWordForward();
                            edited();
                        }
                        default -> {
                        }
                    }
                } else if ((c >= ' ' || c == '\t') && c != 0x7f) {
                    buffer.insert(c);
                    edited();
                    if (c == '.') {
                        complete(false);
                    }
                }
            }
            case Enter -> {
                buffer.newline();
                edited();
            }
            case Backspace -> {
                if (key.isAltDown()) {
                    buffer.deleteWordBack();
                } else {
                    buffer.backspace();
                }
                edited();
            }
            case Delete -> {
                if (word) {
                    buffer.deleteWordForward();
                } else {
                    buffer.delete();
                }
                edited();
            }
            case ArrowLeft -> {
                if (word) {
                    buffer.wordLeft();
                } else {
                    buffer.left();
                }
            }
            case ArrowRight -> {
                if (word) {
                    buffer.wordRight();
                } else {
                    buffer.right();
                }
            }
            case ArrowUp -> buffer.up(1);
            case ArrowDown -> buffer.down(1);
            case PageUp -> buffer.up(page);
            case PageDown -> buffer.down(page);
            case Home -> {
                if (key.isCtrlDown()) {
                    buffer.top();
                } else {
                    buffer.home();
                }
            }
            case End -> {
                if (key.isCtrlDown()) {
                    buffer.bottom();
                } else {
                    buffer.end();
                }
            }
            default -> {
            }
        }
    }

    /** The buffer's text in {@code range}. */
    private String text(int[] range) {
        return buffer.text().substring(range[0], range[1]);
    }

    private void edited() {
        lastEdit = System.nanoTime();
    }

    private void resultsKey(KeyStroke key) {
        if (view == View.TABLE && outcome != null) {
            tableKey(key);
            return;
        }
        int page = Math.max(1, resultsRows - 1);
        switch (key.getKeyType()) {
            case ArrowUp -> resultsTop--;
            case ArrowDown -> resultsTop++;
            case PageUp -> resultsTop -= page;
            case PageDown -> resultsTop += page;
            case ArrowLeft -> resultsLeft -= 8;
            case ArrowRight -> resultsLeft += 8;
            case Home -> {
                resultsLeft = 0;
                if (key.isCtrlDown()) {
                    resultsTop = 0;
                }
            }
            case End -> {
                if (key.isCtrlDown()) {
                    resultsTop = results.size();
                } else {
                    resultsLeft = Math.max(0, resultsWidth - rightWidth);
                }
            }
            case Character -> {
                if (!key.isCtrlDown() && !key.isAltDown()) {
                    switch (lower(key)) {
                        case 'v' -> perform(Action.VIEW);
                        case 'c' -> copy(false);
                        default -> {
                        }
                    }
                }
            }
            default -> {
            }
        }
        clampResults();
    }

    /** The table view's keys: arrows move the cursor, [ and ] (or a digit) the statement, Enter shows the cell. */
    private void tableKey(KeyStroke key) {
        int page = Math.max(1, resultsRows - 4);
        switch (key.getKeyType()) {
            case ArrowUp -> table.moveRow(-1);
            case ArrowDown -> table.moveRow(1);
            case PageUp -> table.moveRow(-page);
            case PageDown -> table.moveRow(page);
            case ArrowLeft -> table.moveColumn(-1);
            case ArrowRight -> table.moveColumn(1);
            case Home -> {
                if (key.isCtrlDown()) {
                    table.firstRow();
                } else {
                    table.firstColumn();
                }
            }
            case End -> {
                if (key.isCtrlDown()) {
                    table.lastRow();
                } else {
                    table.lastColumn();
                }
            }
            case Enter -> table.cellView().ifPresentOrElse(lines
                    -> textView = new TextView("cell", lines, Optional.empty()),
                    () -> message("no cell here"));
            case Character -> {
                if (key.isCtrlDown() || key.isAltDown()) {
                    return;
                }
                char c = key.getCharacter();
                switch (c) {
                    case '[', 'p' -> table.nextSet(-1);
                    case ']', 'n' -> table.nextSet(1);
                    case 'v' -> perform(Action.VIEW);
                    case 'c' -> copy(false);
                    case 'r' -> table.rowText().ifPresentOrElse(text -> message(clipboard.copy(text)), ()
                            -> message("no row here"));
                    case 't' -> table.setText().ifPresentOrElse(text -> message(clipboard.copy(text)), ()
                            -> message("no table here"));
                    default -> {
                        if (c >= '1' && c <= '9') {
                            table.toSet(c - '1');
                        }
                    }
                }
            }
            default -> {
            }
        }
    }

    private void clampResults() {
        resultsTop = Math.max(0, Math.min(resultsTop, results.size() - resultsRows));
        resultsLeft = Math.max(0, Math.min(resultsLeft, Math.max(0, resultsWidth - rightWidth)));
    }

    private void scansKey(KeyStroke key) {
        List<TuiScans.Entry> entries = scans.entries();
        switch (key.getKeyType()) {
            case ArrowUp -> scanSelected--;
            case ArrowDown -> scanSelected++;
            case Enter -> {
                if (scanSelected < entries.size()) {
                    scans.activate(scanSelected);
                    message("active scan: " + entries.get(scanSelected).name());
                }
            }
            case Delete -> {
                if (scanSelected < entries.size()) {
                    confirmDrop(entries.get(scanSelected));
                }
            }
            case Insert -> perform(Action.ADD_SCAN);
            case Character -> {
                if (!key.isCtrlDown() && !key.isAltDown()) {
                    switch (lower(key)) {
                        case 'd' -> {
                            if (scanSelected < entries.size()) {
                                confirmDrop(entries.get(scanSelected));
                            }
                        }
                        case 'a' -> perform(Action.ADD_SCAN);
                        default -> {
                        }
                    }
                }
            }
            default -> {
            }
        }
        scanSelected = Math.max(0, Math.min(scanSelected, entries.size() - 1));
    }

    private void defsKey(KeyStroke key) {
        switch (key.getKeyType()) {
            case ArrowUp -> defSelected--;
            case ArrowDown -> defSelected++;
            case Enter -> selectedDef().ifPresent(this::showDef);
            case Character -> {
                if (!key.isCtrlDown() && !key.isAltDown() && key.getCharacter() == ' ') {
                    selectedDef().ifPresent(this::showDef);
                }
            }
            default -> {
            }
        }
        defSelected = Math.max(0, Math.min(defSelected, defs.size() - 1));
    }

    private Optional<TuiDefs.Def> selectedDef() {
        return defSelected < defs.size() ? Optional.of(defs.get(defSelected)) : Optional.empty();
    }

    /** Shows {@code def}'s text, from the buffer or the file it is imported from; Enter goes to one in the buffer. */
    private void showDef(TuiDefs.Def def) {
        if (def.text().isEmpty()) {
            message(def.signature() + " (" + def.from() + "): " + def.problem().orElse("its text can't be read"));
            return;
        }
        List<String> lines = new ArrayList<>(lines(def.text().get()));
        boolean here = def.from().equals(sourceName()) && def.line().isPresent();
        Optional<Runnable> go = here ? Optional.of(() -> {
            buffer.unmark();
            buffer.moveTo(def.line().get() - 1, 0);
            focus = Pane.EDITOR;
        }) : Optional.empty();
        textView = new TextView("def " + def.signature() + " · " + def.from() + def.line().map(line -> ":" + line)
                .orElse(""), lines, go);
    }

    /** Ctrl-O: the selected def in the defs pane; in the editor, the def or the exported name under the cursor. */
    private void peek() {
        if (focus == Pane.DEFS) {
            selectedDef().ifPresentOrElse(this::showDef, () -> message("no defs"));
            return;
        }
        if (focus == Pane.RESULTS && view == View.TABLE && outcome != null) {
            table.cellView().ifPresent(lines -> textView = new TextView("cell", lines, Optional.empty()));
            return;
        }
        Optional<String> word = buffer.wordAtCursor().map(Map.Entry::getValue);
        if (word.isEmpty()) {
            message("Ctrl-O shows the def or name under the cursor; there is none (F6 browses the names)");
            return;
        }
        Optional<TuiDefs.Def> def = defs.stream().filter(each -> each.name().equals(word.get())).findFirst();
        if (def.isPresent()) {
            showDef(def.get());
        } else {
            openBrowser(word.get());
        }
    }

    // ---- views over the panes ----

    /**
     * A text shown over the panes until Esc (or Enter, q) closes it: a def, a cell. Long lines wrap; arrows,
     * PgUp/PgDn and Home/End scroll; Ctrl-C (or c) copies it; Enter does {@code enter} when there is one (go to a def
     * in the buffer).
     */
    private final class TextView {
        final String title;
        final List<String> lines;
        final Optional<Runnable> enter;
        int top;
        /** The lines as drawn, wrapped to the width of the last frame. */
        List<String> shown = List.of();

        TextView(String title, List<String> lines, Optional<Runnable> enter) {
            this.title = title;
            this.lines = List.copyOf(lines);
            this.enter = enter;
        }

        void key(KeyStroke key) {
            int page = Math.max(1, overlayRows - 1);
            switch (key.getKeyType()) {
                case Escape -> textView = null;
                case Enter -> {
                    textView = null;
                    enter.ifPresent(Runnable::run);
                }
                case ArrowUp -> top--;
                case ArrowDown -> top++;
                case PageUp -> top -= page;
                case PageDown -> top += page;
                case Home -> top = 0;
                case End -> top = shown.size();
                case Character -> {
                    char c = lower(key);
                    if (c == 'q' && !key.isCtrlDown() && !key.isAltDown()) {
                        textView = null;
                    } else if (c == 'c' && !key.isAltDown()) {
                        message(clipboard.copy(String.join("\n", lines) + "\n"));
                    } else if (c == 'b' && key.isCtrlDown()) {
                        perform(Action.CANCEL);
                    } else if (c == 'q' && key.isCtrlDown()) {
                        textView = null;
                        perform(Action.QUIT);
                    }
                }
                default -> {
                }
            }
            top = Math.max(0, Math.min(top, shown.size() - overlayRows));
        }

        String footer() {
            return "Esc closes · arrows scroll · Ctrl-C copies"
                    + (enter.isPresent() ? " · Enter goes to it in the editor" : "");
        }
    }

    /**
     * The names browser (F6): every name the installed domains export ({@link TuiNames}), filtered by what is typed.
     * Up/Down choose one, Enter inserts it at the cursor, Ctrl-C copies its line, Esc closes.
     */
    private final class Browser {
        String filter = "";
        List<TuiNames.Entry> shown;
        int selected;
        int top;

        Browser(String filter) {
            filter(filter);
        }

        void filter(String text) {
            filter = text;
            TuiNames all = names;
            shown = all == null ? List.of() : all.matching(text);
            selected = 0;
            top = 0;
        }

        void key(KeyStroke key) {
            int page = Math.max(1, overlayRows - 2);
            switch (key.getKeyType()) {
                case Escape -> browser = null;
                case Enter -> {
                    if (selected < shown.size()) {
                        TuiNames.Entry entry = shown.get(selected);
                        browser = null;
                        focus = Pane.EDITOR;
                        buffer.insert(entry.insert());
                        edited();
                        message("inserted " + entry.insert() + " (" + entry.kind() + ")");
                    }
                }
                case ArrowUp -> selected--;
                case ArrowDown -> selected++;
                case PageUp -> selected -= page;
                case PageDown -> selected += page;
                case Home -> selected = 0;
                case End -> selected = shown.size() - 1;
                case Backspace -> {
                    if (!filter.isEmpty()) {
                        filter(filter.substring(0, filter.length() - 1));
                    }
                }
                case Character -> {
                    char c = key.getCharacter();
                    if (key.isCtrlDown() && lower(key) == 'u') {
                        filter("");
                    } else if (key.isCtrlDown() && lower(key) == 'c') {
                        if (selected < shown.size()) {
                            message(clipboard.copy(shown.get(selected).line()));
                        }
                    } else if (key.isCtrlDown() && (lower(key) == 'q')) {
                        browser = null;
                        perform(Action.QUIT);
                    } else if (key.isCtrlDown() && lower(key) == 'b') {
                        perform(Action.CANCEL);
                    } else if (!key.isCtrlDown() && !key.isAltDown() && c >= ' ') {
                        filter(filter + c);
                    }
                }
                default -> {
                }
            }
            if (browser != null) {
                selected = Math.max(0, Math.min(selected, shown.size() - 1));
            }
        }
    }

    private void openBrowser(String filter) {
        if (names == null) {
            message("the names are still being read; try again in a moment");
            return;
        }
        completion = null;
        browser = new Browser(filter);
        message(browser.shown.size() + " names" + (filter.isEmpty() ? "" : " matching " + filter)
                + ": type to filter, Enter inserts, Esc closes");
    }

    /**
      * Completion at the cursor: the members of the type before the dot ({@link TuiNames#offer}). Up/Down choose, Enter
      * or
     * Tab insert, Esc closes; a name character typed or Backspace refilters, any other key closes it and does its own.
     */
    private final class Completion {
        TuiNames.Offer offer;
        int selected;

        Completion(TuiNames.Offer offer) {
            this.offer = offer;
        }

        /** Whether {@code key} was the completion's. */
        boolean key(KeyStroke key) {
            switch (key.getKeyType()) {
                case Escape -> {
                    completion = null;
                    return true;
                }
                case ArrowUp -> {
                    selected = Math.floorMod(selected - 1, Math.max(1, offer.members().size()));
                    return true;
                }
                case ArrowDown -> {
                    selected = Math.floorMod(selected + 1, Math.max(1, offer.members().size()));
                    return true;
                }
                case Enter, Tab -> {
                    if (selected < offer.members().size()) {
                        TuiNames.Member member = offer.members().get(selected);
                        String rest = member.name().substring(offer.prefix().length());
                        if (!rest.isEmpty()) {
                            buffer.insert(rest);
                            edited();
                        }
                        message(member.line());
                    }
                    completion = null;
                    return true;
                }
                case Character -> {
                    char c = key.getCharacter();
                    if (!key.isCtrlDown() && !key.isAltDown() && (Character.isLetterOrDigit(c) || c == '_')) {
                        buffer.insert(c);
                        edited();
                        refresh();
                        return true;
                    }
                    completion = null;
                    return false;
                }
                case Backspace -> {
                    if (key.isAltDown()) {
                        completion = null;
                        return false;
                    }
                    buffer.backspace();
                    edited();
                    refresh();
                    return true;
                }
                default -> {
                    completion = null;
                    return false;
                }
            }
        }

        private void refresh() {
            TuiNames all = names;
            Optional<TuiNames.Offer> now = all == null ? Optional.empty() : all.offer(buffer.text(), buffer.offset());
            if (now.isEmpty() || now.get().members().isEmpty()) {
                completion = null;
            } else {
                offer = now.get();
                selected = Math.min(selected, offer.members().size() - 1);
            }
        }
    }

    /**
     * Offers completion at the cursor: after {@code x.} when the type of {@code x} is known. {@code asked} (Ctrl-Space)
     * says why when nothing is offered; typing a dot opens it silently.
     */
    private void complete(boolean asked) {
        TuiNames all = names;
        if (all == null) {
            if (asked) {
                message("the names are still being read; try again in a moment");
            }
            return;
        }
        Optional<TuiNames.Offer> offer = all.offer(buffer.text(), buffer.offset());
        if (offer.isPresent() && !offer.get().members().isEmpty()) {
            completion = new Completion(offer.get());
            if (asked) {
                message(offer.get().type().name() + ": " + offer.get().members().size() + " members");
            }
        } else if (asked) {
            Optional<String> word = buffer.wordAtCursor().map(Map.Entry::getValue);
            if (word.isPresent()) {
                openBrowser(word.get());
            } else {
                message("Ctrl-Space completes after x. where the type of x is known; F6 browses every name");
            }
        }
    }

    // ---- actions ----

    private void run(TuiRunner.Kind kind) {
        List<TuiScans.Entry> targets = new ArrayList<>();
        if (kind == TuiRunner.Kind.ALL) {
            // Every scan, as the one-shot command runs every source: one that can't be read stops it, exit 2.
            targets.addAll(scans.entries());
        } else {
            scans.active().ifPresent(targets::add);
        }
        if (targets.isEmpty()) {
            message("no scans: add one with Ctrl-L");
            return;
        }
        TuiRunner.Request request = new TuiRunner.Request(++requests, kind, new SourceText(sourceName(), buffer.text()), buffer.offset(), library(),
                List.copyOf(targets), format);
        int ahead = runner.queued().size() + (runner.current().isPresent() ? 1 : 0);
        runner.submit(request);
        message(kind.key + ": " + (kind == TuiRunner.Kind.CURSOR ? "the statement at the cursor" : "the buffer") + " on "
                + (targets.size() == 1 ? targets.getFirst().name() : targets.size() + " scans")
                + (ahead > 0 ? ", queued after " + ahead + " (Esc cancels the running one)" : ""));
    }

    private void finished(TuiRunner.Outcome done) {
        // An older run's outcome never replaces a newer one's.
        if (outcome != null && done.request().id() < outcome.request().id()) {
            return;
        }
        outcome = done;
        List<String> lines = new ArrayList<>(lines(done.out()));
        if (!done.err().isEmpty()) {
            if (!lines.isEmpty()) {
                lines.add("── standard error ──");
            }
            lines.addAll(lines(done.err()));
        }
        results = List.copyOf(lines);
        resultsWidth = widest(results);
        List<TuiTable.Set> sets = new ArrayList<>(done.sets());
        if (!done.err().isEmpty()) {
            sets.add(TuiTable.errors(lines(done.err())));
        }
        table.show(sets);
        resultsTop = 0;
        resultsLeft = 0;
        message(done.request().kind().key + ": " + (done.cancelled() ? "cancelled after " + TuiRunner.seconds(done.millis())
                : "exit " + done.status() + " in " + done.millis() + " ms"));
    }

    private static String queuedText(int queued) {
        return queued + (queued == 1 ? " run queued" : " runs queued");
    }

    private static List<String> lines(String text) {
        if (text.isEmpty()) {
            return List.of();
        }
        List<String> lines = new ArrayList<>(List.of(text.split("\n", -1)));
        if (text.endsWith("\n")) {
            lines.removeLast();
        }
        return lines;
    }

    private void save() {
        if (file == null) {
            prompt = new Prompt("save as: ", false, this::saveAs);
        } else {
            saveAs(fileName);
        }
    }

    private void saveAs(String name) {
        Path path;
        try {
            path = Main.resolve(config.cwd(), name, "save");
        } catch (UsageException e) {
            message("cannot save: " + e.getMessage());
            return;
        }
        if (Files.isDirectory(path)) {
            message("cannot save " + name + ": it is a directory");
            return;
        }
        // Never over a file a scan reads, as --output-file may not be one.
        for (TuiScans.Entry entry : scans.entries()) {
            for (Path input : entry.files()) {
                if (sameFile(path, input)) {
                    message("cannot save " + name + ": the scan " + entry.name() + " reads it");
                    return;
                }
            }
        }
        if (Files.exists(path) && (file == null || !sameFile(path, file))) {
            prompt = new Prompt(name + " exists: overwrite it? (y/n) ", true, yes -> write(path, name));
            return;
        }
        write(path, name);
    }

    private void write(Path path, String name) {
        try {
            Files.writeString(path, (bom ? "\uFEFF" : "") + buffer.text(), StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            message("cannot save " + name + ": " + Main.reason(e) + "; the buffer is unchanged and still unsaved");
            return;
        }
        file = path;
        fileName = name;
        buffer.saved();
        defsVersion = -1;
        message("saved " + name);
    }

    private static boolean startsWithBom(byte[] bytes) {
        return bytes.length >= 3 && (bytes[0] & 0xff) == 0xef && (bytes[1] & 0xff) == 0xbb && (bytes[2] & 0xff) == 0xbf;
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            if (Files.exists(a) && Files.exists(b)) {
                return Files.isSameFile(a, b);
            }
        } catch (IOException | RuntimeException e) {
            // compare the paths
        }
        return a.toAbsolutePath().normalize().equals(b.toAbsolutePath().normalize());
    }

    private void open() {
        if (buffer.modified()) {
            prompt = new Prompt("unsaved changes to " + displayName() + ": open another file anyway, losing them? (y/n) ", true,
                    yes -> prompt = new Prompt("open: ", false, this::openFile));
        } else {
            prompt = new Prompt("open: ", false, this::openFile);
        }
    }

    private void openFile(String name) {
        Path path;
        try {
            path = Main.resolve(config.cwd(), name, "open");
        } catch (UsageException e) {
            message("cannot open: " + e.getMessage());
            return;
        }
        if (Files.isDirectory(path)) {
            message("cannot open " + name + ": it is a directory");
            return;
        }
        String text;
        boolean marked;
        try {
            byte[] bytes = Files.readAllBytes(path);
            text = Main.decode(bytes, name);
            marked = startsWithBom(bytes);
        } catch (NoSuchFileException e) {
            message("cannot open " + name + ": no such file; the buffer is unchanged");
            return;
        } catch (IOException | UsageException e) {
            message("cannot open " + name + ": " + (e instanceof UsageException ? e.getMessage() : Main.reason(e)) + "; the buffer is unchanged");
            return;
        } catch (OutOfMemoryError e) {
            message("cannot open " + name + ": too large");
            return;
        }
        buffer.load(text);
        bom = marked;
        file = path;
        fileName = name;
        editorTop = 0;
        editorLeft = 0;
        defsVersion = -1;
        message("opened " + name);
    }

    private void add(String argument) {
        String name = nameOf(argument, config.cwd());
        Source source;
        try {
            source = Source.of(argument, config.cwd());
            name = source.name();
        } catch (UsageException e) {
            if (scans.named(name).isPresent()) {
                message("there is a scan named " + name + " already; each scan is named by its file's stem");
                return;
            }
            Path path = null;
            try {
                path = config.cwd().resolve(argument);
            } catch (RuntimeException ignored) {
                // not a path: listed by name only
            }
            scans.addFailed(name, path, argument, e.getMessage());
            message("cannot add " + argument + ": " + e.getMessage());
            return;
        }
        if (scans.named(name).isPresent()) {
            message("there is a scan named " + name + " already; each scan is named by its file's stem");
            return;
        }
        scans.add(source, argument);
        message("added " + name + ": loading");
    }

    private void confirmDrop(TuiScans.Entry entry) {
        prompt = new Prompt("drop scan " + entry.name() + "? (y/n) ", true, yes -> {
            scans.drop(entry);
            message("dropped " + entry.name());
        });
    }

    private void message(String text) {
        message = text;
    }

    private QueryLibrary library() {
        Path directory = file == null ? config.cwd() : file.toAbsolutePath().getParent();
        return new QueryLibrary(directory == null ? config.cwd() : directory, config.paths());
    }

    /**
     * The name the buffer's problems are reported against: the file as given, as the one-shot command's
     * {@code --query-file}; with no file, {@code <stdin>}, as the one-shot command names a query piped to it (whose
     * imports resolve from the working directory too).
     */
    private String sourceName() {
        return fileName == null ? "<stdin>" : fileName;
    }

    private String displayName() {
        return fileName == null ? "the buffer" : fileName;
    }

    private static String formatName(Arguments.Format format) {
        return format.name().toLowerCase(Locale.ROOT);
    }

    private void refreshDefs() {
        if (buffer.version() == defsVersion || System.nanoTime() - lastEdit < 200_000_000L) {
            return;
        }
        defsVersion = buffer.version();
        Parsed parsed = Parser.parse(new SourceText(sourceName(), buffer.text()));
        syntaxErrors = (int) parsed.problems().stream().filter(problem -> problem.isError()).count();
        try {
            defs = TuiDefs.of(parsed, library(), config.cwd());
        } catch (RuntimeException e) {
            defs = List.of();
            message("cannot list the defs: " + e);
        }
        defSelected = Math.max(0, Math.min(defSelected, defs.size() - 1));
    }

    // ---- drawing ----

    private void draw(boolean full) throws IOException {
        TerminalSize size = screen.getTerminalSize();
        screen.clear();
        TextGraphics g = screen.newTextGraphics();
        int width = size.getColumns();
        int height = size.getRows();
        TerminalPosition cursor = null;
        if (width < 40 || height < 10) {
            String[] lines = {"bprobe: too small", "it is " + width + "x" + height + ", needs 40x10", "Ctrl-Q quits"};
            for (int row = 0; row < Math.min(height, lines.length); row++) {
                put(g, 0, row, width, lines[row], 0);
            }
        } else {
            cursor = layout(g, width, height);
        }
        screen.setCursorPosition(cursor);
        screen.refresh(full ? Screen.RefreshType.COMPLETE : Screen.RefreshType.DELTA);
        frames++;
        publish();
    }

    private TerminalPosition layout(TextGraphics g, int width, int height) {
        int side = Math.max(18, Math.min(40, width / 4));
        int x = side + 1;
        rightWidth = width - x;
        int body = height - 2;
        editorRows = Math.max(1, (body - 2 + 1) / 2);
        resultsRows = Math.max(1, body - 2 - editorRows);
        sideRows = body;
        TerminalPosition cursor = null;

        // Title.
        Optional<TuiScans.Entry> active = scans.active();
        String title = " bprobe │ " + (fileName == null ? "(no file)" : fileName) + (buffer.modified() ? " *" : "") + " │ scan: "
                + active.map(TuiScans.Entry::name).orElse("none") + " │ " + formatName(format)
                + (syntaxErrors > 0 ? " │ " + syntaxErrors + (syntaxErrors == 1 ? " syntax error" : " syntax errors") : "") + " │ F1 keys";
        g.enableModifiers(SGR.REVERSE);
        put(g, 0, 0, width, pad(title, width), 0);
        g.disableModifiers(SGR.REVERSE);

        // The separator between the side list and the editor and results.
        for (int row = 1; row < height - 1; row++) {
            g.putString(side, row, "│");
        }

        // Editor.
        header(g, x, 1, rightWidth, "editor: " + displayName() + " · line " + (buffer.row() + 1) + ", column "
                + (buffer.column() + 1)
                + buffer.selection().map(range -> " · " + TuiClipboard.describe(text(range)) + " selected").orElse(""),
                focus == Pane.EDITOR);
        if (buffer.row() < editorTop) {
            editorTop = buffer.row();
        }
        if (buffer.row() >= editorTop + editorRows) {
            editorTop = buffer.row() - editorRows + 1;
        }
        String cursorLine = visible(buffer.line(buffer.row()).substring(0, buffer.column()));
        int cursorColumn = columns(cursorLine);
        if (cursorColumn < editorLeft) {
            editorLeft = Math.max(0, cursorColumn - rightWidth / 2);
        }
        if (cursorColumn >= editorLeft + rightWidth) {
            editorLeft = cursorColumn - rightWidth + 1;
        }
        Optional<int[]> selection = buffer.selection();
        for (int i = 0; i < editorRows; i++) {
            int line = editorTop + i;
            if (line < buffer.lineCount()) {
                String text = buffer.line(line);
                String shown = visible(text);
                int from = 0;
                int to = 0;
                if (selection.isPresent()) {
                    int start = buffer.lineOffset(line);
                    int a = Math.max(0, selection.get()[0] - start);
                    int b = selection.get()[1] - start;
                    if (b > 0 && a <= text.length()) {
                        from = columns(visible(text.substring(0, a)));
                        // A selected line break shows as one selected cell after the line.
                        to = b > text.length() ? columns(shown) + 1 : columns(visible(text.substring(0, b)));
                    }
                }
                putStyled(g, x, 2 + i, rightWidth, to > columns(shown) ? shown + " " : shown, editorLeft, from, to,
                        SGR.REVERSE);
            }
        }
        if (focus == Pane.EDITOR && prompt == null && !help && textView == null && browser == null) {
            cursor = new TerminalPosition(x + cursorColumn - editorLeft, 2 + buffer.row() - editorTop);
        }

        // Results.
        int resultsHeaderRow = 2 + editorRows;
        header(g, x, resultsHeaderRow, rightWidth, resultsHeader(), focus == Pane.RESULTS);
        clampResults();
        if (view == View.TABLE && outcome != null) {
            List<TuiTable.Line> drawn = table.draw(rightWidth, resultsRows, focus == Pane.RESULTS);
            for (int i = 0; i < Math.min(resultsRows, drawn.size()); i++) {
                TuiTable.Line line = drawn.get(i);
                int y = resultsHeaderRow + 1 + i;
                put(g, x, y, rightWidth, line.text(), 0);
                if (line.boldTo() > line.boldFrom()) {
                    putStyled(g, x, y, rightWidth, line.text(), 0, line.boldFrom(), line.boldTo(), SGR.BOLD);
                }
                if (line.reverseTo() > line.reverseFrom()) {
                    putStyled(g, x, y, rightWidth, line.text(), 0, line.reverseFrom(), line.reverseTo(), SGR.REVERSE);
                }
            }
        } else {
            for (int i = 0; i < resultsRows; i++) {
                int line = resultsTop + i;
                if (line < results.size()) {
                    put(g, x, resultsHeaderRow + 1 + i, rightWidth, visible(results.get(line)), resultsLeft);
                }
            }
        }
        // Completion: under the cursor (above it when there is no room), the chosen member reversed back.
        if (completion != null && cursor != null && focus == Pane.EDITOR) {
            List<TuiNames.Member> members = completion.offer.members();
            int shownRows = Math.min(8, members.size());
            int first = Math.max(0, Math.min(completion.selected - shownRows + 1, members.size() - shownRows));
            int boxWidth = 0;
            for (TuiNames.Member member : members) {
                boxWidth = Math.max(boxWidth, columns(visible(member.line())) + 2);
            }
            boxWidth = Math.min(boxWidth, rightWidth);
            int boxX = Math.max(x, Math.min(cursor.getColumn() - columns(completion.offer.prefix()), width - boxWidth));
            int boxY = cursor.getRow() + 1 + shownRows <= height - 1 ? cursor.getRow() + 1
                    : Math.max(1, cursor.getRow() - shownRows);
            for (int i = 0; i < shownRows; i++) {
                int index = first + i;
                boolean chosen = index == completion.selected;
                if (!chosen) {
                    g.enableModifiers(SGR.REVERSE);
                }
                put(g, boxX, boxY + i, boxWidth, pad(" " + visible(members.get(index).line()) + " ", boxWidth), 0);
                if (!chosen) {
                    g.disableModifiers(SGR.REVERSE);
                }
            }
        }

        // Side: scans, then defs.
        List<TuiScans.Entry> entries = scans.entries();
        int row = 1;
        header(g, 0, row++, side, "scans (" + entries.size() + ")", focus == Pane.SCANS);
        int wanted = 0;
        for (TuiScans.Entry entry : entries) {
            wanted += 1 + wrap(visible(entry.status()), side - 4, 3).size();
        }
        int scanRows = Math.min(Math.max(2, wanted), Math.max(2, sideRows / 2 - 1));
        int limit = 2 + scanRows;
        int firstScan = Math.max(0, Math.min(scanSelected, entries.size() - 1) - (scanRows / 2 - 1));
        for (int i = firstScan; i < entries.size() && row < limit; i++) {
            TuiScans.Entry entry = entries.get(i);
            boolean selected = focus == Pane.SCANS && i == scanSelected;
            if (selected) {
                g.enableModifiers(SGR.REVERSE);
            }
            put(g, 0, row++, side, pad((i == scans.activeIndex() ? "▶ " : "  ") + visible(entry.name()), side), 0);
            if (selected) {
                g.disableModifiers(SGR.REVERSE);
            }
            // The status, wrapped to the pane: an error takes up to three lines.
            for (String line : wrap(visible(entry.status()), side - 4, 3)) {
                if (row < limit) {
                    put(g, 0, row++, side, "    " + line, 0);
                }
            }
        }
        if (entries.isEmpty()) {
            put(g, 0, row, side, "  none: Ctrl-L adds one", 0);
        }
        row = limit;
        header(g, 0, row++, side, "defs (" + defs.size() + ")", focus == Pane.DEFS);
        int defRows = Math.max(0, (height - 1 - row) / 2);
        if (defSelected < defsTop) {
            defsTop = defSelected;
        }
        if (defRows > 0 && defSelected >= defsTop + defRows) {
            defsTop = defSelected - defRows + 1;
        }
        for (int i = defsTop; i < defs.size() && row + 1 < height - 1; i++) {
            TuiDefs.Def def = defs.get(i);
            boolean selected = focus == Pane.DEFS && i == defSelected;
            if (selected) {
                g.enableModifiers(SGR.REVERSE);
            }
            put(g, 0, row++, side, pad("  " + visible(def.signature()), side), 0);
            if (selected) {
                g.disableModifiers(SGR.REVERSE);
            }
            put(g, 0, row++, side, "    " + visible(def.from() + def.line().map(line -> ":" + line).orElse("") + def.problem().map(p -> ": " + p).orElse("")), 0);
        }

        // The keys (F1), over the whole screen but the title and status lines.
        if (help) {
            List<String> lines = lines(HELP);
            for (int row2 = 1; row2 < height - 1; row2++) {
                put(g, 0, row2, width, " ".repeat(width), 0);
                int line = row2 - 1;
                if (line < lines.size()) {
                    put(g, 0, row2, width, " " + lines.get(line), 0);
                }
            }
        }

        // A def, a cell, or the names browser, over the whole screen but the title and status lines.
        overlayRows = Math.max(1, height - 4);
        if (textView != null) {
            List<String> shown = new ArrayList<>();
            for (String line : textView.lines) {
                String indent = visible(line.substring(0, line.length() - line.stripLeading().length()));
                List<String> parts = wrap(visible(line.stripLeading()), Math.max(1, width - 2 - columns(indent) - 2),
                        Integer.MAX_VALUE);
                for (int i = 0; i < parts.size(); i++) {
                    shown.add(indent + (i == 0 ? "" : "  ") + parts.get(i));
                }
            }
            textView.shown = shown;
            textView.top = Math.max(0, Math.min(textView.top, shown.size() - overlayRows));
            blank(g, width, height);
            header(g, 0, 1, width, textView.title, true);
            for (int i = 0; i < overlayRows; i++) {
                int line = textView.top + i;
                if (line < shown.size()) {
                    put(g, 0, 2 + i, width, " " + shown.get(line), 0);
                }
            }
            header(g, 0, height - 2, width, textView.footer(), false);
        } else if (browser != null) {
            blank(g, width, height);
            int total = names == null ? 0 : names.entries().size();
            String browserTitle = "names: " + browser.shown.size() + " of " + total + " · filter: " + browser.filter;
            header(g, 0, 1, width, browserTitle, true);
            if (browser.selected < browser.top) {
                browser.top = browser.selected;
            }
            if (browser.selected >= browser.top + overlayRows) {
                browser.top = browser.selected - overlayRows + 1;
            }
            for (int i = 0; i < overlayRows; i++) {
                int index = browser.top + i;
                if (index < browser.shown.size()) {
                    boolean chosen = index == browser.selected;
                    if (chosen) {
                        g.enableModifiers(SGR.REVERSE);
                    }
                    put(g, 0, 2 + i, width, pad(" " + visible(browser.shown.get(index).line()), width), 0);
                    if (chosen) {
                        g.disableModifiers(SGR.REVERSE);
                    }
                }
            }
            if (browser.shown.isEmpty()) {
                put(g, 0, 2, width, total == 0 ? " the names are still being read" : " nothing matches", 0);
            }
            header(g, 0, height - 2, width,
                    "type to filter (words in any order) · Enter inserts the name · Ctrl-C copies the line · Esc "
                    + "closes", false);
            cursor = prompt == null ? new TerminalPosition(Math.min(width - 1, columns(visible("─ " + browserTitle))),
                    1) : cursor;
        }

        // Status line: a question, or the last message, or the keys.
        if (prompt != null) {
            String label = visible(prompt.label);
            String answer = visible(prompt.text.toString());
            int labelWidth = columns(label);
            int answerColumn = columns(answer.substring(0, Math.min(answer.length(), prompt.cursor)));
            int skip = Math.max(0, labelWidth + answerColumn - width + 1);
            put(g, 0, height - 1, width, label + answer, skip);
            cursor = new TerminalPosition(Math.min(width - 1, labelWidth + answerColumn - skip), height - 1);
        } else {
            String status = message.isEmpty()
                    ? "F5 run  ^E statement  ⇧F5 all scans  Esc cancel  F2 scan  F3 format  F4 table/raw  F6 names  "
                    + "^S save  ^P open"
                    + "  ^L/F8 add/drop scan  Tab pane  F1 keys  ^Q quit"
                    : message;
            put(g, 0, height - 1, width, visible(status), 0);
        }
        return cursor;
    }

    private String resultsHeader() {
        if (help) {
            return "keys";
        }
        StringBuilder header = new StringBuilder("results");
        Optional<TuiRunner.Running> running = runner.running();
        if (runner.busy()) {
            header.append(": running");
            running.ifPresent(now -> {
                header.append(' ').append(now.request().kind().key).append(" on ").append(now.scan().name()).append(" · ");
                TuiScans.Entry scan = now.scan();
                if (scan.isLoading()) {
                    header.append("waiting for ").append(scan.name()).append(" to load");
                } else if (!scan.indexed() && !scan.indexComplete()) {
                    // The statement doesn't wait for the index. It takes the scan after the index's current unit of
                    // work and builds what it needs itself; a running index waits for it, then carries on.
                    int[] progress = scan.progress();
                    header.append("running; the index (").append(progress[0]).append('/').append(scan.counted() ? String.valueOf(progress[1]) : "?")
                            .append(scan.indexStarted() ? ") waits for it" : ") hasn't started");
                } else {
                    header.append("running");
                }
                header.append(" · ").append((System.nanoTime() - now.started()) / 100_000_000L / 10.0).append(" s · Esc cancels");
            });
            int queued = runner.queued().size();
            if (queued > 0) {
                header.append(" · ").append(queuedText(queued));
            }
            if (outcome != null) {
                header.append(" · showing the last results");
            }
            return header.toString();
        }
        if (outcome != null) {
            TuiRunner.Request request = outcome.request();
            header.append(": ").append(request.kind().key).append(" on ")
                    .append(String.join(", ", request.scans().stream().map(TuiScans.Entry::name).toList())).append(" · ")
                    .append(view == View.TABLE ? "" : formatName(request.format()) + " · ")
                    .append(outcome.cancelled() ? "cancelled after " + TuiRunner.seconds(outcome.millis())
                            : "exit " + outcome.status() + " · " + outcome.millis() + " ms");
            if (request.scans().stream().anyMatch(TuiScans.Entry::dropped)) {
                header.append(" · scan dropped since");
            }
            if (view == View.TABLE) {
                List<TuiTable.Set> sets = table.sets();
                table.current().ifPresent(set -> header.append(" · ").append(set.label()).append(" (")
                        .append(table.setIndex() + 1).append(" of ")
                        .append(sets.size()).append(")").append(set.rows().isEmpty() ? "" : " · row " + (table.row()
                        + 1) + "/" + set.rows().size()));
            } else if (!results.isEmpty()) {
                header.append(" · ").append(results.size()).append(results.size() == 1 ? " line" : " lines");
            }
        }
        return header.toString();
    }

    private static void header(TextGraphics g, int x, int y, int width, String text, boolean focused) {
        g.enableModifiers(focused ? SGR.REVERSE : SGR.BOLD);
        put(g, x, y, width, pad("─ " + visible(text) + " ", width, '─'), 0);
        g.disableModifiers(focused ? SGR.REVERSE : SGR.BOLD);
    }

    /** {@code shown} cut into lines of at most {@code width} cells, at most {@code most} of them (the last one cut short). */
    static List<String> wrap(String shown, int width, int most) {
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        int used = 0;
        for (int i = 0; i < shown.length(); i++) {
            char c = shown.charAt(i);
            int cells = TerminalTextUtils.isCharDoubleWidth(c) ? 2 : 1;
            if (used + cells > Math.max(1, width)) {
                // At the last space, if there is one.
                int space = line.lastIndexOf(" ");
                String carried = "";
                if (space > 0 && c != ' ') {
                    carried = line.substring(space + 1);
                    line.setLength(space);
                }
                lines.add(line.toString());
                line.setLength(0);
                line.append(carried);
                used = columns(carried);
                if (c == ' ' && carried.isEmpty()) {
                    if (lines.size() == most) {
                        return lines;
                    }
                    continue;
                }
                if (lines.size() == most) {
                    return lines;
                }
            }
            line.append(c);
            used += cells;
        }
        if (!line.isEmpty() || lines.isEmpty()) {
            lines.add(line.toString());
        }
        return lines;
    }

    private static String pad(String text, int width) {
        return pad(text, width, ' ');
    }

    private static String pad(String text, int width, char with) {
        int columns = columns(text);
        return columns >= width ? text : text + String.valueOf(with).repeat(width - columns);
    }

    /**
     * {@code text} as one terminal cell per character, two for a wide one: a tab shows as {@code »}, another control
     * character or a combining or format character as {@code ·}, and a surrogate pair as {@code �}.
     */
    static String visible(String text) {
        StringBuilder shown = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c) && i + 1 < text.length() && Character.isLowSurrogate(text.charAt(i + 1))) {
                shown.append('�');
                i++;
            } else if (Character.isSurrogate(c)) {
                shown.append('�');
            } else if (c == '\t') {
                shown.append('»');
            } else if (c < ' ' || (c >= 0x7f && c < 0xa0)) {
                shown.append('·');
            } else {
                int type = Character.getType(c);
                if (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK || type == Character.COMBINING_SPACING_MARK
                        || type == Character.FORMAT || TerminalTextUtils.isCharThai(c)) {
                    shown.append('·');
                } else {
                    shown.append(c);
                }
            }
        }
        return shown.toString();
    }

    /** The cells {@code shown} (a {@link #visible} text) takes. */
    static int columns(String shown) {
        int columns = 0;
        for (int i = 0; i < shown.length(); i++) {
            columns += TerminalTextUtils.isCharDoubleWidth(shown.charAt(i)) ? 2 : 1;
        }
        return columns;
    }

    private static int widest(List<String> lines) {
        int widest = 0;
        for (String line : lines) {
            widest = Math.max(widest, columns(visible(line)));
        }
        return widest;
    }

    /** Blanks the body of the screen, under the title and over the status line. */
    private static void blank(TextGraphics g, int width, int height) {
        for (int row = 1; row < height - 1; row++) {
            put(g, 0, row, width, " ".repeat(width), 0);
        }
    }

    /** As {@link #put}, with the cells [{@code from}, {@code to}) of {@code shown} (before skipping) in {@code sgr}. */
    private static void putStyled(TextGraphics g, int x, int y, int width, String shown, int skip, int from, int to,
            SGR sgr) {
        put(g, x, y, width, shown, skip);
        int start = Math.max(from, skip);
        int end = Math.min(to, skip + width);
        if (end > start) {
            g.enableModifiers(sgr);
            put(g, x + start - skip, y, end - start, shown, start);
            g.disableModifiers(sgr);
        }
    }

    /** Puts the cells of {@code shown} from column {@code skip} on, at most {@code width} of them. */
    private static void put(TextGraphics g, int x, int y, int width, String shown, int skip) {
        StringBuilder out = new StringBuilder();
        int column = 0;
        int used = 0;
        for (int i = 0; i < shown.length(); i++) {
            char c = shown.charAt(i);
            int cells = TerminalTextUtils.isCharDoubleWidth(c) ? 2 : 1;
            if (column < skip) {
                column += cells;
                if (column > skip) {
                    // A wide character cut by the left edge: its right half shows as a space.
                    out.append(' ');
                    used++;
                }
                continue;
            }
            if (used + cells > width) {
                break;
            }
            out.append(c);
            used += cells;
            column += cells;
        }
        if (!out.isEmpty()) {
            g.putString(x, y, out.toString());
        }
    }

    /** The title of the view or the browser that is open, for the snapshot. */
    private Optional<String> overlayTitle() {
        if (textView != null) {
            return Optional.of(textView.title);
        }
        return Optional.ofNullable(browser).map(b -> "names: " + b.filter);
    }

    /** The lines of the view or the browser that is open, for the snapshot. */
    private List<String> overlayLines() {
        if (textView != null) {
            return textView.lines;
        }
        return browser == null ? List.of() : browser.shown.stream().map(TuiNames.Entry::line).toList();
    }

    /** The names the completion offers, for the snapshot. */
    private List<String> completions() {
        return completion == null ? List.of() : completion.offer.members().stream().map(TuiNames.Member::name).toList();
    }

    private void publish() {
        List<TuiScans.Entry> entries = scans.entries();
        if (publishedVersion != buffer.version()) {
            publishedText = buffer.text();
            publishedVersion = buffer.version();
        }
        snapshot = new Snapshot(publishedText, Optional.ofNullable(fileName), buffer.modified(), buffer.row(), buffer.column(), focus, format, entries,
                entries.stream().map(entry -> entry.name() + ": " + entry.status()).toList(), scans.active().map(TuiScans.Entry::name), results,
                resultsHeader(), Optional.ofNullable(outcome), runner.busy(), message,
                Optional.ofNullable(prompt).map(p -> p.label + p.text), defs, keys, frames, help, quit, buffer.selected(),
                view, table.setIndex(), table.row(), table.column(),
                overlayTitle(), overlayLines(),
                completions());
    }
}
